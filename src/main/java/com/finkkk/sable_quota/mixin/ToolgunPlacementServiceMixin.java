package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.compat.AddonCompatHelper;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import org.joml.Quaterniond;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 可选兼容（Create Aeronautics Toolgun）：在原生蓝图批量分配 Sub-Level 前统一校验发起玩家配额。
 * 配额不足时抛出真实 {@code IOException}，由工具枪/容器/打印机外层逻辑安全捕获，避免误消耗物品或残留半成品物理体。
 */
@Pseudo
@Mixin(targets = "com.enxv.aeronauticsstructuretool.blueprint.placement.NativeBlueprintPlacementService", remap = false)
public abstract class ToolgunPlacementServiceMixin {

    @Unique
    private static final ThreadLocal<Boolean> SABLE_QUOTA_PUSHED = new ThreadLocal<>();

    @Inject(method = "allocateSublevels", at = @At("HEAD"), require = 0)
    private static void sableQuota$beforeAllocateSublevels(
            ServerLevel level,
            ServerSubLevelContainer container,
            List<?> blueprints,
            Pose3d anchorPose,
            Quaterniond rotation,
            double scale,
            Map<?, ?> loadedByUuid,
            List<?> allocatedSubLevels,
            CallbackInfo callback) {
        int required = Math.max(1, blueprints == null ? 1 : blueprints.size());
        UUID currentOwner = QuotaCreationContext.peekCurrentOwner();
        if (!DimensionPolicy.isAssemblyAllowed(level, currentOwner)) {
            DimensionPolicy.notifyDimensionBlocked(level, currentOwner);
            AddonCompatHelper.throwIOException(
                    DimensionPolicy.buildBlockedComponent(level.dimension().location()).getString());
            return;
        }
        UUID ownerId = AddonCompatHelper.requireCapacityForCurrentOwner(level, required);
        if (ownerId == null) {
            AddonCompatHelper.throwIOException(
                    Component.translatable("message.sable_quota.creation_blocked_generic").getString());
            return;
        }

        QuotaCreationContext.pushBatchScoped(ownerId, required);
        SABLE_QUOTA_PUSHED.set(Boolean.TRUE);
    }

    @Inject(method = "allocateSublevels", at = @At("RETURN"), require = 0)
    private static void sableQuota$afterAllocateSublevels(
            ServerLevel level,
            ServerSubLevelContainer container,
            List<?> blueprints,
            Pose3d anchorPose,
            Quaterniond rotation,
            double scale,
            Map<?, ?> loadedByUuid,
            List<?> allocatedSubLevels,
            CallbackInfo callback) {
        if (Boolean.TRUE.equals(SABLE_QUOTA_PUSHED.get())) {
            SABLE_QUOTA_PUSHED.remove();
            QuotaCreationContext.popScoped();
        }
    }
}
