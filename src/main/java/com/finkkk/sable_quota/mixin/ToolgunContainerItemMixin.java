package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.quota.QuotaCreationContext;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 可选兼容（Create Aeronautics Toolgun）：在便携结构容器物品放出已保存载具时建立玩家归属上下文。
 */
@Pseudo
@Mixin(targets = "com.enxv.aeronauticsstructuretool.PortableStructureContainerItem", remap = false)
public abstract class ToolgunContainerItemMixin {

    @Unique
    private QuotaCreationContext.Scope sableQuota$scope;

    @Inject(method = "placeStoredBlueprint", at = @At("HEAD"), require = 0)
    private void sableQuota$beforePlaceStoredBlueprint(
            ServerLevel level,
            UseOnContext context,
            ItemStack stack,
            CallbackInfo callback) {
        if (context != null && context.getPlayer() instanceof ServerPlayer player) {
            this.sableQuota$scope = QuotaCreationContext.beginScoped(player.getUUID());
        }
    }

    @Inject(method = "placeStoredBlueprint", at = @At("RETURN"), require = 0)
    private void sableQuota$afterPlaceStoredBlueprint(
            ServerLevel level,
            UseOnContext context,
            ItemStack stack,
            CallbackInfo callback) {
        if (this.sableQuota$scope != null) {
            QuotaCreationContext.restore(this.sableQuota$scope);
            this.sableQuota$scope = null;
        }
    }
}
