package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.quota.QuotaCreationContext;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 可选兼容（Simulated Coasters）：在玩家右键挂气球并可能物理化方块前建立玩家归属上下文。
 */
@Pseudo
@Mixin(targets = "dev.silvergold.simulatedcoasters.balloon.BalloonAttachInteraction", remap = false)
public abstract class CoastersBalloonInteractionMixin {

    @Unique
    private static final ThreadLocal<Boolean> SABLE_QUOTA_PUSHED = new ThreadLocal<>();

    @Inject(method = "onRightClickBlock", at = @At("HEAD"), require = 0)
    private static void sableQuota$beforeRightClick(
            PlayerInteractEvent.RightClickBlock event,
            CallbackInfo callback) {
        if (event != null && event.getEntity() instanceof ServerPlayer player) {
            QuotaCreationContext.pushScoped(player.getUUID());
            SABLE_QUOTA_PUSHED.set(Boolean.TRUE);
        }
    }

    @Inject(method = "onRightClickBlock", at = @At("RETURN"), require = 0)
    private static void sableQuota$afterRightClick(
            PlayerInteractEvent.RightClickBlock event,
            CallbackInfo callback) {
        if (Boolean.TRUE.equals(SABLE_QUOTA_PUSHED.get())) {
            SABLE_QUOTA_PUSHED.remove();
            QuotaCreationContext.popScoped();
        }
    }
}
