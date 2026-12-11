package com.finkkk.sable_quota.quota;

import com.finkkk.sable_quota.QuotaConfig;
import com.mojang.authlib.GameProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;

import java.util.UUID;

/**
 * 配额核心业务层：所有入口统一通过本类解析有效上限与剩余容量。
 *
 * <p>有效上限按固定优先级计算：{@code 个人覆盖 > OP 默认值 > 普通玩家默认值}。
 * OP 状态不做缓存，确保玩家获得或失去管理员权限后下一次判定立即生效。</p>
 */
public final class QuotaService {

    private QuotaService() {
    }

    /** 判断在线玩家是否仍有可用额度（上限为 {@code -1} 时始终返回 {@code true}）。 */
    public static boolean hasCapacity(ServerPlayer player) {
        return hasCapacity(player, 1);
    }

    /** 判断在线玩家是否能一次性容纳 {@code requiredSlots} 个新物理结构。 */
    public static boolean hasCapacity(ServerPlayer player, int requiredSlots) {
        if (requiredSlots <= 0) {
            return true;
        }
        QuotaSavedData data = QuotaSavedData.get(player.getServer());
        int limit = getLimitInfo(player.getServer(), player.getGameProfile(), data).limit();
        return limit < 0 || (long) data.countOwnedBy(player.getUUID()) + requiredSlots <= limit;
    }

    /** 按 UUID 判断玩家（可离线）是否仍有可用额度。 */
    public static boolean hasCapacity(MinecraftServer server, UUID playerId) {
        return hasCapacity(server, playerId, 1);
    }

    /** 按 UUID 判断玩家（可离线）是否能一次性容纳 {@code requiredSlots} 个新物理结构。 */
    public static boolean hasCapacity(MinecraftServer server, UUID playerId, int requiredSlots) {
        if (requiredSlots <= 0) {
            return true;
        }
        QuotaSavedData data = QuotaSavedData.get(server);
        int limit = getLimit(server, playerId, data);
        return limit < 0 || (long) data.countOwnedBy(playerId) + requiredSlots <= limit;
    }

    /**
     * 检查额度并为当前线程建立一次性创建上下文（由 Tick 结束兜底清理）。
     *
     * @return 有可用额度且上下文已建立时返回 {@code true}
     */
    public static boolean tryBeginCreation(ServerPlayer player) {
        if (!hasCapacity(player)) {
            return false;
        }
        QuotaCreationContext.begin(player.getUUID());
        return true;
    }

    /**
     * 检查额度并为当前线程建立一次性创建上下文（按 UUID，兼容延迟装配）。
     */
    public static boolean tryBeginCreation(MinecraftServer server, UUID playerId) {
        if (!hasCapacity(server, playerId)) {
            return false;
        }
        QuotaCreationContext.begin(playerId);
        return true;
    }

    public static int getOwnedCount(MinecraftServer server, UUID playerId) {
        return QuotaSavedData.get(server).countOwnedBy(playerId);
    }

    /** 一次读取同一份 SavedData，供 Action Bar 等只需要“已用/上限”的场景使用。 */
    public static QuotaUsage getUsage(MinecraftServer server, UUID playerId) {
        QuotaSavedData data = QuotaSavedData.get(server);
        return new QuotaUsage(data.countOwnedBy(playerId), getLimit(server, playerId, data));
    }

    public static QuotaStatus getStatus(ServerPlayer player) {
        return getStatus(player.getServer(), player.getGameProfile());
    }

    public static QuotaStatus getStatus(MinecraftServer server, GameProfile profile) {
        QuotaSavedData data = QuotaSavedData.get(server);
        return new QuotaStatus(data.countOwnedBy(profile.getId()),
                getLimitInfo(server, profile, data));
    }

    public static int getLimit(ServerPlayer player) {
        return getLimitInfo(player.getServer(), player.getGameProfile()).limit();
    }

    public static int getLimit(MinecraftServer server, UUID playerId) {
        return getLimit(server, playerId, QuotaSavedData.get(server));
    }

    /**
     * 解析离线或在线玩家的有效上限：
     * 优先检查个人覆盖值以跳过档案缓存查询；无覆盖时再通过在线玩家、{@link GameProfileCache}
     * 或最小 UUID {@link GameProfile} 校验 OP 身份（{@code ServerOpList} 按 UUID 索引）。
     */
    private static int getLimit(MinecraftServer server, UUID playerId, QuotaSavedData data) {
        Integer override = data.getPlayerLimitOverride(playerId);
        if (override != null) {
            return override;
        }

        ServerPlayer onlinePlayer = server.getPlayerList().getPlayer(playerId);
        if (onlinePlayer != null) {
            return resolveRoleDefault(server, onlinePlayer.getGameProfile());
        }

        GameProfileCache profileCache = server.getProfileCache();
        GameProfile profile = profileCache == null
                ? null
                : profileCache.get(playerId).orElse(null);
        if (profile == null) {
            profile = new GameProfile(playerId, "");
        }
        return resolveRoleDefault(server, profile);
    }

    public static LimitInfo getLimitInfo(MinecraftServer server, GameProfile profile) {
        return getLimitInfo(server, profile, QuotaSavedData.get(server));
    }

    private static LimitInfo getLimitInfo(MinecraftServer server, GameProfile profile, QuotaSavedData data) {
        Integer override = data.getPlayerLimitOverride(profile.getId());
        if (override != null) {
            return new LimitInfo(override, LimitSource.PLAYER_OVERRIDE);
        }
        // 不缓存 OP 状态，升权/降权后下一次查询或创建立即生效。
        if (server.getPlayerList().isOp(profile)) {
            return new LimitInfo(QuotaConfig.defaultOperatorLimit(), LimitSource.OPERATOR_DEFAULT);
        }
        return new LimitInfo(QuotaConfig.defaultPlayerLimit(), LimitSource.PLAYER_DEFAULT);
    }

    private static int resolveRoleDefault(MinecraftServer server, GameProfile profile) {
        return server.getPlayerList().isOp(profile)
                ? QuotaConfig.defaultOperatorLimit()
                : QuotaConfig.defaultPlayerLimit();
    }

    public static void setPlayerLimit(MinecraftServer server, UUID playerId, int limit) {
        QuotaSavedData.get(server).setPlayerLimitOverride(playerId, limit);
    }

    public static boolean resetPlayerLimit(MinecraftServer server, UUID playerId) {
        return QuotaSavedData.get(server).clearPlayerLimitOverride(playerId);
    }

    /** 返回缺少玩家上下文时供第三方集成使用的普通玩家默认上限。 */
    public static int getLimit() {
        return QuotaConfig.defaultPlayerLimit();
    }

    /** 统一格式化上限数值，负数（-1）统一显示为无限符号 {@code ∞}。 */
    public static String formatLimit(int limit) {
        return limit < 0 ? "∞" : Integer.toString(limit);
    }

    public record LimitInfo(int limit, LimitSource source) {
    }

    public record QuotaStatus(int owned, LimitInfo limitInfo) {
    }

    public record QuotaUsage(int owned, int limit) {
    }

    public enum LimitSource {
        PLAYER_OVERRIDE,
        OPERATOR_DEFAULT,
        PLAYER_DEFAULT
    }
}
