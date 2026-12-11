package com.finkkk.sable_quota.blacklist;

import com.finkkk.sable_quota.QuotaConfig;
import com.finkkk.sable_quota.SableQuota;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.mojang.authlib.GameProfile;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 维度物理化黑名单 / 白名单统一策略判定器。
 *
 * <ul>
 *     <li>{@link Mode#BLACKLIST}（黑名单模式）：列表内的维度禁止创建新的物理结构，其他维度放行。</li>
 *     <li>{@link Mode#WHITELIST}（白名单模式）：仅列表内的维度允许创建新的物理结构，其他维度全部禁止。</li>
 * </ul>
 *
 * <p>运行时通过 {@code volatile} 不可变集合实现无锁 $O(1)$ 判定；拆卸已有结构回世界不受此限制。</p>
 */
public final class DimensionPolicy {

    /** 兜底拦截提示冷却（40 Tick = 2 秒），防止刷屏。 */
    private static final long NOTIFY_COOLDOWN_TICKS = 40L;
    private static final double NEARBY_PLAYER_RADIUS_SQ = 32.0 * 32.0;

    private static volatile Set<ResourceLocation> activeDimensions = Set.of();
    private static final Map<UUID, Long> LAST_NOTIFY_TICK = new HashMap<>();

    private DimensionPolicy() {
    }

    /** 使用当前配置列表重新编译维度集合快照。 */
    public static void rebuildFromConfig() {
        rebuildFromConfig(QuotaConfig.restrictedDimensions());
    }

    /** 将配置中的维度字符串列表解析为不可变 {@link ResourceLocation} 集合并原子发布。 */
    public static void rebuildFromConfig(List<String> rawEntries) {
        if (rawEntries == null || rawEntries.isEmpty()) {
            activeDimensions = Set.of();
            return;
        }
        Set<ResourceLocation> parsed = new HashSet<>(rawEntries.size());
        for (String raw : rawEntries) {
            if (raw == null) {
                continue;
            }
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            ResourceLocation id = ResourceLocation.tryParse(trimmed);
            if (id != null) {
                parsed.add(id);
            } else {
                SableQuota.LOGGER.debug("Ignoring invalid dimension restriction entry: {}", trimmed);
            }
        }
        activeDimensions = Set.copyOf(parsed);
    }

    /**
     * 判断指定维度的物理化是否受策略禁止（不考虑 OP 豁免，供管理指令查询使用）。
     */
    public static boolean isDimensionBlockedByPolicy(ResourceLocation dimensionId) {
        if (!QuotaConfig.enableDimensionRestriction() || dimensionId == null) {
            return false;
        }
        boolean listed = activeDimensions.contains(dimensionId);
        return QuotaConfig.dimensionRestrictionMode() == Mode.BLACKLIST ? listed : !listed;
    }

    /**
     * 判断发起者在指定维度中是否允许创建新的物理结构（包含总开关、黑白名单与 OP 豁免判定）。
     */
    public static boolean isAssemblyAllowed(ServerLevel level, UUID actorId) {
        if (!QuotaConfig.enableDimensionRestriction() || level == null) {
            return true;
        }
        if (!isDimensionBlockedByPolicy(level.dimension().location())) {
            return true;
        }
        if (QuotaConfig.allowOpBypassDimension()
                && actorId != null
                && isOperator(level.getServer(), actorId)) {
            return true;
        }
        return false;
    }

    /** 校验并规范化维度 ID（{@code namespace:path}）；非法返回 {@code null}。 */
    public static String normalizeDimensionId(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        ResourceLocation id = ResourceLocation.tryParse(trimmed);
        return id == null ? null : id.toString();
    }

    /** 向指定在线玩家发送当前维度禁止物理化的 Action Bar 提示。 */
    public static void notifyDimensionBlocked(ServerPlayer player, ResourceLocation dimensionId) {
        if (player == null || dimensionId == null) {
            return;
        }
        player.displayClientMessage(buildBlockedComponent(dimensionId), true);
    }

    /** 向指定在线玩家发送当前维度禁止使用蜂蜜胶的 Action Bar 提示。 */
    public static void notifyHoneyGlueBlocked(ServerPlayer player, ResourceLocation dimensionId) {
        if (player == null || dimensionId == null) {
            return;
        }
        player.displayClientMessage(
                Component.translatable(
                        "message.sable_quota.dimension_honey_glue_blocked",
                        dimensionId.toString())
                        .withStyle(ChatFormatting.RED),
                true);
    }

    /** 向指定 UUID 对应在线玩家发送维度禁止物理化提示。 */
    public static void notifyDimensionBlocked(ServerLevel level, UUID actorId) {
        if (level == null || actorId == null) {
            return;
        }
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(actorId);
        if (player != null) {
            notifyDimensionBlocked(player, level.dimension().location());
        }
    }

    /** 供底层兜底路径使用的带冷却提示（优先通知当前归属玩家，其次通知最近 32 格内玩家）。 */
    public static void notifyDimensionBlockedRateLimited(ServerLevel level, BlockPos samplePos) {
        if (level == null) {
            return;
        }
        ServerPlayer recipient = null;
        UUID activeOwner = QuotaCreationContext.peekCurrentOwner();
        if (activeOwner != null) {
            recipient = level.getServer().getPlayerList().getPlayer(activeOwner);
        }
        if (recipient == null && samplePos != null) {
            double bestDistSq = NEARBY_PLAYER_RADIUS_SQ;
            for (ServerPlayer candidate : level.players()) {
                double distSq = candidate.distanceToSqr(
                        samplePos.getX() + 0.5, samplePos.getY() + 0.5, samplePos.getZ() + 0.5);
                if (distSq <= bestDistSq) {
                    bestDistSq = distSq;
                    recipient = candidate;
                }
            }
        }
        if (recipient == null) {
            return;
        }

        long now = level.getGameTime();
        Long lastTick = LAST_NOTIFY_TICK.get(recipient.getUUID());
        if (lastTick != null && now >= lastTick && now - lastTick < NOTIFY_COOLDOWN_TICKS) {
            return;
        }
        LAST_NOTIFY_TICK.put(recipient.getUUID(), now);
        notifyDimensionBlocked(recipient, level.dimension().location());
    }

    /** 构建用于 Action Bar 或返回错误信息的红色本地化文本。 */
    public static Component buildBlockedComponent(ResourceLocation dimensionId) {
        return Component.translatable(
                "message.sable_quota.dimension_blocked",
                dimensionId.toString())
                .withStyle(ChatFormatting.RED);
    }

    /** 清理服务器停止后的提示冷却缓存。 */
    public static void clearRuntimeCaches() {
        LAST_NOTIFY_TICK.clear();
    }

    private static boolean isOperator(MinecraftServer server, UUID playerId) {
        if (server == null || playerId == null) {
            return false;
        }
        ServerPlayer online = server.getPlayerList().getPlayer(playerId);
        if (online != null) {
            return server.getPlayerList().isOp(online.getGameProfile());
        }
        GameProfileCache cache = server.getProfileCache();
        GameProfile profile = cache == null ? null : cache.get(playerId).orElse(null);
        if (profile == null) {
            profile = new GameProfile(playerId, "");
        }
        return server.getPlayerList().isOp(profile);
    }

    /** 维度限制模式：黑名单（禁止列表内维度）或白名单（仅允许列表内维度）。 */
    public enum Mode {
        BLACKLIST,
        WHITELIST;

        public static Mode parse(String raw) {
            if (raw == null) {
                return null;
            }
            return switch (raw.trim().toUpperCase(Locale.ROOT)) {
                case "BLACKLIST" -> BLACKLIST;
                case "WHITELIST" -> WHITELIST;
                default -> null;
            };
        }
    }
}
