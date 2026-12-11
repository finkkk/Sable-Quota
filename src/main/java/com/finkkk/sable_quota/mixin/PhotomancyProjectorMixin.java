package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.compat.AddonCompatHelper;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.finkkk.sable_quota.quota.QuotaService;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * 可选兼容（Sable Photomancy）：拦截生存投影仪（Projector）的手动激活与红石激活，
 * 在扫描前与正式投放前均按胶片子物理体数量校验最后操作者配额，并建立批量归属上下文。
 */
@Pseudo
@Mixin(targets = "dev.rew1nd.sableschematicapi.survival.projector.ProjectorBlockEntity", remap = false)
public abstract class PhotomancyProjectorMixin {

    @Shadow
    private int bodyCount;

    @Shadow
    private void fail(String status) {
    }

    @Unique
    private QuotaCreationContext.Scope sableQuota$placeScope;

    @Inject(method = "begin(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void sableQuota$beforeBegin(Entity actor, CallbackInfo callback) {
        BlockEntity blockEntity = (BlockEntity) (Object) this;
        if (!(blockEntity.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }

        BlockPos pos = blockEntity.getBlockPos();
        if (actor instanceof ServerPlayer player) {
            QuotaCreationContext.rememberBlockOperator(serverLevel, pos, player.getUUID());
        }

        UUID ownerId = actor instanceof ServerPlayer player
                ? player.getUUID()
                : QuotaCreationContext.getBlockOperator(serverLevel, pos);
        if (!DimensionPolicy.isAssemblyAllowed(serverLevel, ownerId)) {
            DimensionPolicy.notifyDimensionBlocked(serverLevel, ownerId);
            this.fail("message.sable_quota.dimension_blocked_generic");
            callback.cancel();
            return;
        }
        int required = Math.max(1, this.bodyCount);
        if (ownerId == null || !QuotaService.hasCapacity(serverLevel.getServer(), ownerId, required)) {
            AddonCompatHelper.notifyBlocked(serverLevel.getServer(), ownerId);
            this.fail("message.sable_quota.creation_blocked_generic");
            callback.cancel();
        }
    }

    @Inject(
            method = "place(Lnet/minecraft/server/level/ServerLevel;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void sableQuota$beforePlace(ServerLevel level, CallbackInfo callback) {
        BlockPos pos = ((BlockEntity) (Object) this).getBlockPos();
        UUID ownerId = QuotaCreationContext.getBlockOperator(level, pos);
        if (!DimensionPolicy.isAssemblyAllowed(level, ownerId)) {
            DimensionPolicy.notifyDimensionBlocked(level, ownerId);
            this.fail("message.sable_quota.dimension_blocked_generic");
            callback.cancel();
            return;
        }
        int required = Math.max(1, this.bodyCount);
        if (ownerId == null || !QuotaService.hasCapacity(level.getServer(), ownerId, required)) {
            AddonCompatHelper.notifyBlocked(level.getServer(), ownerId);
            this.fail("message.sable_quota.creation_blocked_generic");
            callback.cancel();
            return;
        }
        this.sableQuota$placeScope = QuotaCreationContext.beginBatchScoped(ownerId, required);
    }

    @Inject(method = "place(Lnet/minecraft/server/level/ServerLevel;)V", at = @At("RETURN"), require = 0)
    private void sableQuota$afterPlace(ServerLevel level, CallbackInfo callback) {
        if (this.sableQuota$placeScope != null) {
            QuotaCreationContext.restore(this.sableQuota$placeScope);
            this.sableQuota$placeScope = null;
        }
    }
}
