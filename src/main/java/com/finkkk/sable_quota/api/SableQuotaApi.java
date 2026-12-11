package com.finkkk.sable_quota.api;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.localization.QuotaFeedback;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.finkkk.sable_quota.quota.QuotaService;
import net.minecraft.server.level.ServerPlayer;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 供第三方模组代表玩家查询配额或安全创建单个 Sable 物理结构的公开 API。
 */
public final class SableQuotaApi {

    private SableQuotaApi() {
    }

    /** 检查指定在线玩家是否仍有剩余结构名额。 */
    public static boolean hasCapacity(ServerPlayer player) {
        return QuotaService.hasCapacity(Objects.requireNonNull(player, "player"));
    }

    /** 返回指定玩家当前已登记归属的物理结构数量。 */
    public static int getOwnedCount(ServerPlayer player) {
        Objects.requireNonNull(player, "player");
        return QuotaService.getOwnedCount(player.getServer(), player.getUUID());
    }

    /** 返回普通玩家的全局默认上限（{@code -1} 表示无限）。 */
    public static int getLimit() {
        return QuotaService.getLimit();
    }

    /** 返回指定玩家当前的有效上限（按“个人覆盖 &gt; OP 默认 &gt; 普通默认”解析，{@code -1} 表示无限）。 */
    public static int getLimit(ServerPlayer player) {
        return QuotaService.getLimit(Objects.requireNonNull(player, "player"));
    }

    /**
     * 检查额度、将下一次 Sable 分配归属到 {@code player}，并在回调结束后恢复外层上下文。
     *
     * <p>单次回调最多只能创建一个 Sub-Level。额度不足或回调返回 {@code null} 时返回 {@link Optional#empty()}；
     * 额度不足时会同时向玩家发送 Action Bar 提示。</p>
     *
     * @param player   发起创建的玩家
     * @param creation 执行 Sub-Level 分配的回调
     * @param <T>      回调返回值类型
     * @return 分配成功时的返回值包装，否则返回空值
     */
    public static <T> Optional<T> createStructure(ServerPlayer player, Supplier<? extends T> creation) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(creation, "creation");

        if (!DimensionPolicy.isAssemblyAllowed(player.serverLevel(), player.getUUID())) {
            DimensionPolicy.notifyDimensionBlocked(player, player.serverLevel().dimension().location());
            return Optional.empty();
        }

        if (!QuotaService.hasCapacity(player)) {
            QuotaFeedback.sendCreationBlocked(player);
            return Optional.empty();
        }

        QuotaCreationContext.Scope previousScope = QuotaCreationContext.beginScoped(player.getUUID());
        try {
            return Optional.ofNullable(creation.get());
        } finally {
            QuotaCreationContext.restore(previousScope);
        }
    }
}
