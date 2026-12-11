package com.finkkk.sable_quota.quota;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 将一次同步或延迟的 Sable Sub-Level 分配与发起玩家关联的临时上下文管理器。
 *
 * <p>由于 Sable 底层 {@code allocateNewSubLevel} 接口不包含玩家参数，本类通过三种机制建立归属：</p>
 * <ul>
 *     <li><b>同步单次 / 批量上下文（ThreadLocal {@link Scope}）</b>：覆盖指令、物理装配器、
 *         工具枪、Let It Walk、Sable 蓝图、过山车等同步入口。支持单次（1 个名额）与批量
 *         （如多腿步行机、多子结构蓝图需要连续分配 N 个 Sub-Level）两种模式，并在作用域退出时精确恢复外层状态。</li>
 *     <li><b>短时延迟交互队列（有界摊销 O(1)）</b>：覆盖 Simulated 旋转轴承的跨 Tick 延迟装配
 *         （有效期 20 Tick），防止恶意交互导致临时记录无限增长。</li>
 *     <li><b>方块操作者记忆表（有界 LRU）</b>：覆盖 Sable Photomancy 投影仪、蓝图炮等持续多秒至数分钟的
 *         生存方块构建设备，记录最后手动操作该方块的玩家 UUID，并在服务器关闭时清理。</li>
 * </ul>
 *
 * <p>所有队列与方块操作者表方法仅在服务端主线程调用。</p>
 */
public final class QuotaCreationContext {

    private static final long PENDING_LIFETIME_TICKS = 20;
    private static final int MAX_PENDING_PER_SERVER = 4096;
    private static final int MAX_BLOCK_OPERATORS_PER_SERVER = 4096;

    /** 当前线程等待被后续 Sub-Level 分配消费的归属令牌。 */
    private static final ThreadLocal<ActiveToken> CURRENT_TOKEN = new ThreadLocal<>();
    /** 供静态 Mixin 钩子安全配对使用的嵌套作用域栈。 */
    private static final ThreadLocal<ArrayDeque<Scope>> SCOPE_STACK = new ThreadLocal<>();
    /** 按服务器实例隔离的旋转轴承待装配归属表。 */
    private static final Map<MinecraftServer, PendingServerState> PENDING_SWIVEL_BEARINGS = new HashMap<>();
    /** 按服务器实例隔离的持续构建方块（投影仪/蓝图炮）最后操作者 LRU 表。 */
    private static final Map<MinecraftServer, Map<PendingKey, UUID>> BLOCK_OPERATORS = new HashMap<>();

    private QuotaCreationContext() {
    }

    /** 设置当前线程的单次待归属玩家，适用于无法配对恢复的入口（由 Tick 结束兜底清理）。 */
    public static void begin(UUID ownerId) {
        CURRENT_TOKEN.set(new ActiveToken(ownerId, 1));
    }

    /**
     * 进入带作用域的单次创建上下文（最多认领 1 个新 Sub-Level），返回用于 {@link #restore(Scope)} 的先前状态快照。
     */
    public static Scope beginScoped(UUID ownerId) {
        return beginBatchScoped(ownerId, 1);
    }

    /**
     * 进入带作用域的批量创建上下文（最多连续认领 {@code maxStructures} 个新 Sub-Level），
     * 适用于步行机（躯干+多条腿）或包含多个子结构的蓝图放置。
     */
    public static Scope beginBatchScoped(UUID ownerId, int maxStructures) {
        ActiveToken previous = CURRENT_TOKEN.get();
        CURRENT_TOKEN.set(new ActiveToken(ownerId, Math.max(1, maxStructures)));
        return new Scope(previous);
    }

    /** 将当前线程上下文恢复为 {@link #beginScoped(UUID)} 或 {@link #beginBatchScoped(UUID, int)} 进入前的状态。 */
    public static void restore(Scope previousScope) {
        ActiveToken previous = previousScope == null ? null : previousScope.previous;
        if (previous == null) {
            CURRENT_TOKEN.remove();
        } else {
            CURRENT_TOKEN.set(previous);
        }
    }

    /** 推入单次创建上下文到当前线程作用域栈，需在对应 {@code RETURN} 钩子中调用 {@link #popScoped()}。 */
    public static void pushScoped(UUID ownerId) {
        pushBatchScoped(ownerId, 1);
    }

