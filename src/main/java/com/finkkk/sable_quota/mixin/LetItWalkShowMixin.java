package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.compat.AddonCompatHelper;
import com.finkkk.sable_quota.localization.QuotaFeedback;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.finkkk.sable_quota.quota.QuotaService;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 可选兼容（Let It Walk）：在步行机装配演出启动前记录发起玩家并预校验全部躯干与腿段所需的配额，
 * 配额不足时直接拒绝启动演出并向玩家返回本地化提示。
 */
@Pseudo
@Mixin(targets = "dev.letitwalk.walker.WalkerAssemblyShow", remap = false)
public abstract class LetItWalkShowMixin {

    @Inject(
            method = "begin(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/server/level/ServerPlayer;)Lnet/minecraft/network/chat/Component;",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private static void sableQuota$beforeBegin(
            ServerLevel level,
            BlockPos corePos,
            ServerPlayer player,
            CallbackInfoReturnable<Component> callback) {
        BlockPos immutablePos = corePos.immutable();
        if (player != null) {
            QuotaCreationContext.rememberBlockOperator(level, immutablePos, player.getUUID());
        }

        int required = AddonCompatHelper.estimateLetItWalkStructureCount(level, immutablePos);
        if (required <= 0) {
            // 结构本身校验未通过，交由原模组报告构建问题。
            return;
        }

        if (!DimensionPolicy.isAssemblyAllowed(level, player != null ? player.getUUID() : null)) {
            if (player != null) {
                DimensionPolicy.notifyDimensionBlocked(player, level.dimension().location());
            }
            callback.setReturnValue(DimensionPolicy.buildBlockedComponent(level.dimension().location()));
            return;
        }

        if (player == null || !QuotaService.hasCapacity(player, required)) {
            if (player != null) {
                QuotaFeedback.sendCreationBlocked(player);
            }
            callback.setReturnValue(Component.translatable("message.sable_quota.creation_blocked_generic"));
        }
    }
}
