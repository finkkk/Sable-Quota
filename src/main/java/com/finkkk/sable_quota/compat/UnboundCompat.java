package com.finkkk.sable_quota.compat;

import com.finkkk.sable_quota.QuotaConfig;
import com.finkkk.sable_quota.SableQuota;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.ModList;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 可选模组联动（Unbound）：仅在运行时检测到已安装 {@code unbound} 且配置开关
 * {@code physicsBlacklist.enableUnboundAutoBlacklist} 启用时，自动将 Unbound 中强绑定世界坐标、
 * 跨维度传送或含多方块虚拟占位部件的高危方块注册到全局防物理化黑名单中。
 *
 * <p>本类不直接引用任何 {@code me.moltea.unbound.*} 类，未安装 Unbound 时完全零开销跳过。</p>
 */
public final class UnboundCompat {

    public static final String MOD_ID = "unbound";

    /**
     * 基于 Unbound 实装包核验的高危方块 ID 列表（不含普通地形与纯装饰方块）：
     * <ul>
     *     <li>轨道/空间站发射与核心系统（强绑定 GlobalPos / 空间站结构存档）</li>
     *     <li>星门 / 折跃阈值（绑定全局传送门坐标网络）</li>
     *     <li>造船厂 / 探测车船坞 / 潜艇船坞（含多方块部件与虚拟占位）</li>
     *     <li>火箭 / 发射台 / 发射龙门 / 着陆信标（多方块火箭实体化与着陆点锚定）</li>
     *     <li>星际货船终端 / 甲板舰桥（绑定货船系统）</li>
     *     <li>光桥锚点 / 缆车站 / 拴系锚 / 电梯 / 纠缠谐振器（强绑定世界点对点连线）</li>
     *     <li>多方块设备（气闸、无线电、望远镜、地形改造器及其 Part 占位块）</li>
     *     <li>Boss 祭坛与副本竞技场核心</li>
     * </ul>
     */
    public static final List<String> AUTO_FORBIDDEN_BLOCK_IDS = List.of(
            // 轨道核心与空间站关键功能结构
            "unbound:orbital_heart",
            "unbound:orbital_plate",
            "unbound:orbital_pylon",
            "unbound:station_core",
            "unbound:station_socket",
            "unbound:station_lift",
            "unbound:station_hangar",
            "unbound:station_dock",
            "unbound:station_hold",
            "unbound:station_bunk",
            "unbound:station_solar",
            "unbound:station_ladder",
            "unbound:station_desk",
            "unbound:station_vault",
            "unbound:station_board",
            "unbound:station_field",
            // 星门与跨维传送门
            "unbound:gate_core",
            "unbound:gate_frame",
            "unbound:ring_gate",
            "unbound:prism_threshold",
            // 造船厂、探测车与潜艇船坞
            "unbound:shipyard_console",
            "unbound:shipyard_crane",
            "unbound:shipyard_slip",
            "unbound:shipyard_part",
            "unbound:rover_bay",
            "unbound:sub_dock_mk1",
            "unbound:sub_dock_mk2",
            "unbound:sub_dock_mk3",
            "unbound:sub_dock_mk4",
            // 火箭、发射台、发射龙门与着陆信标
            "unbound:landing_beacon",
            "unbound:launch_pad",
            "unbound:launch_gantry_mk1",
            "unbound:launch_gantry_mk2",
            "unbound:launch_gantry_mk3",
            "unbound:launch_gantry_mk4",
            "unbound:lunar_rocket",
            "unbound:interplanetary_rocket",
            "unbound:heavy_rocket",
            "unbound:deep_space_rocket",
            "unbound:rocket_part",
            // 星际货船与甲板舰桥
            "unbound:freighter_bridge",
            "unbound:freighter_dock",
            "unbound:freighter_lift",
            "unbound:freighter_lock",
            "unbound:freighter_pad",
            "unbound:freighter_terminal_mk1",
            "unbound:freighter_terminal_mk2",
            "unbound:freighter_terminal_mk3",
            "unbound:freighter_terminal_mk4",
            "unbound:deck_helm",
            "unbound:dread_helm",
            // 固定世界坐标锚点、光桥、电梯、缆车、拴系与纠缠谐振器
            "unbound:bridge_anchor_mk1",
            "unbound:bridge_anchor_mk2",
            "unbound:bridge_anchor_mk3",
            "unbound:bridge_anchor_mk4",
            "unbound:cable_station",
            "unbound:tether_mk1",
            "unbound:tether_mk2",
            "unbound:tether_mk3",
            "unbound:tether_mk4",
            "unbound:lift_mk1",
            "unbound:lift_mk2",
            "unbound:lift_mk3",
            "unbound:lift_mk4",
            "unbound:lift_call",
            "unbound:lift_floor",
            "unbound:lift_rail",
            "unbound:entangled_resonator",
            // 多方块设施及其占位子部件
            "unbound:airlock_door",
            "unbound:airlock_part",
            "unbound:radio_receiver",
            "unbound:radio_dish",
            "unbound:radio_mast",
            "unbound:radio_part",
            "unbound:reflector_telescope",
            "unbound:refractor_telescope",
            "unbound:telescope_pier",
            "unbound:telescope_tube",
            "unbound:telescope_part",
            "unbound:terraformer_mk1",
            "unbound:terraformer_mk2",
            "unbound:terraformer_mk3",
            "unbound:terraformer_mk4",
            "unbound:terraformer_part",
            // Boss 祭坛与副本竞技场核心
            "unbound:boss_altar",
            "unbound:arena_stage"
    );

    private static volatile boolean loggedActivation;

    private UnboundCompat() {
    }

    /** 检测当前运行环境是否安装了 Unbound 模组。 */
    public static boolean isModLoaded() {
        ModList modList = ModList.get();
        return modList != null && modList.isLoaded(MOD_ID);
    }

    /**
     * 解析当前环境中生效的 Unbound 自动黑名单方块集合；
     * 若未安装 Unbound 或配置关闭了自动联动，则直接返回空集合。
     */
    public static Set<Block> resolveAutoForbiddenBlocks() {
        if (!QuotaConfig.enableUnboundAutoBlacklist() || !isModLoaded()) {
            return Set.of();
        }

        Set<Block> resolved = new HashSet<>(AUTO_FORBIDDEN_BLOCK_IDS.size());
        for (String idString : AUTO_FORBIDDEN_BLOCK_IDS) {
            ResourceLocation id = ResourceLocation.tryParse(idString);
            if (id == null) {
                continue;
            }
            Optional<Block> block = BuiltInRegistries.BLOCK.getOptional(id);
            if (block.isPresent()) {
                resolved.add(block.orElseThrow());
            } else {
                SableQuota.LOGGER.debug("Unbound compat block ID not present in this Unbound version: {}", id);
            }
        }

        if (!resolved.isEmpty() && !loggedActivation) {
            loggedActivation = true;
            SableQuota.LOGGER.info("Detected optional mod 'unbound': auto-registered {} high-risk blocks into physics blacklist.",
                    resolved.size());
        }
        return Set.copyOf(resolved);
    }
}
