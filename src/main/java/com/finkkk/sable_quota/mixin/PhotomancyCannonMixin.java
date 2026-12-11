package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.compat.AddonCompatHelper;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.finkkk.sable_quota.quota.QuotaService;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * 可选兼容（Sable Photomancy）：在生存蓝图炮（Blueprint Cannon）每次推进增量建造前检查剩余未分配的 Sub-Level 配额；
 * 若无归属操作者或名额不足，则安全暂停蓝图炮并写入状态提示，避免抛出未捕获异常导致服务端 Tick 崩溃。
 */
@Pseudo
@Mixin(targets = "dev.rew1nd.sableschematicapi.survival.BlueprintCannonBlockEntity", remap = false)
public abstract class PhotomancyCannonMixin {

    @Shadow
    private boolean active;

    @Shadow
    private int printCooldownTicks;

    @Shadow
    private String lastMessage;

    @Shadow
    private void markDirtyAndSync() {
    }

    @Unique
    private QuotaCreationContext.Scope sableQuota$tickScope;

    @Inject(
            method = "tickServer(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/block/state/BlockState;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Ldev/rew1nd/sableschematicapi/survival/SableBlueprintIncrementalPlacer;step(Lnet/minecraft/server/level/ServerLevel;Ldev/rew1nd/sableschematicapi/blueprint/SableBlueprint;Ldev/rew1nd/sableschematicapi/survival/BlueprintPlacementPlan;Ldev/rew1nd/sableschematicapi/survival/BlueprintBuildProgress;Ldev/rew1nd/sableschematicapi/api/blueprint/survival/BlueprintBuildTickBudget;Ldev/rew1nd/sableschematicapi/api/blueprint/survival/BlueprintBuildMaterialBudget;)Ldev/rew1nd/sableschematicapi/api/blueprint/survival/BlueprintBuildStepResult;"
            ),
            cancellable = true,
            require = 0
    )
    private void sableQuota$beforeCannonStep(ServerLevel level, BlockState state, CallbackInfo callback) {
        int remaining = AddonCompatHelper.countPhotomancyCannonRemainingSubLevels(this);
        if (remaining <= 0) {
            return;
        }

        BlockPos pos = ((BlockEntity) (Object) this).getBlockPos();
        UUID ownerId = QuotaCreationContext.getBlockOperator(level, pos);
        if (!DimensionPolicy.isAssemblyAllowed(level, ownerId)) {
            this.active = false;
            this.printCooldownTicks = 0;
            this.lastMessage = DimensionPolicy.buildBlockedComponent(level.dimension().location()).getString();
            this.markDirtyAndSync();
            DimensionPolicy.notifyDimensionBlocked(level, ownerId);
            callback.cancel();
            return;
        }
        if (ownerId == null || !QuotaService.hasCapacity(level.getServer(), ownerId, remaining)) {
            this.active = false;
            this.printCooldownTicks = 0;
            this.lastMessage = Component.translatable("message.sable_quota.creation_blocked_generic").getString();
            this.markDirtyAndSync();
            AddonCompatHelper.notifyBlocked(level.getServer(), ownerId);
            callback.cancel();
            return;
        }

        this.sableQuota$tickScope = QuotaCreationContext.beginBatchScoped(ownerId, remaining);
    }

    @Inject(
            method = "tickServer(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/block/state/BlockState;)V",
            at = @At("RETURN"),
            require = 0
    )
    private void sableQuota$afterTickServer(ServerLevel level, BlockState state, CallbackInfo callback) {
        if (this.sableQuota$tickScope != null) {
            QuotaCreationContext.restore(this.sableQuota$tickScope);
            this.sableQuota$tickScope = null;
        }
    }
}
