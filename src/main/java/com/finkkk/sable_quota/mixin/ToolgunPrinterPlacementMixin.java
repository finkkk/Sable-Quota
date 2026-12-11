package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.quota.QuotaCreationContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;

/**
 * 可选兼容（Create Aeronautics Toolgun）：在便携结构打印机放置蓝图时建立玩家归属上下文。
 */
@Pseudo
@Mixin(targets = "com.enxv.aeronauticsstructuretool.printer.PortableStructurePrinterPlacement", remap = false)
public abstract class ToolgunPrinterPlacementMixin {

    @Unique
    private static final ThreadLocal<Boolean> SABLE_QUOTA_PUSHED = new ThreadLocal<>();

    @Inject(method = "placeBlueprint", at = @At("HEAD"), require = 0)
    private static void sableQuota$beforePlaceBlueprint(
            ServerLevel level,
            BlockPos pos,
            ServerPlayer player,
            String name,
            byte[] blueprintBytes,
            UUID ownerUuid,
            @Coerce Object observer,
            CallbackInfoReturnable<Object> callback) {
        UUID resolvedOwner = player != null ? player.getUUID() : ownerUuid;
        if (resolvedOwner != null) {
            QuotaCreationContext.pushScoped(resolvedOwner);
            SABLE_QUOTA_PUSHED.set(Boolean.TRUE);
        }
    }

    @Inject(method = "placeBlueprint", at = @At("RETURN"), require = 0)
    private static void sableQuota$afterPlaceBlueprint(
            ServerLevel level,
            BlockPos pos,
            ServerPlayer player,
            String name,
            byte[] blueprintBytes,
            UUID ownerUuid,
            @Coerce Object observer,
            CallbackInfoReturnable<Object> callback) {
        if (Boolean.TRUE.equals(SABLE_QUOTA_PUSHED.get())) {
            SABLE_QUOTA_PUSHED.remove();
            QuotaCreationContext.popScoped();
        }
    }
}
