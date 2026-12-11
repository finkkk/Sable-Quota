package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import dev.ryanhcode.sable.Sable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 Simulated 1.3.x 物理装配器（{@code PhysicsAssemblerBlockEntity#assembleOrDisassemble}）的服务端执行边界
 * 阻止无归属创建。
 *
 * <p>Simulated 1.3.3 允许 Create 机械手（{@code DeployerFakePlayer}）直接触发物理装配器；
 * 机械手绕过了客户端 {@code AssemblePacket}，不存在有效玩家上下文，因此会在此处被安全拦截，
 * 防止自动化机器无限刷出无归属物理结构。位于 Sub-Level 内的装配器属于拆卸回收操作，始终放行。</p>
 */
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.content.blocks.physics_assembler.PhysicsAssemblerBlockEntity", remap = false)
public abstract class SimulatedPhysicsAssemblerMixin {

    @Dynamic("目标方法来自可选的 Simulated 模组")
    @Inject(method = "assembleOrDisassemble", at = @At("HEAD"), cancellable = true, remap = false)
    private void sableQuota$blockAssembly(CallbackInfo callback) {
        BlockEntity assembler = (BlockEntity) (Object) this;
        if (!(assembler.getLevel() instanceof ServerLevel level)) {
            return;
        }

        // 位于 Sub-Level 内表示正在拆卸现有结构，而非创建新结构。
        if (Sable.HELPER.getContaining(level, assembler.getBlockPos()) == null) {
            if (!QuotaCreationContext.isActive()) {
                callback.cancel();
                return;
            }
            if (!DimensionPolicy.isAssemblyAllowed(level, QuotaCreationContext.peekCurrentOwner())) {
                DimensionPolicy.notifyDimensionBlocked(level, QuotaCreationContext.peekCurrentOwner());
                callback.cancel();
            }
        }
    }

    @Dynamic("目标方法来自可选的 Simulated 模组")
    @Inject(method = "assembleOrDisassemble", at = @At("RETURN"), remap = false)
    private void sableQuota$clearCreationContext(CallbackInfo callback) {
        if (QuotaCreationContext.isActive()) {
            QuotaCreationContext.end();
        }
    }
}
