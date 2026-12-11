package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.compat.SimulatedCompatHandler;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 可选兼容（Simulated）：在禁止物理化的维度中直接拦截蜂蜜胶调整范围数据包（{@code HoneyGlueChangeBoundsPacket#handle}）。
 * 未安装 Simulated 时由 {@link CompatMixinPlugin} 静默跳过。
 */
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.network.packets.honey_glue.HoneyGlueChangeBoundsPacket", remap = false)
public abstract class SimulatedHoneyGlueChangeBoundsPacketMixin {

    @Dynamic("目标方法来自可选的 Simulated 模组")
    @Inject(method = "handle", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void sableQuota$blockHoneyGlueEditInRestrictedDimension(@Coerce Object context, CallbackInfo callback) {
        ServerPlayer player = SimulatedCompatHandler.resolvePacketPlayer(context);
        if (player != null && !DimensionPolicy.isAssemblyAllowed(player.serverLevel(), player.getUUID())) {
            DimensionPolicy.notifyHoneyGlueBlocked(player, player.serverLevel().dimension().location());
            callback.cancel();
        }
    }
}
