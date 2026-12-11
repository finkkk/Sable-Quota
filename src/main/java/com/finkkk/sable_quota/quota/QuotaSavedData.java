package com.finkkk.sable_quota.quota;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 全服唯一的配额持久化数据源（存储于主世界 {@code data/sable_quota_structures.dat}）。
 *
 * <p>内部维护四张数据结构，其中正向表与反向索引始终保持严格一致：</p>
 * <ul>
 *     <li>{@code structureOwners}：结构 UUID → 所有者玩家 UUID（持久化主表）。</li>
 *     <li>{@code ownerStructures}：玩家 UUID → 拥有结构集合（仅运行时反向索引，支持 O(1) 计数与按玩家局部拷贝）。</li>
 *     <li>{@code playerLimitOverrides}：玩家 UUID → 个人上限覆盖值（{@code -1} 为无限）。</li>
 *     <li>{@code structureLocations}：结构 UUID → 最后已知维度与坐标（仅用于未加载时的查询与快速定位）。</li>
 * </ul>
 */
public final class QuotaSavedData extends SavedData {

    private static final String FILE_ID = "sable_quota_structures";
    private static final String STRUCTURE_OWNERS_TAG = "StructureOwners";
    private static final String PLAYER_LIMIT_OVERRIDES_TAG = "PlayerLimitOverrides";
    private static final String STRUCTURE_LOCATIONS_TAG = "StructureLocations";
    /**
     * 使用 NeoForge 无 DataFixTypes 工厂，避免原版升级迁移器误干预本模组自定义 NBT 结构。
     */
    private static final Factory<QuotaSavedData> FACTORY =
            new Factory<>(QuotaSavedData::new, QuotaSavedData::load);

    private final Map<UUID, UUID> structureOwners = new HashMap<>();
    private final Map<UUID, Set<UUID>> ownerStructures = new HashMap<>();
    private final Map<UUID, Integer> playerLimitOverrides = new HashMap<>();
    private final Map<UUID, StructureLocation> structureLocations = new HashMap<>();

