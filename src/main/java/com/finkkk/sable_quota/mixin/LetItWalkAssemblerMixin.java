package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.compat.AddonCompatHelper;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.finkkk.sable_quota.quota.QuotaService;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;

/**
 * 可选兼容（Let It Walk）：在实际执行步行机物理装配（1 个躯干 + 多段腿）时重新校验发起者配额，
 * 并开启批量创建上下文，使全部新分配的 Sub-Level 准确归属至该玩家。
 */
@Pseudo
@Mixin(targets = "dev.letitwalk.walker.BuiltLegAssembler", remap = false)
public abstract class LetItWalkAssemblerMixin {

    @Unique
    private static final ThreadLocal<Boolean> SABLE_QUOTA_PUSHED = new ThreadLocal<>();

    @Inject(
            method = "assemble(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/network/chat/Component;",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private static void sableQuota$beforeAssemble(
            ServerLevel level,
            BlockPos corePos,
            CallbackInfoReturnable<Component> callback) {
        BlockPos immutablePos = corePos.immutable();
        int required = AddonCompatHelper.estimateLetItWalkStructureCount(level, immutablePos);
        if (required <= 0) {
            return;
        }

        UUID ownerId = QuotaCreationContext.peekCurrentOwner();
        if (ownerId == null) {
            ownerId = QuotaCreationContext.getBlockOperator(level, immutablePos);
        }

        if (!DimensionPolicy.isAssemblyAllowed(level, ownerId)) {
            DimensionPolicy.notifyDimensionBlocked(level, ownerId);
            callback.setReturnValue(DimensionPolicy.buildBlockedComponent(level.dimension().location()));
            return;
        }

        if (ownerId == null || !QuotaService.hasCapacity(level.getServer(), ownerId, required)) {
            AddonCompatHelper.notifyBlocked(level.getServer(), ownerId);
            callback.setReturnValue(Component.translatable("message.sable_quota.creation_blocked_generic"));
            return;
        }

        QuotaCreationContext.pushBatchScoped(ownerId, required);
        SABLE_QUOTA_PUSHED.set(Boolean.TRUE);
    }

    @Inject(
            method = "assemble(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/network/chat/Component;",
            at = @At("RETURN"),
            require = 0
    )
    private static void sableQuota$afterAssemble(
            ServerLevel level,
            BlockPos corePos,
            CallbackInfoReturnable<Component> callback) {
        if (Boolean.TRUE.equals(SABLE_QUOTA_PUSHED.get())) {
            SABLE_QUOTA_PUSHED.remove();
            QuotaCreationContext.popScoped();
        }
    }
}
