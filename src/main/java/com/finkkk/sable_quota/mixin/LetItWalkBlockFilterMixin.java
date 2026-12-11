package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.PhysicsBlacklist;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 第二层防线扩展（Let It Walk 软挂钩）：
 * 让服务端 TOML 配置中新增的禁物理化方块同样在步行机组装扫描阶段被原生忽略，保留在地面。
 * 仅在检测到 {@code let_it_walk} 时由 {@link CompatMixinPlugin} 按需加载。
 */
@Pseudo
@Mixin(targets = "dev.letitwalk.walker.WalkerAssembler", remap = false)
public abstract class LetItWalkBlockFilterMixin {

    @Inject(
            method = "canAssembleState(Lnet/minecraft/world/level/block/state/BlockState;)Z",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private static void sableQuota$checkPhysicsBlacklist(
            BlockState state,
            CallbackInfoReturnable<Boolean> callback) {
        if (PhysicsBlacklist.isForbidden(state)) {
            callback.setReturnValue(false);
        }
    }
}
