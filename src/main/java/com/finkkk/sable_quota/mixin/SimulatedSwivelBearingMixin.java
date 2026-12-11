package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.localization.QuotaFeedback;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.finkkk.sable_quota.quota.QuotaService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * 校验 Simulated 1.3.x 旋转轴承（{@code SwivelBearingBlockEntity#assemble}）的跨 Tick 延迟装配。
 *
 * <p>玩家空手右键旋转轴承仅设置 {@code assembleNextTick = true}，真正创建 Sub-Level 发生在下一 Tick 的
 * {@code assemble()} 中。本 Mixin 从 {@link QuotaCreationContext} 取回发起玩家并复核额度；
 * 无法确认发起玩家的自动化触发或已超额的请求都会被直接拒绝。</p>
 */
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.content.blocks.swivel_bearing.SwivelBearingBlockEntity", remap = false)
public abstract class SimulatedSwivelBearingMixin {

    @Unique
    private boolean sableQuota$creationContextStarted;
    @Unique
    private QuotaCreationContext.Scope sableQuota$previousScope;

    @Dynamic("目标方法来自可选的 Simulated 模组")
    @Inject(method = "assemble", at = @At("HEAD"), cancellable = true, remap = false)
    private void sableQuota$blockAssembly(CallbackInfo callback) {
        sableQuota$creationContextStarted = false;
        sableQuota$previousScope = null;

        BlockEntity bearing = (BlockEntity) (Object) this;
        if (!(bearing.getLevel() instanceof ServerLevel level)) {
            return;
        }

        UUID ownerId = QuotaCreationContext.consumeSwivelBearing(level, bearing.getBlockPos());
        if (!DimensionPolicy.isAssemblyAllowed(level, ownerId)) {
            DimensionPolicy.notifyDimensionBlocked(level, ownerId);
            callback.cancel();
            return;
        }
        if (ownerId == null || !QuotaService.hasCapacity(level.getServer(), ownerId)) {
            ServerPlayer player = ownerId == null ? null : level.getServer().getPlayerList().getPlayer(ownerId);
            if (player != null) {
                QuotaFeedback.sendCreationBlocked(player);
            }
            callback.cancel();
            return;
        }

        sableQuota$previousScope = QuotaCreationContext.beginScoped(ownerId);
        sableQuota$creationContextStarted = true;
    }

    @Dynamic("目标方法来自可选的 Simulated 模组")
    @Inject(method = "assemble", at = @At("RETURN"), remap = false)
    private void sableQuota$clearCreationContext(CallbackInfo callback) {
        if (sableQuota$creationContextStarted) {
            QuotaCreationContext.restore(sableQuota$previousScope);
            sableQuota$previousScope = null;
            sableQuota$creationContextStarted = false;
        }
    }
}
