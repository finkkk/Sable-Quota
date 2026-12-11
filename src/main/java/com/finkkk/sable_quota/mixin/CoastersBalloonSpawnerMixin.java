package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.compat.AddonCompatHelper;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 可选兼容（Simulated Coasters）：拦截气球附着创建新物理体，配额不足时返回 {@code null} 以避免消耗气球物品。
 */
@Pseudo
@Mixin(targets = "dev.silvergold.simulatedcoasters.balloon.BalloonSpawner", remap = false)
public abstract class CoastersBalloonSpawnerMixin {

    @Inject(method = "tryAttach", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sableQuota$beforeTryAttach(
            ServerLevel level,
            BlockPos pos,
            CallbackInfoReturnable<ServerSubLevel> callback) {
        if (AddonCompatHelper.requireCapacityForCurrentOwner(level, 1) == null) {
            callback.setReturnValue(null);
        }
    }
}