    /** 获取当前服务器的全局配额数据实例（不存在时自动创建）。 */
    public static QuotaSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, FILE_ID);
    }

    private static QuotaSavedData load(CompoundTag root, HolderLookup.Provider registries) {
        QuotaSavedData data = new QuotaSavedData();
        loadStructureOwners(root, data);
        loadPlayerLimitOverrides(root, data);
        loadStructureLocations(root, data);
        return data;
    }

    private static void loadStructureOwners(CompoundTag root, QuotaSavedData data) {
        if (!root.contains(STRUCTURE_OWNERS_TAG, Tag.TAG_COMPOUND)) {
            return;
        }
        CompoundTag owners = root.getCompound(STRUCTURE_OWNERS_TAG);
        for (String structureId : owners.getAllKeys()) {
            // 先校验 UUID 标签格式，避免损坏的 NBT 条目触发 NPE 导致整个世界无法加载。
            if (!owners.hasUUID(structureId)) {
                continue;
            }
            try {
                UUID parsedStructureId = UUID.fromString(structureId);
                UUID ownerId = owners.getUUID(structureId);
                data.indexOwnership(parsedStructureId, ownerId);
            } catch (IllegalArgumentException ignored) {
                // 手改或旧版产生的坏条目不应阻止世界加载。
            }
        }
    }

    private static void loadPlayerLimitOverrides(CompoundTag root, QuotaSavedData data) {
        if (!root.contains(PLAYER_LIMIT_OVERRIDES_TAG, Tag.TAG_COMPOUND)) {
            return;
        }
        CompoundTag overrides = root.getCompound(PLAYER_LIMIT_OVERRIDES_TAG);
        for (String playerId : overrides.getAllKeys()) {
            if (!overrides.contains(playerId, Tag.TAG_INT)) {
                continue;
            }
            try {
                int limit = overrides.getInt(playerId);
                if (limit >= -1) {
                    data.playerLimitOverrides.put(UUID.fromString(playerId), limit);
                }
            } catch (IllegalArgumentException ignored) {
                // 忽略损坏的个人配置，回退到身份默认额度。
            }
        }
    }

    private static void loadStructureLocations(CompoundTag root, QuotaSavedData data) {
        if (!root.contains(STRUCTURE_LOCATIONS_TAG, Tag.TAG_COMPOUND)) {
            return;
        }
        CompoundTag locations = root.getCompound(STRUCTURE_LOCATIONS_TAG);
        for (String structureId : locations.getAllKeys()) {
            if (!locations.contains(structureId, Tag.TAG_COMPOUND)) {
                continue;
            }
            try {
                UUID parsedStructureId = UUID.fromString(structureId);
                if (!data.structureOwners.containsKey(parsedStructureId)) {
                    continue;
                }
                CompoundTag location = locations.getCompound(structureId);
                ResourceLocation dimension = ResourceLocation.tryParse(location.getString("Dimension"));
                double x = location.getDouble("X");
                double y = location.getDouble("Y");
                double z = location.getDouble("Z");
                if (dimension != null && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)) {
                    data.structureLocations.put(parsedStructureId, new StructureLocation(dimension, x, y, z));
                }
            } catch (IllegalArgumentException ignored) {
                // 坐标只用于辅助查找，损坏时直接等待结构下次加载后重建。
            }
        }
    }

    @Override
    public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        CompoundTag owners = new CompoundTag();
        structureOwners.forEach((structureId, ownerId) -> owners.putUUID(structureId.toString(), ownerId));
        root.put(STRUCTURE_OWNERS_TAG, owners);

        CompoundTag overrides = new CompoundTag();
        playerLimitOverrides.forEach((playerId, limit) -> overrides.putInt(playerId.toString(), limit));
        root.put(PLAYER_LIMIT_OVERRIDES_TAG, overrides);

        CompoundTag locations = new CompoundTag();
        structureLocations.forEach((structureId, location) -> {
            CompoundTag locationTag = new CompoundTag();
            locationTag.putString("Dimension", location.dimension().toString());
            locationTag.putDouble("X", location.x());
            locationTag.putDouble("Y", location.y());
            locationTag.putDouble("Z", location.z());
            locations.put(structureId.toString(), locationTag);
        });
        root.put(STRUCTURE_LOCATIONS_TAG, locations);
        return root;
    }

    /** O(1) 返回指定玩家当前拥有的物理结构数量。 */
    public int countOwnedBy(UUID playerId) {
        Set<UUID> structures = ownerStructures.get(playerId);
        return structures == null ? 0 : structures.size();
    }

    public UUID getStructureOwner(UUID structureId) {
        return structureOwners.get(structureId);
    }

    /** 返回指定玩家拥有的结构 UUID 快照，按登记顺序排列。 */
    public List<UUID> getStructuresOwnedBy(UUID playerId) {
        Set<UUID> structures = ownerStructures.get(playerId);
        return structures == null ? List.of() : List.copyOf(structures);
    }

    /** 返回全服所有已追踪结构的 UUID 集合快照，供管理员命令补全使用。 */
    public List<UUID> getAllTrackedStructureIds() {
        return structureOwners.isEmpty() ? List.of() : List.copyOf(structureOwners.keySet());
    }

    /** 返回全服所有“结构 UUID → 所有者 UUID”映射的只读快照，供管理员终端界面展示使用。 */
    public Map<UUID, UUID> getAllStructureOwners() {
        return structureOwners.isEmpty() ? Map.of() : Map.copyOf(structureOwners);
    }

    public StructureLocation getStructureLocation(UUID structureId) {
        return structureLocations.get(structureId);
    }

    /** 仅对已归属结构更新最后已知坐标；坐标无变化时不标记脏，避免无效落盘。 */
    public void updateStructureLocation(UUID structureId, ResourceKey<Level> dimension,
                                        double x, double y, double z) {
        if (!structureOwners.containsKey(structureId)
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return;
        }
        StructureLocation location = new StructureLocation(dimension.location(), x, y, z);
        if (!location.equals(structureLocations.get(structureId))) {
            structureLocations.put(structureId, location);
            setDirty();
        }
    }

    public Integer getPlayerLimitOverride(UUID playerId) {
        return playerLimitOverrides.get(playerId);
    }

    public void setPlayerLimitOverride(UUID playerId, int limit) {
        if (limit < -1) {
            throw new IllegalArgumentException("Player structure limit must be -1 or greater");
        }
        if (!Integer.valueOf(limit).equals(playerLimitOverrides.put(playerId, limit))) {
            setDirty();
        }
    }

    public boolean clearPlayerLimitOverride(UUID playerId) {
        if (playerLimitOverrides.remove(playerId) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    /**
     * 登记结构归属；若该结构已归属任意玩家则保持原归属不变并返回 {@code false}。
     */
    public boolean addStructure(UUID structureId, UUID ownerId) {
        UUID previousOwner = structureOwners.putIfAbsent(structureId, ownerId);
        if (previousOwner == null) {
            ownerStructures.computeIfAbsent(ownerId, ignored -> new LinkedHashSet<>()).add(structureId);
            setDirty();
            return true;
        }
        return false;
    }

    /**
     * 复制来源结构的所有权给新拆分出的结构。
     *
     * @return 登记成功时返回所有者 UUID；来源无归属或目标已登记时返回 {@code null}
     */
    public UUID inheritStructure(UUID structureId, UUID sourceStructureId) {
        UUID sourceOwner = structureOwners.get(sourceStructureId);
        return sourceOwner != null && addStructure(structureId, sourceOwner) ? sourceOwner : null;
    }

    /** 转移已追踪结构的归属，保留最后已知坐标。由调用方先校验接收者额度。 */
    public void transferStructure(UUID structureId, UUID newOwnerId) {
        UUID oldOwnerId = structureOwners.get(structureId);
        if (oldOwnerId == null || oldOwnerId.equals(newOwnerId)) {
            return;
        }
        unindexOwnership(structureId, oldOwnerId);
        indexOwnership(structureId, newOwnerId);
        setDirty();
    }

    /** 移除结构的所有权、反向索引与最后已知坐标，返回原所有者 UUID（无记录时返回 {@code null}）。 */
    public UUID removeStructure(UUID structureId) {
        UUID ownerId = structureOwners.remove(structureId);
        if (ownerId != null) {
            unindexOwnership(structureId, ownerId);
            structureLocations.remove(structureId);
            setDirty();
        }
        return ownerId;
    }

    private void indexOwnership(UUID structureId, UUID ownerId) {
        structureOwners.put(structureId, ownerId);
        ownerStructures.computeIfAbsent(ownerId, ignored -> new LinkedHashSet<>()).add(structureId);
    }

    private void unindexOwnership(UUID structureId, UUID ownerId) {
        Set<UUID> structures = ownerStructures.get(ownerId);
        if (structures != null) {
            structures.remove(structureId);
            if (structures.isEmpty()) {
                ownerStructures.remove(ownerId);
            }
        }
    }

    public record StructureLocation(ResourceLocation dimension, double x, double y, double z) {
    }
}
