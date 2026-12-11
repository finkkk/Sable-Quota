package com.finkkk.sable_quota.blacklist;

import com.finkkk.sable_quota.QuotaConfig;
import com.finkkk.sable_quota.SableQuota;
import com.finkkk.sable_quota.compat.UnboundCompat;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 全局防物理化方块黑名单统一内存判定器。
 *
 * <p>合并两个配置数据源：</p>
 * <ul>
 *     <li>统一数据包方块标签 {@code #sable_quota:physics_forbidden}</li>
 *     <li>服务端 TOML 配置 {@code physicsBlacklist.physicsForbiddenBlocks}（支持具体方块 ID 与 {@code #标签}）</li>
 * </ul>
 *
 * <p>运行时使用 {@code volatile} 不可变快照，保证 {@link #isForbidden(BlockState)} 无锁、零对象分配、$O(1)$ 热路径判定。</p>
 */
public final class PhysicsBlacklist {

    /** 统一防物理化主方块标签，同时被 4 个外部生态原生标签桥接引用。 */
    public static final TagKey<Block> PHYSICS_FORBIDDEN_TAG = TagKey.create(
            Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath(SableQuota.MODID, "physics_forbidden"));

    /** 兜底搬运过滤提示冷却（40 Tick = 2 秒），防止大结构组装时刷屏。 */
    private static final long FILTER_NOTIFY_COOLDOWN_TICKS = 40L;
    private static final double NEARBY_PLAYER_NOTIFY_RADIUS_SQ = 32.0 * 32.0;

    private static volatile Snapshot activeSnapshot = Snapshot.EMPTY;
    private static final Map<UUID, Long> LAST_FILTER_NOTIFY_TICK = new HashMap<>();

    private PhysicsBlacklist() {
    }

    /** 使用当前配置列表重新编译不可变黑名单快照。 */
    public static void rebuildFromConfig() {
        rebuildFromConfig(QuotaConfig.physicsForbiddenBlocks());
    }

    /**
     * 将 TOML 原始字符串条目解析为不可变 {@link Snapshot} 并原子发布。
     * 不存在的第三方模组方块 ID 会静默跳过，仅记录 DEBUG 日志。
     */
    public static void rebuildFromConfig(List<String> rawEntries) {
        Set<Block> unboundCompatBlocks = UnboundCompat.resolveAutoForbiddenBlocks();
        if ((rawEntries == null || rawEntries.isEmpty()) && unboundCompatBlocks.isEmpty()) {
            activeSnapshot = Snapshot.EMPTY;
            return;
        }

        Set<Block> blocks = new HashSet<>();
        Set<TagKey<Block>> tags = new LinkedHashSet<>();

        if (rawEntries != null) {
            for (String raw : rawEntries) {
                if (raw == null) {
                    continue;
                }
                String trimmed = raw.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }

                if (trimmed.startsWith("#")) {
                    ResourceLocation tagId = ResourceLocation.tryParse(trimmed.substring(1).trim());
                    if (tagId == null) {
                        SableQuota.LOGGER.debug("Ignoring invalid physics blacklist tag entry: {}", trimmed);
                        continue;
                    }
                    tags.add(TagKey.create(Registries.BLOCK, tagId));
                } else {
                    ResourceLocation blockId = ResourceLocation.tryParse(trimmed);
                    if (blockId == null) {
                        SableQuota.LOGGER.debug("Ignoring invalid physics blacklist block entry: {}", trimmed);
                        continue;
                    }
                    Optional<Block> block = BuiltInRegistries.BLOCK.getOptional(blockId);
                    if (block.isPresent()) {
                        blocks.add(block.orElseThrow());
                    } else {
                        SableQuota.LOGGER.debug("Ignoring unregistered physics blacklist block ID: {}", blockId);
                    }
                }
            }
        }

        activeSnapshot = new Snapshot(Set.copyOf(blocks), List.copyOf(tags), unboundCompatBlocks);
    }

    /**
     * $O(1)$ 热路径判定：判断指定方块状态是否禁止物理化或在 Sub-Level 中放置/交互。
     */
    public static boolean isForbidden(BlockState state) {
        if (!QuotaConfig.enablePhysicsBlockBlacklist() || state == null || state.isAir()) {
            return false;
        }
        if (state.is(PHYSICS_FORBIDDEN_TAG)) {
            return true;
        }
        Snapshot snapshot = activeSnapshot;
        if (!snapshot.unboundCompatBlocks().isEmpty()
                && snapshot.unboundCompatBlocks().contains(state.getBlock())) {
            return true;
        }
        if (!snapshot.extraBlocks().isEmpty() && snapshot.extraBlocks().contains(state.getBlock())) {
            return true;
        }
        List<TagKey<Block>> extraTags = snapshot.extraTags();
        for (int index = 0, size = extraTags.size(); index < size; index++) {
            if (state.is(extraTags.get(index))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 规范化管理员输入的黑名单条目（{@code namespace:path} 或 {@code #namespace:path}）。
     *
     * @return 规范化后的条目字符串；格式非法时返回 {@code null}。
     */
    public static String normalizeEntry(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.startsWith("#")) {
            ResourceLocation tagId = ResourceLocation.tryParse(trimmed.substring(1).trim());
            return tagId == null ? null : "#" + tagId;
        }
        ResourceLocation blockId = ResourceLocation.tryParse(trimmed);
        return blockId == null ? null : blockId.toString();
    }

    /** 统计主数据包标签 {@code #sable_quota:physics_forbidden} 当前解析到的已注册方块数量。 */
    public static int countPrimaryTagBlocks() {
        return BuiltInRegistries.BLOCK.getTag(PHYSICS_FORBIDDEN_TAG)
                .map(tag -> tag.size())
                .orElse(0);
    }

    /** 返回当前由 Unbound 可选联动自动加入黑名单的方块数量（未安装或关闭联动时为 0）。 */
    public static int countUnboundAutoBlocks() {
        return activeSnapshot.unboundCompatBlocks().size();
    }

    /**
     * 排查指定方块当前的黑名单命中情况与全部匹配来源，供 {@code /sablequota blacklist check} 使用。
     */
    public static InspectionResult inspect(BlockState state) {
        if (state == null || state.isAir()) {
            return new InspectionResult(false, List.of());
        }
        List<String> sources = new ArrayList<>();
        if (state.is(PHYSICS_FORBIDDEN_TAG)) {
            sources.add("#" + PHYSICS_FORBIDDEN_TAG.location());
        }
        Snapshot snapshot = activeSnapshot;
        if (snapshot.unboundCompatBlocks().contains(state.getBlock())) {
            sources.add("compat:unbound");
        }
        if (snapshot.extraBlocks().contains(state.getBlock())) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            sources.add("config:" + id);
        }
        for (TagKey<Block> tag : snapshot.extraTags()) {
            if (state.is(tag)) {
                sources.add("config:#" + tag.location());
            }
        }
        return new InspectionResult(!sources.isEmpty(), List.copyOf(sources));
    }

    /**
     * 当底层 {@code moveBlocks} 兜底过滤掉了黑名单方块时，向发起玩家（或附近玩家）发送带防刷屏冷却的提示。
     */
    public static void notifyAssemblyFiltered(
            ServerLevel level,
            BlockPos samplePos,
            BlockState sampleState,
            int skippedCount) {
        if (level == null || sampleState == null || skippedCount <= 0) {
            return;
        }

        ServerPlayer recipient = null;
        UUID activeOwner = QuotaCreationContext.peekCurrentOwner();
        if (activeOwner != null) {
            recipient = level.getServer().getPlayerList().getPlayer(activeOwner);
        }
        if (recipient == null && samplePos != null) {
            double bestDistSq = NEARBY_PLAYER_NOTIFY_RADIUS_SQ;
            for (ServerPlayer candidate : level.players()) {
                double distSq = candidate.distanceToSqr(
                        samplePos.getX() + 0.5, samplePos.getY() + 0.5, samplePos.getZ() + 0.5);
                if (distSq <= bestDistSq) {
                    bestDistSq = distSq;
                    recipient = candidate;
                }
            }
        }

        if (recipient == null) {
            SableQuota.LOGGER.debug("Filtered {} blacklisted block(s) during Sable assembly (sample: {})",
                    skippedCount, BuiltInRegistries.BLOCK.getKey(sampleState.getBlock()));
            return;
        }

        long now = level.getGameTime();
        Long lastTick = LAST_FILTER_NOTIFY_TICK.get(recipient.getUUID());
        if (lastTick != null && now >= lastTick && now - lastTick < FILTER_NOTIFY_COOLDOWN_TICKS) {
            return;
        }
        LAST_FILTER_NOTIFY_TICK.put(recipient.getUUID(), now);

        recipient.displayClientMessage(
                Component.translatable(
                        "message.sable_quota.blacklist_assembly_filtered",
                        sampleState.getBlock().getName(),
                        skippedCount)
                        .withStyle(ChatFormatting.RED),
                true);
    }

    /** 清理服务端停止后的提示冷却记录。 */
    public static void clearRuntimeCaches() {
        LAST_FILTER_NOTIFY_TICK.clear();
    }

    /** 列出主标签中已注册的方块名称快照（供排查或测试使用）。 */
    public static List<ResourceLocation> listPrimaryTagBlockIds() {
        return BuiltInRegistries.BLOCK.getTag(PHYSICS_FORBIDDEN_TAG)
                .map(tag -> {
                    List<ResourceLocation> ids = new ArrayList<>(tag.size());
                    for (Holder<Block> holder : tag) {
                        holder.unwrapKey().ifPresent(key -> ids.add(key.location()));
                    }
                    return List.copyOf(ids);
                })
                .orElse(List.of());
    }

    public record InspectionResult(boolean matched, List<String> sources) {
    }

    private record Snapshot(
            Set<Block> extraBlocks,
            List<TagKey<Block>> extraTags,
            Set<Block> unboundCompatBlocks) {
        private static final Snapshot EMPTY = new Snapshot(Set.of(), List.of(), Set.of());
    }
}
