package com.finkkk.sable_quota.quota;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 按需定位物理结构；查询过程只检查内存中已加载的容器或持久化最后已知坐标，
 * 绝不触发区块加载或唤醒休眠中的 Sub-Level。
 */
public final class StructureLocationService {

    private StructureLocationService() {
    }

    public static List<UUID> getOwnedStructureIds(MinecraftServer server, UUID playerId) {
        return QuotaSavedData.get(server).getStructuresOwnedBy(playerId);
    }

    /**
     * 定位指定结构的当前位置或最后已知位置。
     * 若结构当前已加载，会顺带刷新持久化数据中的最后已知坐标。
     */
    public static Optional<LocatedStructure> locate(MinecraftServer server, UUID structureId) {
        QuotaSavedData data = QuotaSavedData.get(server);
        QuotaSavedData.StructureLocation lastKnown = data.getStructureLocation(structureId);

        // 优先尝试最后已知维度，减少多维度服务器下的重复容器查找。
        ServerLevel preferredLevel = null;
        if (lastKnown != null) {
            for (ServerLevel level : server.getAllLevels()) {
                if (level.dimension().location().equals(lastKnown.dimension())) {
                    preferredLevel = level;
                    Optional<LocatedStructure> located = locateLoadedInLevel(level, structureId, data);
                    if (located.isPresent()) {
                        return located;
                    }
                    break;
                }
            }
        }

        for (ServerLevel level : server.getAllLevels()) {
            if (level == preferredLevel) {
                continue;
            }
            Optional<LocatedStructure> located = locateLoadedInLevel(level, structureId, data);
            if (located.isPresent()) {
                return located;
            }
        }

        if (lastKnown == null) {
            return Optional.empty();
        }
        return Optional.of(new LocatedStructure(
                structureId,
                lastKnown.dimension(),
                BlockPos.containing(lastKnown.x(), lastKnown.y(), lastKnown.z()),
                false));
    }

    private static Optional<LocatedStructure> locateLoadedInLevel(ServerLevel level, UUID structureId,
                                                                  QuotaSavedData data) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return Optional.empty();
        }

        SubLevel subLevel = container.getSubLevel(structureId);
        if (subLevel == null || subLevel.isRemoved()) {
            return Optional.empty();
        }

        var position = subLevel.logicalPose().position();
        data.updateStructureLocation(structureId, level.dimension(),
                position.x(), position.y(), position.z());
        return Optional.of(new LocatedStructure(
                structureId,
                level.dimension().location(),
                BlockPos.containing(position.x(), position.y(), position.z()),
                true));
    }

    public record LocatedStructure(UUID structureId, ResourceLocation dimension,
                                   BlockPos blockPos, boolean loaded) {
    }
}
