package com.finkkk.sable_quota.quota;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 将一次 Sable Sub-Level 分配与发起玩家关联的临时上下文管理器。
 *
 * <p>由于 Sable 底层 {@code allocateNewSubLevel} 接口不包含玩家参数，本类通过两种机制建立归属：</p>
 * <ul>
 *     <li><b>同步创建上下文（ThreadLocal）</b>：覆盖指令、物理装配器网络包及第三方 API；
 *         采用一次性消费 + 作用域保存/恢复设计，避免嵌套调用互相覆盖或单次入口意外认领多个结构。</li>
 *     <li><b>延迟交互队列（有界摊销 O(1)）</b>：覆盖 Simulated 旋转轴承的跨 Tick 延迟装配
 *         （玩家右键触发 {@code assembleNextTick}，真正装配发生在下一 Tick），通过过期清理和容量上限
 *         防止恶意点击导致内存无限增长。</li>
 * </ul>
 *
 * <p>所有延迟队列方法仅在服务端主线程调用。</p>
 */
public final class QuotaCreationContext {

    private static final long PENDING_LIFETIME_TICKS = 20;
    private static final int MAX_PENDING_PER_SERVER = 4096;

    /** 当前线程等待被下一次 Sub-Level 分配消费的玩家 UUID。 */
    private static final ThreadLocal<UUID> CURRENT_OWNER = new ThreadLocal<>();
    /** 按服务器实例隔离的旋转轴承待装配归属表，兼容单人集成服反复开关世界。 */
    private static final Map<MinecraftServer, PendingServerState> PENDING_SWIVEL_BEARINGS = new HashMap<>();

    private QuotaCreationContext() {
    }

    /** 设置当前线程的待归属玩家，适用于无法配对恢复的入口（由 Tick 结束时兜底清理）。 */
    public static void begin(UUID ownerId) {
        CURRENT_OWNER.set(ownerId);
    }

    /**
     * 进入带作用域的创建上下文，并返回进入前的旧归属值，供调用方在 {@code finally} 或
     * {@code RETURN} 钩子中通过 {@link #restore(UUID)} 还原，避免覆盖外层上下文。
     */
    public static UUID beginScoped(UUID ownerId) {
        UUID previous = CURRENT_OWNER.get();
        CURRENT_OWNER.set(ownerId);
        return previous;
    }

    /** 将当前线程上下文恢复为 {@link #beginScoped(UUID)} 返回的先前状态。 */
    public static void restore(UUID previousOwnerId) {
        if (previousOwnerId == null) {
            CURRENT_OWNER.remove();
        } else {
            CURRENT_OWNER.set(previousOwnerId);
        }
    }

    /**
     * 消费并返回当前线程的待归属玩家 UUID。
     * 每次调用后立即清除，确保一次创建入口最多只认领一个新分配的 Sub-Level。
     */
    public static UUID consumeCurrentOwner() {
        UUID ownerId = CURRENT_OWNER.get();
        CURRENT_OWNER.remove();
        return ownerId;
    }

    /** 判断当前线程是否存在待消费的玩家创建上下文。 */
    public static boolean isActive() {
        return CURRENT_OWNER.get() != null;
    }

    /** 清理当前线程未被消费的创建上下文。 */
    public static void end() {
        CURRENT_OWNER.remove();
    }

    /** 记录旋转轴承在指定维度与坐标处由哪位玩家触发了延迟装配。 */
    public static void rememberSwivelBearing(ServerLevel level, BlockPos pos, UUID ownerId) {
        long gameTime = level.getGameTime();
        PendingServerState state = PENDING_SWIVEL_BEARINGS.computeIfAbsent(
                level.getServer(), ignored -> new PendingServerState());
        state.remember(new PendingKey(level.dimension(), pos.asLong()), ownerId, gameTime);
    }

    /** 消费并返回旋转轴承在指定位置的待装配发起玩家；若记录不存在或已过期则返回 {@code null}。 */
    public static UUID consumeSwivelBearing(ServerLevel level, BlockPos pos) {
        PendingServerState state = PENDING_SWIVEL_BEARINGS.get(level.getServer());
        return state == null
                ? null
                : state.consume(new PendingKey(level.dimension(), pos.asLong()), level.getGameTime());
    }

    /** 服务器停止时清理该服务器关联的延迟记录与当前线程上下文。 */
    public static void clearServer(MinecraftServer server) {
        CURRENT_OWNER.remove();
        if (server != null) {
            PENDING_SWIVEL_BEARINGS.remove(server);
        }
    }

    /** 清理所有服务器的临时上下文与延迟记录。 */
    public static void clearAll() {
        CURRENT_OWNER.remove();
        PENDING_SWIVEL_BEARINGS.clear();
    }

    private record PendingKey(ResourceKey<Level> dimension, long blockPos) {
    }

    private record PendingOwner(UUID ownerId, long createdAt) {
    }

    private record PendingExpiration(PendingKey key, long createdAt) {
    }

    /**
     * 摊销 O(1) 的过期与淘汰队列：每次读写仅从队头弹出已过期项，不在每次交互时扫描整张哈希表。
     */
    private static final class PendingServerState {
        private final Map<PendingKey, PendingOwner> owners = new HashMap<>();
        private final ArrayDeque<PendingExpiration> expirations = new ArrayDeque<>();

        private void remember(PendingKey key, UUID ownerId, long gameTime) {
            prune(gameTime);
            // 已被提前消费的过期索引仍可能留在队列中；先按队列容量逐条清理，
            // 避免只清掉陈旧索引后仍额外淘汰有效记录。
            while (expirations.size() >= MAX_PENDING_PER_SERVER) {
                removeIfCurrent(expirations.removeFirst());
            }
            if (!owners.containsKey(key) && owners.size() >= MAX_PENDING_PER_SERVER) {
                evictOldestOwner();
            }

            owners.put(key, new PendingOwner(ownerId, gameTime));
            expirations.addLast(new PendingExpiration(key, gameTime));
        }

        private UUID consume(PendingKey key, long gameTime) {
            prune(gameTime);
            PendingOwner pending = owners.remove(key);
            return pending == null ? null : pending.ownerId();
        }

        private void prune(long gameTime) {
            while (!expirations.isEmpty() && isExpired(expirations.peekFirst().createdAt(), gameTime)) {
                removeIfCurrent(expirations.removeFirst());
            }
        }

        /** 兼容游戏时间异常回退的情况，避免记录永久不过期。 */
        private static boolean isExpired(long createdAt, long gameTime) {
            return gameTime < createdAt || gameTime - createdAt > PENDING_LIFETIME_TICKS;
        }

        private void evictOldestOwner() {
            while (!expirations.isEmpty()) {
                if (removeIfCurrent(expirations.removeFirst())) {
                    return;
                }
            }
        }

        private boolean removeIfCurrent(PendingExpiration expiration) {
            PendingOwner current = owners.get(expiration.key());
            if (current != null && current.createdAt() == expiration.createdAt()) {
                owners.remove(expiration.key());
                return true;
            }
            return false;
        }
    }
}
