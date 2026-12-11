package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.compat.AddonCompatHelper;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 可选兼容（Simulated Coasters）：拦截铆钉放置创建新物理体，配额不足时返回 {@code null} 以避免消耗铆钉物品。
 */
@Pseudo
@Mixin(targets = "dev.silvergold.simulatedcoasters.rivet.RivetSpawner", remap = false)
public abstract class CoastersRivetSpawnerMixin {

    @Inject(method = "tryPlace", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sableQuota$beforeTryPlace(
            ServerLevel level,
            @Coerce Object resolved,
            CallbackInfoReturnable<ServerSubLevel> callback) {
        if (AddonCompatHelper.requireCapacityForCurrentOwner(level, 1) == null) {
            callback.setReturnValue(null);
        }
    }
}
