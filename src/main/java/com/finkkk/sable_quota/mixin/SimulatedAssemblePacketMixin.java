package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.compat.SimulatedCompatHandler;
import com.finkkk.sable_quota.localization.QuotaFeedback;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.finkkk.sable_quota.quota.QuotaService;
import dev.ryanhcode.sable.Sable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 Simulated 1.3.x 物理装配器网络包（{@code AssemblePacket#handle}）进入服务端处理时校验额度并建立玩家归属上下文。
 *
 * <p>目标属于可选依赖 Simulated（以及 Create Aeronautics 1.3.3 内置版），因此采用 {@code @Pseudo}
 * 配合 {@code @Coerce Object}，既不强耦合 Veil/Simulated 类路径，又能保证未安装时安全跳过。</p>
 */
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.network.packets.AssemblePacket", remap = false)
public abstract class SimulatedAssemblePacketMixin {

    /** 与 Simulated 1.3.3 {@code AssemblePacket#handle} 一致的交互距离阈值。 */
    @Unique
    private static final double ASSEMBLER_INTERACTION_RANGE = 4.0;

    @Unique
    private boolean sableQuota$creationContextStarted;
    @Unique
    private QuotaCreationContext.Scope sableQuota$previousScope;

    @Shadow(remap = false)
    public abstract BlockPos pos();

    @Dynamic("目标方法来自可选的 Simulated 模组")
    @Inject(method = "handle", at = @At("HEAD"), cancellable = true, remap = false)
    private void sableQuota$notifyPlayer(@Coerce Object context, CallbackInfo callback) {
        sableQuota$creationContextStarted = false;
        sableQuota$previousScope = null;

        ServerPlayer player = SimulatedCompatHandler.resolvePacketPlayer(context);
        if (player == null) {
            return;
        }

        BlockPos targetPos = pos();
        ServerLevel level = player.serverLevel();
        // 与 Simulated 原逻辑对齐：先确认玩家在有效交互距离内且目标方块实体存在，
        // 同时放行位于 Sub-Level 内部的拆卸请求，避免误报额度不足或污染归属上下文。
        if (!player.canInteractWithBlock(targetPos, ASSEMBLER_INTERACTION_RANGE)
                || level.getBlockEntity(targetPos) == null
                || Sable.HELPER.getContaining(level, targetPos) != null) {
            return;
        }

        if (!DimensionPolicy.isAssemblyAllowed(level, player.getUUID())) {
            DimensionPolicy.notifyDimensionBlocked(player, level.dimension().location());
            callback.cancel();
            return;
        }

        if (!QuotaService.hasCapacity(player)) {
            QuotaFeedback.sendCreationBlocked(player);
            callback.cancel();
            return;
        }

        sableQuota$previousScope = QuotaCreationContext.beginScoped(player.getUUID());
        sableQuota$creationContextStarted = true;
    }

    @Dynamic("目标方法来自可选的 Simulated 模组")
    @Inject(method = "handle", at = @At("RETURN"), remap = false)
    private void sableQuota$clearCreationContext(@Coerce Object context, CallbackInfo callback) {
        if (sableQuota$creationContextStarted) {
            QuotaCreationContext.restore(sableQuota$previousScope);
            sableQuota$previousScope = null;
            sableQuota$creationContextStarted = false;
        }
    }
}
