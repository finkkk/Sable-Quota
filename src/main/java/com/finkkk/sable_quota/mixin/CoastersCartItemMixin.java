package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.quota.QuotaCreationContext;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 可选兼容（Simulated Coasters）：在玩家使用过山车车厢物品放置物理车厢时建立归属上下文。
 */
@Pseudo
@Mixin(targets = "dev.silvergold.simulatedcoasters.item.CoasterCartItem", remap = false)
public abstract class CoastersCartItemMixin {

    @Unique
    private QuotaCreationContext.Scope sableQuota$scope;

    @Inject(method = "useOn", at = @At("HEAD"), require = 0)
    private void sableQuota$beforeUseOn(
            UseOnContext context,
            CallbackInfoReturnable<InteractionResult> callback) {
        if (context != null && context.getPlayer() instanceof ServerPlayer player) {
            this.sableQuota$scope = QuotaCreationContext.beginScoped(player.getUUID());
        }
    }

    @Inject(method = "useOn", at = @At("RETURN"), require = 0)
    private void sableQuota$afterUseOn(
            UseOnContext context,
            CallbackInfoReturnable<InteractionResult> callback) {
        if (this.sableQuota$scope != null) {
            QuotaCreationContext.restore(this.sableQuota$scope);
            this.sableQuota$scope = null;
        }
    }
}