    /** 推入批量创建上下文到当前线程作用域栈，需在对应 {@code RETURN} 钩子中调用 {@link #popScoped()}。 */
    public static void pushBatchScoped(UUID ownerId, int maxStructures) {
        ArrayDeque<Scope> stack = SCOPE_STACK.get();
        if (stack == null) {
            stack = new ArrayDeque<>(4);
            SCOPE_STACK.set(stack);
        }
        stack.push(beginBatchScoped(ownerId, maxStructures));
    }

    /** 弹出并恢复当前线程作用域栈顶的先前上下文。 */
    public static void popScoped() {
        ArrayDeque<Scope> stack = SCOPE_STACK.get();
        if (stack == null || stack.isEmpty()) {
            return;
        }
        restore(stack.pop());
        if (stack.isEmpty()) {
            SCOPE_STACK.remove();
        }
    }

    /** 查看当前线程活跃的发起玩家 UUID（不消耗剩余次数）。 */
    public static UUID peekCurrentOwner() {
        ActiveToken token = CURRENT_TOKEN.get();
        return token == null ? null : token.ownerId;
    }

    /**
     * 消费并返回当前线程的待归属玩家 UUID。
     * 每消费一次递减剩余次数，减至 0 时自动清除，防止超出预留数量的额外分配被误认领。
     */
    public static UUID consumeCurrentOwner() {
        ActiveToken token = CURRENT_TOKEN.get();
        if (token == null) {
            return null;
        }
        UUID ownerId = token.ownerId;
        token.remaining--;
        if (token.remaining <= 0) {
            CURRENT_TOKEN.remove();
        }
        return ownerId;
    }

    /** 判断当前线程是否存在待消费的玩家创建上下文。 */
    public static boolean isActive() {
        return CURRENT_TOKEN.get() != null;
    }

    /** 清理当前线程未被消费的创建上下文与作用域栈。 */
    public static void end() {
        CURRENT_TOKEN.remove();
        SCOPE_STACK.remove();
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

    /** 记录持续构建设备（如投影仪、蓝图炮）在指定位置的最后操作玩家（有界 LRU）。 */
    public static void rememberBlockOperator(ServerLevel level, BlockPos pos, UUID ownerId) {
        Map<PendingKey, UUID> operators = BLOCK_OPERATORS.computeIfAbsent(
                level.getServer(),
                ignored -> new LinkedHashMap<>(64, 0.75F, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<PendingKey, UUID> eldest) {
                        return size() > MAX_BLOCK_OPERATORS_PER_SERVER;
                    }
                });
        operators.put(new PendingKey(level.dimension(), pos.asLong()), ownerId);
    }

    /** 查询持续构建设备在指定位置的最后操作玩家（不移除，供蓝图炮多 Tick 增量建造复用）。 */
    public static UUID getBlockOperator(ServerLevel level, BlockPos pos) {
        Map<PendingKey, UUID> operators = BLOCK_OPERATORS.get(level.getServer());
        return operators == null ? null : operators.get(new PendingKey(level.dimension(), pos.asLong()));
    }

    /** 服务器停止时清理该服务器关联的所有延迟记录与当前线程上下文。 */
    public static void clearServer(MinecraftServer server) {
        CURRENT_TOKEN.remove();
        SCOPE_STACK.remove();
        if (server != null) {
            PENDING_SWIVEL_BEARINGS.remove(server);
            BLOCK_OPERATORS.remove(server);
        }
    }

    /** 清理所有服务器的临时上下文与延迟记录。 */
    public static void clearAll() {
        CURRENT_TOKEN.remove();
        SCOPE_STACK.remove();
        PENDING_SWIVEL_BEARINGS.clear();
        BLOCK_OPERATORS.clear();
    }

    /** 不透明的作用域恢复句柄，供调用方在 {@code finally} 或 {@code RETURN} 钩子中传回 {@link #restore(Scope)}。 */
    public static final class Scope {
        private final ActiveToken previous;

        private Scope(ActiveToken previous) {
            this.previous = previous;
        }
    }

    private static final class ActiveToken {
        private final UUID ownerId;
        private int remaining;

        private ActiveToken(UUID ownerId, int remaining) {
            this.ownerId = ownerId;
            this.remaining = remaining;
        }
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
