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
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 通过 Sable 官方生命周期彻底删除已加载或磁盘中休眠的 Sub-Level（兼容原版 Sable 2.0.6 与 SableBetterTps）。
 *
 * <p>查找与删除顺序严格按开销从低到高推进，并处理了未加载结构删除中的关键边界问题：</p>
 * <ol>
 *     <li>优先按最后已知维度检索内存中已加载的 {@link ServerSubLevel}。</li>
 *     <li>检索内存暂存卸载表（{@link SubLevelHoldingChunkMap#getHoldingSubLevel(UUID)}）。</li>
 *     <li>检索强制加载票据表（{@link SubLevelTicketInfo#getPointer()}）中的 O(1) 磁盘指针。</li>
 *     <li>优先按持久化最后已知坐标定点探测目标区块、3×3 邻域及所属单个区域文件，最后才兜底全目录扫描，
 *         避免大服存档下每次远程删除都同步全盘扫描所有 {@code .slvlr} 文件导致主线程卡顿。</li>
 *     <li>通过 {@code snatchAndLoad} 拉起未加载结构时，若同一依赖链上的伴随结构（如旋转轴承连接的子结构）
 *         被连带唤醒，会在删除目标后、调用 {@code saveAll()} 之前通过 {@code moveToUnloaded} 将非强加载
 *         且地形未加载的伴随结构安全送回休眠态，防止伴随结构滞留在未加载区块中下落或永久占用内存。</li>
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
        QuotaSavedData.StructureLocation lastKnown =
                QuotaSavedData.get(server).getStructureLocation(structureId);
        List<ServerLevel> searchOrder = getSearchOrder(server, lastKnown);

        // 第一阶段：优先在所有维度中查找当前已加载的活跃结构。
        for (ServerLevel level : searchOrder) {
            ServerSubLevelContainer container = getContainer(level);
            if (container == null) {
                continue;
            }

            ServerSubLevel loaded = getLoaded(container, structureId);
            if (loaded != null) {
                return removeLoaded(server, level, container, loaded, true, null, null);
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

            GlobalSavedSubLevelPointer storedPointer =
                    findStoredPointer(holdingChunkMap.getStorage(), structureId, level, lastKnown);
            if (storedPointer != null) {
                return loadAndRemove(server, level, container, holdingChunkMap, storedPointer, structureId);
            }
        }

        return new DeleteResult(DeleteStatus.NOT_FOUND, null, false);
    }

    /**
     * 仅清理配额表中的孤立/坏档记录（不会触碰磁盘文件）；若目标结构当前仍处于已加载状态则拒绝操作，
     * 防止管理员误将活跃物理体脱离配额监管。
     */
    public static UntrackResult untrackOrphan(MinecraftServer server, UUID structureId) {
        for (ServerLevel level : server.getAllLevels()) {
            ServerSubLevelContainer container = getContainer(level);
            if (container != null && getLoaded(container, structureId) != null) {
                return new UntrackResult(UntrackStatus.STILL_LOADED, null, level.dimension().location());
            }
        }
        return untrackQuotaRecord(server, structureId);
    }

    /** 解除结构的配额归属，保留世界中的结构。管理员可显式对已加载目标执行。 */
    public static UntrackResult untrackQuotaRecord(MinecraftServer server, UUID structureId) {
        QuotaSavedData data = QuotaSavedData.get(server);
        UUID ownerId = data.removeStructure(structureId);
        if (ownerId == null) {
            return new UntrackResult(UntrackStatus.NOT_TRACKED, null, null);
        }

        server.overworld().getDataStorage().save();
        SableQuota.LOGGER.info("Untracked Sable structure quota record {} (former owner: {})",
                structureId, ownerId);
        return new UntrackResult(UntrackStatus.UNTRACKED, ownerId, null);
    }

    /**
     * 处理位于 {@link SubLevelHoldingChunkMap} 内存暂存区中的刚卸载结构。
     * 若结构尚未分配磁盘指针，先调用 {@code saveAll()} 落盘；若落盘后暂存区块被卸载导致指针不可见，
     * 返回 {@code null} 交由后续磁盘定位逻辑兜底。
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
                return removeLoaded(server, level, container, loaded, false, null, null);
            }
            HoldingSubLevel savedHolding = holdingChunkMap.getHoldingSubLevel(structureId);
            pointer = savedHolding == null ? null : savedHolding.pointer();
        }
        return pointer == null
                ? null
                : loadAndRemove(server, level, container, holdingChunkMap, pointer, structureId);
    }

    /** 优先搜索配额数据记录的最后维度，避免常见情况下扫描其他维度的存储文件。 */
    private static List<ServerLevel> getSearchOrder(MinecraftServer server,
                                                    QuotaSavedData.StructureLocation lastKnown) {
        List<ServerLevel> levels = new ArrayList<>();
        server.getAllLevels().forEach(levels::add);
        if (lastKnown == null) {
            return levels;
        }
        levels.sort(Comparator.comparingInt(level ->
                level.dimension().location().equals(lastKnown.dimension()) ? 0 : 1));
        return levels;
    }

    private static DeleteResult loadAndRemove(MinecraftServer server, ServerLevel level,
                                              ServerSubLevelContainer container,
                                              SubLevelHoldingChunkMap holdingChunkMap,
                                              GlobalSavedSubLevelPointer pointer, UUID structureId) {
        // 记录拉起前已活跃的结构集合，用于识别本次 snatchAndLoad 连带唤醒的同依赖链伴随结构。
        Set<UUID> preExistingLoaded = snapshotLoadedIds(container);
        holdingChunkMap.snatchAndLoad(pointer, structureId);

        ServerSubLevel loaded = getLoaded(container, structureId);
        if (loaded == null) {
            // 即使目标结构本身因坏档未能加载，也要将连带唤醒的伴随结构安全送回休眠态。
            reUnloadSnatchedCompanions(level, container, holdingChunkMap, preExistingLoaded,
                    structureId, pointer.chunkPos());
            SableQuota.LOGGER.error("Failed to load Sable structure {} from {} in dimension {} for deletion",
                    structureId, pointer, level.dimension().location());
            return new DeleteResult(DeleteStatus.LOAD_FAILED, level.dimension().location(), false);
        }

        return removeLoaded(server, level, container, loaded, false, preExistingLoaded, pointer.chunkPos());
    }

    private static DeleteResult removeLoaded(MinecraftServer server, ServerLevel level,
                                             ServerSubLevelContainer container, ServerSubLevel structure,
                                             boolean initiallyLoaded,
                                             Set<UUID> preExistingLoaded,
                                             ChunkPos fallbackUnloadChunk) {
        UUID structureId = structure.getUniqueId();
        SubLevelHoldingChunkMap holdingChunkMap = container.getHoldingChunkMap();

        clearForceLoadTickets(container, structure);
        container.removeSubLevel(structure, SubLevelRemovalReason.REMOVED);

        // 在 saveAll() 之前先把本次 snatchAndLoad 连带唤醒的其他结构送回未加载态，
        // 避免 saveAll() 对未加载地形区块调用 markKeepLoaded() 导致伴随结构悬空滞留或内存泄漏。
        if (preExistingLoaded != null) {
            reUnloadSnatchedCompanions(level, container, holdingChunkMap, preExistingLoaded,
                    structureId, fallbackUnloadChunk);
        }

        // Sable（及 SableBetterTps）的实体、Plot、Holding Pointer 和区域存储扇区均由官方路径原子清理。
        holdingChunkMap.saveAll();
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

    /**
     * 将因 {@code snatchAndLoad} 依赖链机制连带加载进内存的伴随结构安全送回未加载休眠状态。
     * 若伴随结构本身拥有强制加载票据，或其所在原版地形区块当前正在活跃 Tick，则保持其加载状态不干扰。
     */
    private static void reUnloadSnatchedCompanions(ServerLevel level,
                                                    ServerSubLevelContainer container,
                                                    SubLevelHoldingChunkMap holdingChunkMap,
                                                    Set<UUID> preExistingLoaded,
                                                    UUID targetStructureId,
                                                    ChunkPos fallbackChunk) {
        Set<UUID> forceLoadedIds = new HashSet<>();
        for (ServerSubLevel forceLoaded : container.collectForceLoadedSubLevels()) {
            forceLoadedIds.add(forceLoaded.getUniqueId());
        }

        int returnedCount = 0;
        for (ServerSubLevel candidate : List.copyOf(container.getAllSubLevels())) {
            UUID candidateId = candidate.getUniqueId();
            if (candidate.isRemoved()
                    || candidateId.equals(targetStructureId)
                    || preExistingLoaded.contains(candidateId)
                    || forceLoadedIds.contains(candidateId)) {
                continue;
            }

            ChunkPos targetChunk = resolveSafeHoldingChunkPos(candidate, fallbackChunk);
            if (targetChunk == null || level.shouldTickBlocksAt(targetChunk.toLong())) {
                continue;
            }

            holdingChunkMap.moveToUnloaded(candidate, targetChunk);
            returnedCount++;
        }

        if (returnedCount > 0) {
            SableQuota.LOGGER.debug(
                    "Returned {} dependency-linked companion structure(s) to unloaded holding state after deleting {}",
                    returnedCount, targetStructureId);
        }
    }

    private static ChunkPos resolveSafeHoldingChunkPos(ServerSubLevel subLevel, ChunkPos fallbackChunk) {
        var position = subLevel.logicalPose().position();
        if (Double.isFinite(position.x()) && Double.isFinite(position.y()) && Double.isFinite(position.z())) {
            return new ChunkPos(BlockPos.containing(position.x(), position.y(), position.z()));
        }
        return fallbackChunk;
    }

    private static Set<UUID> snapshotLoadedIds(ServerSubLevelContainer container) {
        List<ServerSubLevel> current = container.getAllSubLevels();
        Set<UUID> ids = new HashSet<>(Math.max(16, current.size() * 2));
        for (ServerSubLevel subLevel : current) {
            if (!subLevel.isRemoved()) {
                ids.add(subLevel.getUniqueId());
            }
        }
        return ids;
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

    /**
     * 分层定位磁盘中的结构指针：
     * 1. 若有同维度的最后已知坐标，优先 O(1) 探测该区块 → 3×3 邻域 → 所属单个区域文件（绝大多数情况直接命中）。
     * 2. 仅当结构漂移出原区域文件或缺少坐标时，才兜底扫描其余 {@code .slvlr} 文件。
     */
    private static GlobalSavedSubLevelPointer findStoredPointer(SubLevelStorage storage,
                                                                UUID structureId,
                                                                ServerLevel level,
                                                                QuotaSavedData.StructureLocation lastKnown) {
        File folder = storage.getFolder().toFile();
        if (!folder.isDirectory()) {
            return null;
        }

        LongOpenHashSet probedChunks = new LongOpenHashSet();
        String preferredRegionName = null;

        if (lastKnown != null && level.dimension().location().equals(lastKnown.dimension())) {
            ChunkPos center = new ChunkPos(BlockPos.containing(lastKnown.x(), lastKnown.y(), lastKnown.z()));
            int regionX = center.getRegionX();
            int regionZ = center.getRegionZ();
            preferredRegionName = "r." + regionX + "." + regionZ + SubLevelRegionFile.FILE_EXTENSION;

            // 先检查对应区域文件是否存在，避免向 SubLevelStorage 请求不存在的区域触发多余空文件初始化。
            if (new File(folder, preferredRegionName).isFile()) {
                GlobalSavedSubLevelPointer exactHit = probeChunk(storage, center, structureId, probedChunks);
                if (exactHit != null) {
                    return exactHit;
                }
            }

            // 探测 3×3 邻域（处理结构卸载前轻微滑入相邻区块的常见情况）。
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) {
                        continue;
                    }
                    ChunkPos neighbor = new ChunkPos(center.x + dx, center.z + dz);
                    String neighborRegion = "r." + neighbor.getRegionX() + "." + neighbor.getRegionZ()
                            + SubLevelRegionFile.FILE_EXTENSION;
                    if (!new File(folder, neighborRegion).isFile()) {
                        continue;
                    }
                    GlobalSavedSubLevelPointer hit = probeChunk(storage, neighbor, structureId, probedChunks);
                    if (hit != null) {
                        return hit;
                    }
                }
            }

            // 优先扫完最后已知坐标所在的单个区域文件，再决定是否扫其他区域。
            if (new File(folder, preferredRegionName).isFile()) {
                GlobalSavedSubLevelPointer regionHit =
                        scanRegion(storage, regionX, regionZ, structureId, probedChunks);
                if (regionHit != null) {
                    return regionHit;
                }
            }
        }

        File[] regionFiles = folder.listFiles(
                (directory, name) -> name.endsWith(SubLevelRegionFile.FILE_EXTENSION));
        if (regionFiles == null) {
            return null;
        }
        Arrays.sort(regionFiles, Comparator.comparing(File::getName));

        for (File regionFile : regionFiles) {
            if (regionFile.getName().equals(preferredRegionName)) {
                continue;
            }
            int[] regionCoordinates = parseRegionCoordinates(regionFile.getName());
            if (regionCoordinates == null) {
                continue;
            }
            GlobalSavedSubLevelPointer hit = scanRegion(
                    storage, regionCoordinates[0], regionCoordinates[1], structureId, probedChunks);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    private static GlobalSavedSubLevelPointer scanRegion(SubLevelStorage storage,
                                                         int regionX, int regionZ,
                                                         UUID structureId,
                                                         LongOpenHashSet probedChunks) {
        int baseChunkX = regionX * SubLevelRegionFile.SIDE_LENGTH;
        int baseChunkZ = regionZ * SubLevelRegionFile.SIDE_LENGTH;
        for (int localX = 0; localX < SubLevelRegionFile.SIDE_LENGTH; localX++) {
            for (int localZ = 0; localZ < SubLevelRegionFile.SIDE_LENGTH; localZ++) {
                ChunkPos chunkPos = new ChunkPos(baseChunkX + localX, baseChunkZ + localZ);
                GlobalSavedSubLevelPointer hit = probeChunk(storage, chunkPos, structureId, probedChunks);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    private static GlobalSavedSubLevelPointer probeChunk(SubLevelStorage storage,
                                                         ChunkPos chunkPos,
                                                         UUID structureId,
                                                         LongOpenHashSet probedChunks) {
        if (!probedChunks.add(chunkPos.toLong())) {
            return null;
        }
        SubLevelHoldingChunk holdingChunk = storage.attemptLoadHoldingChunk(chunkPos);
        if (holdingChunk == null) {
            return null;
        }

        for (SavedSubLevelPointer pointer : holdingChunk.getSubLevelPointers()) {
            SubLevelData data = storage.attemptLoadSubLevel(chunkPos, pointer);
            if (data != null && structureId.equals(data.uuid())) {
                return new GlobalSavedSubLevelPointer(
                        chunkPos, pointer.storageIndex(), pointer.subLevelIndex());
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

    public enum UntrackStatus {
        UNTRACKED,
        NOT_TRACKED,
        STILL_LOADED
    }

    public record UntrackResult(UntrackStatus status, UUID formerOwnerId, ResourceLocation loadedDimension) {
    }
}
