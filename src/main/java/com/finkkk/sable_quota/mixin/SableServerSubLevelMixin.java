package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.SableQuota;
import com.finkkk.sable_quota.localization.QuotaFeedback;
import com.finkkk.sable_quota.quota.QuotaSavedData;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

/**
 * Sable 拆分物理结构时，让新生成子结构继承来源结构的配额所有者。
 *
 * <p>在 Sable 2.0.6 中，{@code SubLevelAssemblyHelper#kickFromContainingSubLevel} 会在方块迁移完成后
 * 调用 {@code ServerSubLevel#setSplitFrom}。若新结构此前已通过玩家创建上下文（例如旋转轴承）认领了所有者，
 * {@link QuotaSavedData#inheritStructure(UUID, UUID)} 不会覆盖既有归属。</p>
 */
@Mixin(value = ServerSubLevel.class, remap = false)
public abstract class SableServerSubLevelMixin {

    @Inject(method = "setSplitFrom", at = @At("RETURN"), remap = false)
    private void sableQuota$inheritSplitOwner(ServerSubLevel source, Pose3d originalPose, CallbackInfo callback) {
        ServerSubLevel split = (ServerSubLevel) (Object) this;
        if (source == null || split.isRemoved()) {
            return;
        }

        QuotaSavedData data = QuotaSavedData.get(split.getLevel().getServer());
        UUID ownerId = data.inheritStructure(split.getUniqueId(), source.getUniqueId());
        if (ownerId == null) {
            return;
        }

        var position = split.logicalPose().position();
        data.updateStructureLocation(split.getUniqueId(), split.getLevel().dimension(),
                position.x(), position.y(), position.z());
        SableQuota.LOGGER.debug("Inherited Sable structure {} ownership from {}",
                split.getUniqueId(), source.getUniqueId());

        // Sable 的 SubLevelHeatMapManager#split 会在 assembleBlocks 返回后立即销毁无质量碎片；
        // 对这类即将销毁的碎片跳过 Action Bar 进度提示，避免玩家看到虚高的瞬间计数。
        var massTracker = split.getSelfMassTracker();
        if (massTracker != null && massTracker.getCenterOfMass() != null && massTracker.getMass() > 0.0) {
            QuotaFeedback.sendProgress(split.getLevel().getServer(), ownerId);
        }
    }
}
