package com.finkkk.sable_quota.quota;

import com.finkkk.sable_quota.SableQuota;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.ticket.SubLevelLoadingTicket;
import dev.ryanhcode.sable.api.sublevel.ticket.SubLevelTicketInfo;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.HoldingSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.storage.holding.GlobalSavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SubLevelHoldingChunk;
import dev.ryanhcode.sable.sublevel.storage.holding.SubLevelHoldingChunkMap;
import dev.ryanhcode.sable.sublevel.storage.region.SubLevelRegionFile;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelStorage;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * 通过 Sable 官方生命周期彻底删除已加载或磁盘中休眠的 Sub-Level。
 *
 * <p>查找与删除顺序按开销从低到高依次推进，确保绝大多数情况下无需扫描磁盘区域文件：</p>
 * <ol>
 *     <li>优先按最后已知维度检索内存中已加载的 {@link ServerSubLevel}。</li>
 *     <li>检索内存暂存卸载表（{@link SubLevelHoldingChunkMap#getHoldingSubLevel(UUID)}）。</li>
 *     <li>检索强制加载票据表（{@link SubLevelTicketInfo#getPointer()}）中的 O(1) 磁盘指针。</li>
 *     <li>兜底扫描对应维度 {@code sublevels/*.slvlr} 区域文件定位磁盘指针。</li>
 * </ol>
 */
public final class StructureDeletionService {

    private StructureDeletionService() {
    }

    /**
     * 跨维度定位并彻底删除指定 UUID 的物理结构，同时清理强制加载票据、磁盘数据和配额记录。
     */
    public static DeleteResult delete(MinecraftServer server, UUID structureId) {
        // 清理可能残留的线程上下文，避免后续按需加载目标结构时错误触发新归属登记。
        QuotaCreationContext.end();
        List<ServerLevel> searchOrder = getSearchOrder(server, structureId);

        // 第一阶段：优先在所有维度中查找当前已加载的活跃结构。
        for (ServerLevel level : searchOrder) {
            ServerSubLevelContainer container = getContainer(level);
            if (container == null) {
                continue;
            }

            ServerSubLevel loaded = getLoaded(container, structureId);
            if (loaded != null) {
                return removeLoaded(server, level, container, loaded, true);
            }
        }

        // 第二阶段：在暂存卸载表、强制加载票据索引或磁盘区域文件中查找未加载结构。
        for (ServerLevel level : searchOrder) {
            ServerSubLevelContainer container = getContainer(level);
            if (container == null) {
                continue;
            }

            SubLevelHoldingChunkMap holdingChunkMap = container.getHoldingChunkMap();
            DeleteResult holdingResult = tryDeleteFromHoldingMap(
                    server, level, container, holdingChunkMap, structureId);
            if (holdingResult != null) {
                return holdingResult;
            }

            // Sable 2.0.6 的票据信息保存了最后序列化指针，可 O(1) 定位已卸载的强加载结构。
            SubLevelTicketInfo ticketInfo = container.getAllTickets().get(structureId);
            GlobalSavedSubLevelPointer ticketPointer = ticketInfo == null ? null : ticketInfo.getPointer();
            if (ticketPointer != null) {
                DeleteResult ticketResult = loadAndRemove(
                        server, level, container, holdingChunkMap, ticketPointer, structureId);
                if (ticketResult.status() == DeleteStatus.DELETED) {
                    return ticketResult;
                }
            }

            GlobalSavedSubLevelPointer storedPointer = findStoredPointer(holdingChunkMap.getStorage(), structureId);
            if (storedPointer != null) {
                return loadAndRemove(server, level, container, holdingChunkMap, storedPointer, structureId);
            }
        }

        return new DeleteResult(DeleteStatus.NOT_FOUND, null, false);
    }

    /**
     * 处理位于 {@link SubLevelHoldingChunkMap} 内存暂存区中的刚卸载结构。
     * 若结构尚未分配磁盘指针，先调用 {@code saveAll()} 落盘；若落盘后暂存区块被卸载导致指针不可见，
     * 返回 {@code null} 交由后续磁盘区域扫描兜底。
     */
    private static DeleteResult tryDeleteFromHoldingMap(MinecraftServer server, ServerLevel level,
                                                        ServerSubLevelContainer container,
                                                        SubLevelHoldingChunkMap holdingChunkMap,
                                                        UUID structureId) {
        HoldingSubLevel holding = holdingChunkMap.getHoldingSubLevel(structureId);
        if (holding == null) {
            return null;
        }

        GlobalSavedSubLevelPointer pointer = holding.pointer();
        if (pointer == null) {
            // 新近卸载的结构尚未写入区域文件，仅此时触发一次 saveAll() 以获取有效指针。
            holdingChunkMap.saveAll();
            ServerSubLevel loaded = getLoaded(container, structureId);
            if (loaded != null) {
                return removeLoaded(server, level, container, loaded, false);
            }
            HoldingSubLevel savedHolding = holdingChunkMap.getHoldingSubLevel(structureId);
            pointer = savedHolding == null ? null : savedHolding.pointer();
        }
        return pointer == null
                ? null
                : loadAndRemove(server, level, container, holdingChunkMap, pointer, structureId);
    }

    /** 优先搜索配额数据记录的最后维度，避免常见情况下扫描其他维度的存储文件。 */
    private static List<ServerLevel> getSearchOrder(MinecraftServer server, UUID structureId) {
        List<ServerLevel> levels = new ArrayList<>();
        server.getAllLevels().forEach(levels::add);

        QuotaSavedData.StructureLocation location =
                QuotaSavedData.get(server).getStructureLocation(structureId);
        if (location == null) {
            return levels;
        }
        levels.sort(Comparator.comparingInt(level ->
                level.dimension().location().equals(location.dimension()) ? 0 : 1));
        return levels;
    }

    private static DeleteResult loadAndRemove(MinecraftServer server, ServerLevel level,
                                              ServerSubLevelContainer container,
                                              SubLevelHoldingChunkMap holdingChunkMap,
                                              GlobalSavedSubLevelPointer pointer, UUID structureId) {
        holdingChunkMap.snatchAndLoad(pointer, structureId);
        ServerSubLevel loaded = getLoaded(container, structureId);
        if (loaded == null) {
            SableQuota.LOGGER.error("Failed to load Sable structure {} from {} in dimension {} for deletion",
                    structureId, pointer, level.dimension().location());
            return new DeleteResult(DeleteStatus.LOAD_FAILED, level.dimension().location(), false);
        }
        return removeLoaded(server, level, container, loaded, false);
    }

    private static DeleteResult removeLoaded(MinecraftServer server, ServerLevel level,
                                             ServerSubLevelContainer container, ServerSubLevel structure,
                                             boolean initiallyLoaded) {
        UUID structureId = structure.getUniqueId();
        clearForceLoadTickets(container, structure);
        container.removeSubLevel(structure, SubLevelRemovalReason.REMOVED);

        // Sable 的实体、Plot、Holding Pointer 和区域存储文件均由正常 REMOVED 路径清理。
        container.getHoldingChunkMap().saveAll();
        if (level != server.overworld()) {
            level.getChunkSource().getDataStorage().save();
        }

        // 生命周期观察器通常已清理配额数据；再次调用用于覆盖观察器异常缺失等边界情况。
        QuotaSavedData.get(server).removeStructure(structureId);
        server.overworld().getDataStorage().save();

        SableQuota.LOGGER.info("Deleted Sable structure {} from dimension {} (initially loaded: {})",
                structureId, level.dimension().location(), initiallyLoaded);
        return new DeleteResult(DeleteStatus.DELETED, level.dimension().location(), initiallyLoaded);
    }

    private static void clearForceLoadTickets(ServerSubLevelContainer container, ServerSubLevel structure) {
        SubLevelTicketInfo info = container.getAllTickets().get(structure.getUniqueId());
        if (info == null) {
            return;
        }

        List<SubLevelLoadingTicket<?>> tickets = List.copyOf(info.tickets());
        for (SubLevelLoadingTicket<?> ticket : tickets) {
            removeForceLoadTicket(container, structure, ticket);
        }
    }

    /** Sable 2.0.6 中 {@link SubLevelLoadingTicket} 为 record，使用 {@code type()} 与 {@code key()} 访问字段。 */
    private static <T> void removeForceLoadTicket(ServerSubLevelContainer container, ServerSubLevel structure,
                                                  SubLevelLoadingTicket<T> ticket) {
        container.removeForceLoadTicket(structure, ticket.type(), ticket.key());
    }

    private static GlobalSavedSubLevelPointer findStoredPointer(SubLevelStorage storage, UUID structureId) {
        File[] regionFiles = storage.getFolder().toFile().listFiles(
                (directory, name) -> name.endsWith(SubLevelRegionFile.FILE_EXTENSION));
        if (regionFiles == null) {
            return null;
        }
        Arrays.sort(regionFiles, Comparator.comparing(File::getName));

        for (File regionFile : regionFiles) {
            int[] regionCoordinates = parseRegionCoordinates(regionFile.getName());
            if (regionCoordinates == null) {
                continue;
            }

            for (int localX = 0; localX < SubLevelRegionFile.SIDE_LENGTH; localX++) {
                for (int localZ = 0; localZ < SubLevelRegionFile.SIDE_LENGTH; localZ++) {
                    ChunkPos chunkPos = new ChunkPos(
                            regionCoordinates[0] * SubLevelRegionFile.SIDE_LENGTH + localX,
                            regionCoordinates[1] * SubLevelRegionFile.SIDE_LENGTH + localZ);
                    SubLevelHoldingChunk holdingChunk = storage.attemptLoadHoldingChunk(chunkPos);
                    if (holdingChunk == null) {
                        continue;
                    }

                    for (SavedSubLevelPointer pointer : holdingChunk.getSubLevelPointers()) {
                        SubLevelData data = storage.attemptLoadSubLevel(chunkPos, pointer);
                        if (data != null && structureId.equals(data.uuid())) {
                            return new GlobalSavedSubLevelPointer(
                                    chunkPos, pointer.storageIndex(), pointer.subLevelIndex());
                        }
                    }
                }
            }
        }
        return null;
    }

    private static int[] parseRegionCoordinates(String fileName) {
        String withoutExtension = fileName.substring(
                0, fileName.length() - SubLevelRegionFile.FILE_EXTENSION.length());
        String[] parts = withoutExtension.split("\\.");
        if (parts.length != 3 || !parts[0].equals("r")) {
            return null;
        }

        try {
            return new int[]{Integer.parseInt(parts[1]), Integer.parseInt(parts[2])};
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static ServerSubLevelContainer getContainer(ServerLevel level) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        return container instanceof ServerSubLevelContainer serverContainer ? serverContainer : null;
    }

    private static ServerSubLevel getLoaded(ServerSubLevelContainer container, UUID structureId) {
        SubLevel subLevel = container.getSubLevel(structureId);
        return subLevel instanceof ServerSubLevel serverSubLevel && !serverSubLevel.isRemoved()
                ? serverSubLevel
                : null;
    }

    public enum DeleteStatus {
        DELETED,
        NOT_FOUND,
        LOAD_FAILED
    }

    public record DeleteResult(DeleteStatus status, ResourceLocation dimension, boolean initiallyLoaded) {
    }
}
