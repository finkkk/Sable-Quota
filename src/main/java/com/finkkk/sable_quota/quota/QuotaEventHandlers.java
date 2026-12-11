package com.finkkk.sable_quota.quota;

import com.finkkk.sable_quota.localization.QuotaFeedback;
import com.finkkk.sable_quota.network.QuotaNetwork;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.UUID;

/**
 * 集中处理与核心配额机制相关的 NeoForge 与 Sable 生命周期事件。
 */
public final class QuotaEventHandlers {

    private QuotaEventHandlers() {
    }

    /**
     * 在玩家破坏已归属物理结构中的方块前，预测是否会导致超额分裂；
     * 若分裂后的新碎片数超出所有者剩余额度，直接取消破坏并提示当前已用/上限。
     */
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)
                || !(event.getPlayer() instanceof ServerPlayer player)) {
            return;
        }

        SubLevel containing = Sable.HELPER.getContaining(level, event.getPos());
        if (!(containing instanceof ServerSubLevel structure)) {
            return;
        }

        QuotaSavedData data = QuotaSavedData.get(level.getServer());
        UUID ownerId = data.getStructureOwner(structure.getUniqueId());
        if (ownerId == null) {
            return;
        }

        int limit = QuotaService.getLimit(level.getServer(), ownerId);
        if (limit < 0) {
            return;
        }

        int owned = data.countOwnedBy(ownerId);
        int availableSlots = Math.max(0, limit - owned);
        if (!StructureSplitGuard.wouldExceedAvailableSlots(
                level, structure, event.getPos(), availableSlots)) {
            return;
        }

        event.setCanceled(true);
        QuotaFeedback.sendSplitBlocked(player, owned, limit);
    }

    /** 为每个服务端维度的 Sable Sub-Level 容器挂载生命周期观察器。 */
    public static void onSubLevelContainerReady(Level level, SubLevelContainer container) {
        if (level instanceof ServerLevel serverLevel && container instanceof ServerSubLevelContainer) {
            container.addObserver(new QuotaLifecycleObserver(serverLevel));
        }
    }

    /**
     * 在每个 Tick 开始前兜底清理可能因网络包异常残留的线程归属上下文。
     */
    public static void onServerTickPre(ServerTickEvent.Pre event) {
        QuotaCreationContext.end();
    }

    /**
     * 在每个 Tick 结束后清理未被结构分配消费的命令上下文，避免跨 Tick 误归属给无关结构。
     */
    public static void onServerTickPost(ServerTickEvent.Post event) {
        QuotaCreationContext.end();
    }

    /** 服务器停止时释放该实例关联的延迟装配队列、网络节流缓存与线程上下文。 */
    public static void onServerStopped(ServerStoppedEvent event) {
        QuotaCreationContext.clearServer(event.getServer());
        QuotaNetwork.clearServerState();
    }
}
