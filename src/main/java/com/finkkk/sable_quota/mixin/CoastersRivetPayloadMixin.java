package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.quota.QuotaCreationContext;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 可选兼容（Simulated Coasters）：在服务端处理铆钉放置网络包时建立玩家归属上下文。
 */
@Pseudo
@Mixin(targets = "dev.silvergold.simulatedcoasters.rivet.RivetPlacePayload", remap = false)
public abstract class CoastersRivetPayloadMixin {

    @Unique
    private static final ThreadLocal<Boolean> SABLE_QUOTA_PUSHED = new ThreadLocal<>();

    @Inject(method = "lambda$handleOnServer$2", at = @At("HEAD"), require = 0)
    private static void sableQuota$beforeHandleRivet(
            IPayloadContext context,
            @Coerce Object payload,
            CallbackInfo callback) {
        if (context != null && context.player() instanceof ServerPlayer player) {
            QuotaCreationContext.pushScoped(player.getUUID());
            SABLE_QUOTA_PUSHED.set(Boolean.TRUE);
        }
    }

    @Inject(method = "lambda$handleOnServer$2", at = @At("RETURN"), require = 0)
    private static void sableQuota$afterHandleRivet(
            IPayloadContext context,
            @Coerce Object payload,
            CallbackInfo callback) {
        if (Boolean.TRUE.equals(SABLE_QUOTA_PUSHED.get())) {
            SABLE_QUOTA_PUSHED.remove();
            QuotaCreationContext.popScoped();
        }
    }
}
