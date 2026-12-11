package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.compat.AddonCompatHelper;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;

/**
 * 可选兼容（Sable Photomancy）：在即时蓝图放置分配 Sub-Level 前按蓝图子结构总数校验玩家配额，
 * 配额不足时抛出 {@link IllegalStateException} 由上层工具服务捕获并转为失败反馈。
 */
@Pseudo
@Mixin(targets = "dev.rew1nd.sableschematicapi.blueprint.SableBlueprintPlacer", remap = false)
public abstract class PhotomancyBlueprintPlacerMixin {

    @Unique
    private static final ThreadLocal<Boolean> SABLE_QUOTA_PUSHED = new ThreadLocal<>();

    @Inject(
            method = "place(Lnet/minecraft/server/level/ServerLevel;Ldev/rew1nd/sableschematicapi/blueprint/SableBlueprint;Ldev/rew1nd/sableschematicapi/survival/BlueprintPlacementPlan;)Ldev/rew1nd/sableschematicapi/blueprint/SableBlueprintPlacer$Result;",
            at = @At("HEAD"),
            require = 0
    )
    private static void sableQuota$beforePlace(
            ServerLevel level,
            @Coerce Object blueprint,
            @Coerce Object plan,
            CallbackInfoReturnable<Object> callback) {
        int required = AddonCompatHelper.countPhotomancyBlueprintSubLevels(blueprint);
        UUID currentOwner = QuotaCreationContext.peekCurrentOwner();
        if (!DimensionPolicy.isAssemblyAllowed(level, currentOwner)) {
            DimensionPolicy.notifyDimensionBlocked(level, currentOwner);
            throw new IllegalStateException(
                    DimensionPolicy.buildBlockedComponent(level.dimension().location()).getString());
        }
        UUID ownerId = AddonCompatHelper.requireCapacityForCurrentOwner(level, required);
        if (ownerId == null) {
            throw new IllegalStateException(
                    Component.translatable("message.sable_quota.creation_blocked_generic").getString());
        }

        QuotaCreationContext.pushBatchScoped(ownerId, required);
        SABLE_QUOTA_PUSHED.set(Boolean.TRUE);
    }

    @Inject(
            method = "place(Lnet/minecraft/server/level/ServerLevel;Ldev/rew1nd/sableschematicapi/blueprint/SableBlueprint;Ldev/rew1nd/sableschematicapi/survival/BlueprintPlacementPlan;)Ldev/rew1nd/sableschematicapi/blueprint/SableBlueprintPlacer$Result;",
            at = @At("RETURN"),
            require = 0
    )
    private static void sableQuota$afterPlace(
            ServerLevel level,
            @Coerce Object blueprint,
            @Coerce Object plan,
            CallbackInfoReturnable<Object> callback) {
        if (Boolean.TRUE.equals(SABLE_QUOTA_PUSHED.get())) {
            SABLE_QUOTA_PUSHED.remove();
            QuotaCreationContext.popScoped();
        }
    }
}
