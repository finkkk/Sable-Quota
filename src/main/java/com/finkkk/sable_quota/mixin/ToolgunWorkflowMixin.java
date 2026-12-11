package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.quota.QuotaCreationContext;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 可选兼容（Create Aeronautics Toolgun）：在工具枪加载蓝图时建立玩家归属上下文。
 */
@Pseudo
@Mixin(targets = "com.enxv.aeronauticsstructuretool.toolgun.blueprint.BlueprintToolWorkflow", remap = false)
public abstract class ToolgunWorkflowMixin {

    @Unique
    private static final ThreadLocal<Boolean> SABLE_QUOTA_PUSHED = new ThreadLocal<>();

    @Inject(method = "load", at = @At("HEAD"), require = 0)
    private static void sableQuota$beforeLoad(
            ServerPlayer player,
            @Coerce Object request,
            CallbackInfoReturnable<Object> callback) {
        if (player != null) {
            QuotaCreationContext.pushScoped(player.getUUID());
            SABLE_QUOTA_PUSHED.set(Boolean.TRUE);
        }
    }

    @Inject(method = "load", at = @At("RETURN"), require = 0)
    private static void sableQuota$afterLoad(
            ServerPlayer player,
            @Coerce Object request,
            CallbackInfoReturnable<Object> callback) {
        if (Boolean.TRUE.equals(SABLE_QUOTA_PUSHED.get())) {
            SABLE_QUOTA_PUSHED.remove();
            QuotaCreationContext.popScoped();
        }
    }
}
