package com.finkkk.sable_quota.quota;

import com.finkkk.sable_quota.SableQuota;
import com.finkkk.sable_quota.localization.QuotaFeedback;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/**
 * 监听 Sable 单个维度容器的生命周期事件，将结构的创建、卸载与永久移除同步到 {@link QuotaSavedData}。
 *
 * <p>核心语义：</p>
 * <ul>
 *     <li>{@link #onSubLevelAdded(SubLevel)}：消费当前线程的待归属玩家上下文并登记所有权。</li>
 *     <li>{@link SubLevelRemovalReason#UNLOADED}：仅更新最后已知坐标，绝不释放额度，防止卸载绕过限制。</li>
 *     <li>{@link SubLevelRemovalReason#REMOVED}：永久移除结构时释放玩家名额并清理持久化记录。</li>
 * </ul>
 */
public final class QuotaLifecycleObserver implements SubLevelObserver {

    private final ServerLevel level;

    public QuotaLifecycleObserver(ServerLevel level) {
        this.level = level;
    }

    @Override
    public void onSubLevelAdded(SubLevel subLevel) {
        UUID ownerId = QuotaCreationContext.consumeCurrentOwner();
        if (ownerId == null) {
            // Sable 本身没有玩家所有者字段，且磁盘重加载也会触发 onSubLevelAdded；
            // 无法归属的系统、世界生成或未接入 API 的第三方创建必须静默放行，不能误记到无关玩家。
            return;
        }

        QuotaSavedData data = QuotaSavedData.get(level.getServer());
        if (data.addStructure(subLevel.getUniqueId(), ownerId)) {
            var position = subLevel.logicalPose().position();
            data.updateStructureLocation(subLevel.getUniqueId(), level.dimension(),
                    position.x(), position.y(), position.z());
            SableQuota.LOGGER.debug("Assigned Sable structure {} to player {}", subLevel.getUniqueId(), ownerId);
            QuotaFeedback.sendProgress(level.getServer(), ownerId);
        }
    }

    @Override
    public void onSubLevelRemoved(SubLevel subLevel, SubLevelRemovalReason reason) {
        QuotaSavedData data = QuotaSavedData.get(level.getServer());
        if (reason == SubLevelRemovalReason.UNLOADED) {
            var position = subLevel.logicalPose().position();
            data.updateStructureLocation(subLevel.getUniqueId(), level.dimension(),
                    position.x(), position.y(), position.z());
            return;
        }
        if (reason != SubLevelRemovalReason.REMOVED) {
            return;
        }

        UUID ownerId = data.removeStructure(subLevel.getUniqueId());
        if (ownerId != null) {
            SableQuota.LOGGER.debug("Released Sable structure {} from player {}", subLevel.getUniqueId(), ownerId);
        }
    }
}
