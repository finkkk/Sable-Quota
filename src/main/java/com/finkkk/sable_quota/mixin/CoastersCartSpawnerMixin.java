package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.compat.AddonCompatHelper;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 可选兼容（Simulated Coasters）：拦截过山车车厢生成新物理体（所有重载均委托至此 5 参方法），
 * 配额不足时返回 {@code null} 以避免消耗车厢物品。
 */
@Pseudo
@Mixin(targets = "dev.silvergold.simulatedcoasters.track.cart.CoasterCartSpawner", remap = false)
public abstract class CoastersCartSpawnerMixin {

    @Inject(
            method = "spawnMinimalContraption(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/phys/Vec3;Lorg/joml/Quaterniond;Ldev/silvergold/simulatedcoasters/track/graph/CoasterPathTrackFrame$GraphHit;Z)Ldev/ryanhcode/sable/sublevel/ServerSubLevel;",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private static void sableQuota$beforeSpawnCart(
            ServerLevel level,
            Vec3 position,
            Quaterniond rotation,
            @Coerce Object graphHit,
            boolean snapToTrack,
            CallbackInfoReturnable<ServerSubLevel> callback) {
        if (AddonCompatHelper.requireCapacityForCurrentOwner(level, 1) == null) {
            callback.setReturnValue(null);
        }
    }
}
