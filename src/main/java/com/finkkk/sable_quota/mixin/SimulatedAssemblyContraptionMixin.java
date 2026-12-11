package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.PhysicsBlacklist;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 第二层防线（Create Aeronautics / Simulated 软挂钩）：
 * 让服务端 TOML 配置中新增的禁物理化方块同样触发航空学物理组装器的原生不可移动报错与方块高亮。
 * 仅在检测到 {@code simulated} 时由 {@link CompatMixinPlugin} 按需加载。
 */
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.util.assembly.SimAssemblyContraption", remap = false)
public abstract class SimulatedAssemblyContraptionMixin {

    @Inject(
            method = "movementAllowed(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)Z",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void sableQuota$checkPhysicsBlacklist(
            BlockState state,
            Level level,
            BlockPos pos,
            CallbackInfoReturnable<Boolean> callback) {
        if (PhysicsBlacklist.isForbidden(state)) {
            callback.setReturnValue(false);
        }
    }
}
