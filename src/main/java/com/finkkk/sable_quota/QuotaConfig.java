package com.finkkk.sable_quota;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.io.ParsingMode;
import com.electronwill.nightconfig.toml.TomlParser;
import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.blacklist.PhysicsBlacklist;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * 定义 NeoForge 通用配置，并维护可原子替换的运行时配置快照。
 *
 * <p>运行时读取统一走 {@code volatile} 不可变快照 {@link RuntimeSettings}，避免高频配额校验与黑名单判定时加锁；
 * 热重载时先完整解析并校验所有字段，只有全部合法后才一次性切换快照，确保失败时不会留下半更新状态。</p>
 */
public final class QuotaConfig {

    private static final int DEFAULT_PLAYER_LIMIT_VALUE = 2;
    private static final int DEFAULT_MAX_EXPANDABLE_LIMIT_VALUE = 5;
    private static final int DEFAULT_OPERATOR_LIMIT_VALUE = -1;

    private static final boolean DEFAULT_ENABLE_PHYSICS_BLACKLIST = true;
    private static final boolean DEFAULT_ENABLE_UNBOUND_AUTO_BLACKLIST = true;
    private static final boolean DEFAULT_BLOCK_PLACEMENT_IN_SUBLEVEL = true;
    private static final boolean DEFAULT_BLOCK_INTERACTION_IN_SUBLEVEL = true;
    private static final boolean DEFAULT_SUBLEVEL_ALLOW_DISASSEMBLY = true;
    private static final boolean DEFAULT_ALLOW_OP_BYPASS_PLACEMENT = false;

    private static final boolean DEFAULT_ENABLE_DIMENSION_RESTRICTION = false;
    private static final DimensionPolicy.Mode DEFAULT_DIMENSION_RESTRICTION_MODE = DimensionPolicy.Mode.BLACKLIST;
    private static final boolean DEFAULT_ALLOW_OP_BYPASS_DIMENSION = false;

    private static final String PATH_PLAYER_LIMIT = "quota.maxStructuresPerPlayer";
    private static final String PATH_MAX_EXPANDABLE_LIMIT = "quota.maxExpandableStructuresPerPlayer";
    private static final String PATH_OPERATOR_LIMIT = "quota.maxStructuresPerOperator";
    private static final String PATH_CREATION_BLOCKED = "messages.creationBlocked";
    private static final String PATH_ENABLE_PHYSICS_BLACKLIST = "physicsBlacklist.enablePhysicsBlockBlacklist";
    private static final String PATH_ENABLE_UNBOUND_AUTO_BLACKLIST = "physicsBlacklist.enableUnboundAutoBlacklist";
    private static final String PATH_PHYSICS_FORBIDDEN_BLOCKS = "physicsBlacklist.physicsForbiddenBlocks";
    private static final String PATH_BLOCK_PLACEMENT_IN_SUBLEVEL = "physicsBlacklist.blockPlacementInSubLevel";
    private static final String PATH_BLOCK_INTERACTION_IN_SUBLEVEL = "physicsBlacklist.blockInteractionInSubLevel";
    private static final String PATH_SUBLEVEL_ALLOW_DISASSEMBLY = "physicsBlacklist.subLevelAllowDisassembly";
    private static final String PATH_ALLOW_OP_BYPASS_PLACEMENT = "physicsBlacklist.allowOpBypassPlacement";
    private static final String PATH_ENABLE_DIMENSION_RESTRICTION = "dimensionRestriction.enableDimensionRestriction";
    private static final String PATH_DIMENSION_RESTRICTION_MODE = "dimensionRestriction.dimensionRestrictionMode";
    private static final String PATH_RESTRICTED_DIMENSIONS = "dimensionRestriction.restrictedDimensions";
    private static final String PATH_ALLOW_OP_BYPASS_DIMENSION = "dimensionRestriction.allowOpBypassDimension";

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue DEFAULT_PLAYER_LIMIT;
    public static final ModConfigSpec.IntValue MAX_EXPANDABLE_PLAYER_LIMIT;
    public static final ModConfigSpec.IntValue DEFAULT_OPERATOR_LIMIT;
    public static final ModConfigSpec.ConfigValue<String> CREATION_BLOCKED_MESSAGE;

    public static final ModConfigSpec.BooleanValue ENABLE_PHYSICS_BLOCK_BLACKLIST;
    public static final ModConfigSpec.BooleanValue ENABLE_UNBOUND_AUTO_BLACKLIST;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> PHYSICS_FORBIDDEN_BLOCKS;
    public static final ModConfigSpec.BooleanValue BLOCK_PLACEMENT_IN_SUBLEVEL;
    public static final ModConfigSpec.BooleanValue BLOCK_INTERACTION_IN_SUBLEVEL;
    public static final ModConfigSpec.BooleanValue SUBLEVEL_ALLOW_DISASSEMBLY;
    public static final ModConfigSpec.BooleanValue ALLOW_OP_BYPASS_PLACEMENT;

    public static final ModConfigSpec.BooleanValue ENABLE_DIMENSION_RESTRICTION;
    public static final ModConfigSpec.EnumValue<DimensionPolicy.Mode> DIMENSION_RESTRICTION_MODE;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> RESTRICTED_DIMENSIONS;
    public static final ModConfigSpec.BooleanValue ALLOW_OP_BYPASS_DIMENSION;

    /** 一次替换完整快照，读取无需加锁，重载失败也不会留下半更新状态。 */
    private static volatile RuntimeSettings runtimeSettings = new RuntimeSettings(
            DEFAULT_PLAYER_LIMIT_VALUE,
            DEFAULT_MAX_EXPANDABLE_LIMIT_VALUE,
            DEFAULT_OPERATOR_LIMIT_VALUE,
            "",
            DEFAULT_ENABLE_PHYSICS_BLACKLIST,
            DEFAULT_ENABLE_UNBOUND_AUTO_BLACKLIST,
            List.of(),
            DEFAULT_BLOCK_PLACEMENT_IN_SUBLEVEL,
            DEFAULT_BLOCK_INTERACTION_IN_SUBLEVEL,
            DEFAULT_SUBLEVEL_ALLOW_DISASSEMBLY,
            DEFAULT_ALLOW_OP_BYPASS_PLACEMENT,
            DEFAULT_ENABLE_DIMENSION_RESTRICTION,
            DEFAULT_DIMENSION_RESTRICTION_MODE,
            List.of(),
            DEFAULT_ALLOW_OP_BYPASS_DIMENSION);

    /** 配置监听器和命令执行线程都可能访问该引用，使用 volatile 保证热重载可见性。 */
    private static volatile ModConfig commonConfig;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.push("quota");
        DEFAULT_PLAYER_LIMIT = builder
                .comment("普通玩家默认物理结构上限；-1 表示无限，0 表示禁止创建。")
                .defineInRange("maxStructuresPerPlayer", DEFAULT_PLAYER_LIMIT_VALUE, -1, Integer.MAX_VALUE);
        MAX_EXPANDABLE_PLAYER_LIMIT = builder
                .comment("玩家通过扩容许可物品（sable_quota:quota_permit）最多可提升到的物理结构上限；-1 表示不限制扩容上限，0 表示禁止使用扩容许可。")
                .defineInRange("maxExpandableStructuresPerPlayer", DEFAULT_MAX_EXPANDABLE_LIMIT_VALUE, -1, Integer.MAX_VALUE);
        DEFAULT_OPERATOR_LIMIT = builder
                .comment("服务器管理员（OP）默认物理结构上限；-1 表示无限。")
                .defineInRange("maxStructuresPerOperator", DEFAULT_OPERATOR_LIMIT_VALUE, -1, Integer.MAX_VALUE);
        builder.pop();

        builder.push("messages");
        CREATION_BLOCKED_MESSAGE = builder
                .comment(
                        "自定义额度不足提示，支持 {owned} 和 {limit} 占位符。",
                        "留空时按照玩家客户端语言使用内置文本。"
                )
                .define("creationBlocked", "");
        builder.pop();

        builder.push("physicsBlacklist");
        ENABLE_PHYSICS_BLOCK_BLACKLIST = builder
                .comment("全局防物理化方块黑名单总开关。关闭后，所有代码层拦截立即停用。")
                .define("enablePhysicsBlockBlacklist", DEFAULT_ENABLE_PHYSICS_BLACKLIST);
        ENABLE_UNBOUND_AUTO_BLACKLIST = builder
                .comment("可选联动（Unbound）：检测到安装 Unbound 模组时，自动将其高危多方块/锚点/传送方块加入防物理化黑名单。")
                .define("enableUnboundAutoBlacklist", DEFAULT_ENABLE_UNBOUND_AUTO_BLACKLIST);
        PHYSICS_FORBIDDEN_BLOCKS = builder
                .comment(
                        "自定义禁物理化方块黑名单（与数据包标签 #sable_quota:physics_forbidden 叠加生效）。",
                        "支持具体方块 ID（如 \"unbound:orbital_heart\"、\"minecraft:spawner\"）",
                        "或以 # 开头的方块标签（如 \"#c:relocation_not_supported\"）。"
                )
                .defineListAllowEmpty(
                        "physicsForbiddenBlocks",
                        List.of(),
                        () -> "",
                        entry -> entry instanceof String text && !text.isBlank());
        BLOCK_PLACEMENT_IN_SUBLEVEL = builder
                .comment("是否禁止玩家在已物理化的 Sable Sub-Level（飞船/步行机/过山车等）内手动放置黑名单方块。")
                .define("blockPlacementInSubLevel", DEFAULT_BLOCK_PLACEMENT_IN_SUBLEVEL);
        BLOCK_INTERACTION_IN_SUBLEVEL = builder
                .comment("是否禁止玩家在已物理化的 Sable Sub-Level 内右键交互/激活黑名单方块（不拦截左键挖掘破坏）。")
                .define("blockInteractionInSubLevel", DEFAULT_BLOCK_INTERACTION_IN_SUBLEVEL);
        SUBLEVEL_ALLOW_DISASSEMBLY = builder
                .comment("强烈建议开启：允许将黑名单方块从 Sub-Level 反向拆解回主世界，避免旧存档内方块卡死。")
                .define("subLevelAllowDisassembly", DEFAULT_SUBLEVEL_ALLOW_DISASSEMBLY);
        ALLOW_OP_BYPASS_PLACEMENT = builder
                .comment("是否允许 OP（权限等级 >= 2）豁免在 Sub-Level 内放置/交互黑名单方块，默认关闭以防误操作。")
                .define("allowOpBypassPlacement", DEFAULT_ALLOW_OP_BYPASS_PLACEMENT);
        builder.pop();

        builder.push("dimensionRestriction");
        ENABLE_DIMENSION_RESTRICTION = builder
                .comment("维度物理化限制总开关。开启后按 dimensionRestrictionMode 执行维度黑名单或白名单限制。")
                .define("enableDimensionRestriction", DEFAULT_ENABLE_DIMENSION_RESTRICTION);
        DIMENSION_RESTRICTION_MODE = builder
                .comment(
                        "维度限制模式：",
                        "  BLACKLIST = restrictedDimensions 列表中的维度禁止物理化（其他维度允许）",
                        "  WHITELIST = 仅 restrictedDimensions 列表中的维度允许物理化（其他维度全部禁止）"
                )
                .defineEnum("dimensionRestrictionMode", DEFAULT_DIMENSION_RESTRICTION_MODE);
        RESTRICTED_DIMENSIONS = builder
                .comment("受限制的维度 ID 列表，例如 [\"minecraft:the_end\", \"unbound:orbital_space\"]。")
                .defineListAllowEmpty(
                        "restrictedDimensions",
                        List.of(),
                        () -> "",
                        entry -> entry instanceof String text && !text.isBlank());
        ALLOW_OP_BYPASS_DIMENSION = builder
                .comment("是否允许 OP（权限等级 >= 2）绕过维度物理化黑/白名单限制，默认关闭。")
                .define("allowOpBypassDimension", DEFAULT_ALLOW_OP_BYPASS_DIMENSION);
        builder.pop();

        SPEC = builder.build();
    }

    private QuotaConfig() {
    }

    /** 响应 NeoForge 首次加载配置事件，同步初始快照与黑名单内存索引。 */
    public static void onConfigLoading(ModConfigEvent.Loading event) {
        applySpecValues(event.getConfig());
    }

    /** 响应 NeoForge 自动热重载配置事件，刷新运行时快照与黑名单内存索引。 */
    public static void onConfigReloading(ModConfigEvent.Reloading event) {
        applySpecValues(event.getConfig());
    }

    private static void applySpecValues(ModConfig config) {
        if (config.getSpec() == SPEC) {
            commonConfig = config;
            List<String> forbiddenEntries = copyStringList(PHYSICS_FORBIDDEN_BLOCKS.get());
            List<String> restrictedDimensionEntries = copyStringList(RESTRICTED_DIMENSIONS.get());
            runtimeSettings = new RuntimeSettings(
                    DEFAULT_PLAYER_LIMIT.get(),
                    MAX_EXPANDABLE_PLAYER_LIMIT.get(),
                    DEFAULT_OPERATOR_LIMIT.get(),
                    CREATION_BLOCKED_MESSAGE.get(),
                    ENABLE_PHYSICS_BLOCK_BLACKLIST.get(),
                    ENABLE_UNBOUND_AUTO_BLACKLIST.get(),
                    forbiddenEntries,
                    BLOCK_PLACEMENT_IN_SUBLEVEL.get(),
                    BLOCK_INTERACTION_IN_SUBLEVEL.get(),
                    SUBLEVEL_ALLOW_DISASSEMBLY.get(),
                    ALLOW_OP_BYPASS_PLACEMENT.get(),
                    ENABLE_DIMENSION_RESTRICTION.get(),
                    DIMENSION_RESTRICTION_MODE.get(),
                    restrictedDimensionEntries,
                    ALLOW_OP_BYPASS_DIMENSION.get());
            PhysicsBlacklist.rebuildFromConfig(forbiddenEntries);
            DimensionPolicy.rebuildFromConfig(restrictedDimensionEntries);
        }
    }

    /**
     * 从磁盘重新解析并校验完整配置文件；任一字段缺失合法类型或超出范围时抛出异常并保留旧快照。
     *
     * @throws IOException              磁盘读取失败时抛出
     * @throws IllegalStateException    配置尚未注册完成时抛出
     * @throws IllegalArgumentException 配置字段类型或取值范围非法时抛出
     */
    public static void reloadFromDisk() throws IOException {
        ModConfig config = commonConfig;
        if (config == null) {
            throw new IllegalStateException("Sable Quota config is not registered");
        }

        CommentedConfig parsed = CommentedConfig.inMemory();
        try (Reader reader = Files.newBufferedReader(config.getFullPath())) {
            new TomlParser().parse(reader, parsed, ParsingMode.REPLACE);
        }

        int playerLimit = readLimit(parsed, PATH_PLAYER_LIMIT, DEFAULT_PLAYER_LIMIT_VALUE);
        int maxExpandableLimit = readLimit(parsed, PATH_MAX_EXPANDABLE_LIMIT, DEFAULT_MAX_EXPANDABLE_LIMIT_VALUE);
        int operatorLimit = readLimit(parsed, PATH_OPERATOR_LIMIT, DEFAULT_OPERATOR_LIMIT_VALUE);
        Object messageValue = parsed.get(PATH_CREATION_BLOCKED);
        if (messageValue != null && !(messageValue instanceof String)) {
            throw new IllegalArgumentException(PATH_CREATION_BLOCKED + " must be a string");
        }
        String blockedMessage = messageValue instanceof String message ? message : "";

        boolean enableBlacklist = readBoolean(parsed, PATH_ENABLE_PHYSICS_BLACKLIST, DEFAULT_ENABLE_PHYSICS_BLACKLIST);
        boolean enableUnboundAuto = readBoolean(
                parsed, PATH_ENABLE_UNBOUND_AUTO_BLACKLIST, DEFAULT_ENABLE_UNBOUND_AUTO_BLACKLIST);
        List<String> forbiddenEntries = readStringList(parsed, PATH_PHYSICS_FORBIDDEN_BLOCKS);
        boolean blockPlacement = readBoolean(parsed, PATH_BLOCK_PLACEMENT_IN_SUBLEVEL, DEFAULT_BLOCK_PLACEMENT_IN_SUBLEVEL);
        boolean blockInteraction = readBoolean(parsed, PATH_BLOCK_INTERACTION_IN_SUBLEVEL, DEFAULT_BLOCK_INTERACTION_IN_SUBLEVEL);
        boolean allowDisassembly = readBoolean(parsed, PATH_SUBLEVEL_ALLOW_DISASSEMBLY, DEFAULT_SUBLEVEL_ALLOW_DISASSEMBLY);
        boolean allowOpBypass = readBoolean(parsed, PATH_ALLOW_OP_BYPASS_PLACEMENT, DEFAULT_ALLOW_OP_BYPASS_PLACEMENT);

        boolean enableDimensionRestriction = readBoolean(
                parsed, PATH_ENABLE_DIMENSION_RESTRICTION, DEFAULT_ENABLE_DIMENSION_RESTRICTION);
        DimensionPolicy.Mode dimensionMode = readDimensionMode(
                parsed, PATH_DIMENSION_RESTRICTION_MODE, DEFAULT_DIMENSION_RESTRICTION_MODE);
        List<String> restrictedDimensionEntries = readStringList(parsed, PATH_RESTRICTED_DIMENSIONS);
        boolean allowOpBypassDimension = readBoolean(
                parsed, PATH_ALLOW_OP_BYPASS_DIMENSION, DEFAULT_ALLOW_OP_BYPASS_DIMENSION);

        runtimeSettings = new RuntimeSettings(
                playerLimit,
                maxExpandableLimit,
                operatorLimit,
                blockedMessage,
                enableBlacklist,
                enableUnboundAuto,
                forbiddenEntries,
                blockPlacement,
                blockInteraction,
                allowDisassembly,
                allowOpBypass,
                enableDimensionRestriction,
                dimensionMode,
                restrictedDimensionEntries,
                allowOpBypassDimension);
        PhysicsBlacklist.rebuildFromConfig(forbiddenEntries);
        DimensionPolicy.rebuildFromConfig(restrictedDimensionEntries);
    }

    /**
     * 运行时向 {@code physicsForbiddenBlocks} 动态新增条目并持久化写回配置文件，立即刷新内存快照。
     *
     * @return 若实际新增了条目返回 {@code true}；若条目已存在返回 {@code false}。
     */
    public static synchronized boolean addPhysicsForbiddenEntry(String normalizedEntry) {
        RuntimeSettings current = runtimeSettings;
        if (current.physicsForbiddenBlocks().contains(normalizedEntry)) {
            return false;
        }

        List<String> updated = new ArrayList<>(current.physicsForbiddenBlocks());
        updated.add(normalizedEntry);
        List<String> immutableUpdated = List.copyOf(updated);

        runtimeSettings = current.withPhysicsForbiddenBlocks(immutableUpdated);
        persistPhysicsForbiddenBlocks(updated);
        PhysicsBlacklist.rebuildFromConfig(immutableUpdated);
        return true;
    }

    /**
     * 运行时从 {@code physicsForbiddenBlocks} 动态移除条目并持久化写回配置文件，立即刷新内存快照。
     *
     * @return 若成功移除了条目返回 {@code true}；若条目不存在返回 {@code false}。
     */
    public static synchronized boolean removePhysicsForbiddenEntry(String normalizedEntry) {
        RuntimeSettings current = runtimeSettings;
        if (!current.physicsForbiddenBlocks().contains(normalizedEntry)) {
            return false;
        }

        List<String> updated = new ArrayList<>(current.physicsForbiddenBlocks());
        updated.remove(normalizedEntry);
        List<String> immutableUpdated = List.copyOf(updated);

        runtimeSettings = current.withPhysicsForbiddenBlocks(immutableUpdated);
        persistPhysicsForbiddenBlocks(updated);
        PhysicsBlacklist.rebuildFromConfig(immutableUpdated);
        return true;
    }

    private static void persistPhysicsForbiddenBlocks(List<String> updated) {
        if (SPEC.isLoaded()) {
            PHYSICS_FORBIDDEN_BLOCKS.set(updated);
            PHYSICS_FORBIDDEN_BLOCKS.save();
        }
    }

    /** 运行时启用或停用维度物理化限制并写回配置文件。 */
    public static synchronized void setDimensionRestrictionEnabled(boolean enabled) {
        runtimeSettings = runtimeSettings.withDimensionRestrictionEnabled(enabled);
        if (SPEC.isLoaded()) {
            ENABLE_DIMENSION_RESTRICTION.set(enabled);
            ENABLE_DIMENSION_RESTRICTION.save();
        }
    }

    /** 运行时切换维度黑名单 / 白名单模式并写回配置文件。 */
    public static synchronized void setDimensionRestrictionMode(DimensionPolicy.Mode mode) {
        runtimeSettings = runtimeSettings.withDimensionRestrictionMode(mode);
        if (SPEC.isLoaded()) {
            DIMENSION_RESTRICTION_MODE.set(mode);
            DIMENSION_RESTRICTION_MODE.save();
        }
    }

    /** 运行时向 {@code restrictedDimensions} 新增维度 ID 并持久化保存，立即生效。 */
    public static synchronized boolean addRestrictedDimension(String normalizedDimensionId) {
        RuntimeSettings current = runtimeSettings;
        if (current.restrictedDimensions().contains(normalizedDimensionId)) {
            return false;
        }
        List<String> updated = new ArrayList<>(current.restrictedDimensions());
        updated.add(normalizedDimensionId);
        List<String> immutableUpdated = List.copyOf(updated);

        runtimeSettings = current.withRestrictedDimensions(immutableUpdated);
        persistRestrictedDimensions(updated);
        DimensionPolicy.rebuildFromConfig(immutableUpdated);
        return true;
    }

    /** 运行时从 {@code restrictedDimensions} 移除维度 ID 并持久化保存，立即生效。 */
    public static synchronized boolean removeRestrictedDimension(String normalizedDimensionId) {
        RuntimeSettings current = runtimeSettings;
        if (!current.restrictedDimensions().contains(normalizedDimensionId)) {
            return false;
        }
        List<String> updated = new ArrayList<>(current.restrictedDimensions());
        updated.remove(normalizedDimensionId);
        List<String> immutableUpdated = List.copyOf(updated);

        runtimeSettings = current.withRestrictedDimensions(immutableUpdated);
        persistRestrictedDimensions(updated);
        DimensionPolicy.rebuildFromConfig(immutableUpdated);
        return true;
    }

    /** 运行时清空 {@code restrictedDimensions} 并持久化保存，立即生效。 */
    public static synchronized int clearRestrictedDimensions() {
        RuntimeSettings current = runtimeSettings;
        int removedCount = current.restrictedDimensions().size();
        if (removedCount == 0) {
            return 0;
        }
        runtimeSettings = current.withRestrictedDimensions(List.of());
        persistRestrictedDimensions(List.of());
        DimensionPolicy.rebuildFromConfig(List.of());
        return removedCount;
    }

    private static void persistRestrictedDimensions(List<String> updated) {
        if (SPEC.isLoaded()) {
            RESTRICTED_DIMENSIONS.set(updated);
            RESTRICTED_DIMENSIONS.save();
        }
    }

    private static DimensionPolicy.Mode readDimensionMode(
            CommentedConfig config,
            String path,
            DimensionPolicy.Mode defaultValue) {
        Object value = config.get(path);
        if (value == null) {
            return defaultValue;
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(path + " must be BLACKLIST or WHITELIST");
        }
        DimensionPolicy.Mode mode = DimensionPolicy.Mode.parse(text);
        if (mode == null) {
            throw new IllegalArgumentException(path + " must be BLACKLIST or WHITELIST");
        }
        return mode;
    }

    /**
     * 严格读取整数上限配置，拒绝浮点数（如 {@code 3.0}）与小于 {@code -1} 或溢出 {@code int} 的值。
     */
    private static int readLimit(CommentedConfig config, String path, int defaultValue) {
        Object value = config.get(path);
        if (value == null) {
            return defaultValue;
        }
        if (!(value instanceof Integer || value instanceof Long)) {
            throw new IllegalArgumentException(path + " must be an integer");
        }

        long limit = ((Number) value).longValue();
        if (limit < -1 || limit > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(path + " must be between -1 and " + Integer.MAX_VALUE);
        }
        return (int) limit;
    }

    private static boolean readBoolean(CommentedConfig config, String path, boolean defaultValue) {
        Object value = config.get(path);
        if (value == null) {
            return defaultValue;
        }
        if (!(value instanceof Boolean flag)) {
            throw new IllegalArgumentException(path + " must be a boolean");
        }
        return flag;
    }

    private static List<String> readStringList(CommentedConfig config, String path) {
        Object value = config.get(path);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> rawList)) {
            throw new IllegalArgumentException(path + " must be a list of strings");
        }
        List<String> result = new ArrayList<>(rawList.size());
        for (Object item : rawList) {
            if (!(item instanceof String text)) {
                throw new IllegalArgumentException(path + " must contain only strings");
            }
            String trimmed = text.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return List.copyOf(result);
    }

    private static List<String> copyStringList(List<? extends String> rawList) {
        if (rawList == null || rawList.isEmpty()) {
            return List.of();
        }
        List<String> result = new ArrayList<>(rawList.size());
        for (String item : rawList) {
            if (item != null) {
                String trimmed = item.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
        }
        return List.copyOf(result);
    }

    public static int defaultPlayerLimit() {
        return runtimeSettings.playerLimit();
    }

    public static int maxExpandablePlayerLimit() {
        return runtimeSettings.maxExpandablePlayerLimit();
    }

    public static int defaultOperatorLimit() {
        return runtimeSettings.operatorLimit();
    }

    public static String creationBlockedMessage() {
        return runtimeSettings.creationBlockedMessage();
    }

    public static boolean enablePhysicsBlockBlacklist() {
        return runtimeSettings.enablePhysicsBlockBlacklist();
    }

    public static boolean enableUnboundAutoBlacklist() {
        return runtimeSettings.enableUnboundAutoBlacklist();
    }

    public static List<String> physicsForbiddenBlocks() {
        return runtimeSettings.physicsForbiddenBlocks();
    }

    public static boolean blockPlacementInSubLevel() {
        return runtimeSettings.blockPlacementInSubLevel();
    }

    public static boolean blockInteractionInSubLevel() {
        return runtimeSettings.blockInteractionInSubLevel();
    }

    public static boolean subLevelAllowDisassembly() {
        return runtimeSettings.subLevelAllowDisassembly();
    }

    public static boolean allowOpBypassPlacement() {
        return runtimeSettings.allowOpBypassPlacement();
    }

    public static boolean enableDimensionRestriction() {
        return runtimeSettings.enableDimensionRestriction();
    }

    public static DimensionPolicy.Mode dimensionRestrictionMode() {
        return runtimeSettings.dimensionRestrictionMode();
    }

    public static List<String> restrictedDimensions() {
        return runtimeSettings.restrictedDimensions();
    }

    public static boolean allowOpBypassDimension() {
        return runtimeSettings.allowOpBypassDimension();
    }

    private record RuntimeSettings(
            int playerLimit,
            int maxExpandablePlayerLimit,
            int operatorLimit,
            String creationBlockedMessage,
            boolean enablePhysicsBlockBlacklist,
            boolean enableUnboundAutoBlacklist,
            List<String> physicsForbiddenBlocks,
            boolean blockPlacementInSubLevel,
            boolean blockInteractionInSubLevel,
            boolean subLevelAllowDisassembly,
            boolean allowOpBypassPlacement,
            boolean enableDimensionRestriction,
            DimensionPolicy.Mode dimensionRestrictionMode,
            List<String> restrictedDimensions,
            boolean allowOpBypassDimension
    ) {
        private RuntimeSettings withPhysicsForbiddenBlocks(List<String> updatedEntries) {
            return new RuntimeSettings(
                    playerLimit,
                    maxExpandablePlayerLimit,
                    operatorLimit,
                    creationBlockedMessage,
                    enablePhysicsBlockBlacklist,
                    enableUnboundAutoBlacklist,
                    updatedEntries,
                    blockPlacementInSubLevel,
                    blockInteractionInSubLevel,
                    subLevelAllowDisassembly,
                    allowOpBypassPlacement,
                    enableDimensionRestriction,
                    dimensionRestrictionMode,
                    restrictedDimensions,
                    allowOpBypassDimension);
        }

        private RuntimeSettings withDimensionRestrictionEnabled(boolean enabled) {
            return new RuntimeSettings(
                    playerLimit,
                    maxExpandablePlayerLimit,
                    operatorLimit,
                    creationBlockedMessage,
                    enablePhysicsBlockBlacklist,
                    enableUnboundAutoBlacklist,
                    physicsForbiddenBlocks,
                    blockPlacementInSubLevel,
                    blockInteractionInSubLevel,
                    subLevelAllowDisassembly,
                    allowOpBypassPlacement,
                    enabled,
                    dimensionRestrictionMode,
                    restrictedDimensions,
                    allowOpBypassDimension);
        }

        private RuntimeSettings withDimensionRestrictionMode(DimensionPolicy.Mode mode) {
            return new RuntimeSettings(
                    playerLimit,
                    maxExpandablePlayerLimit,
                    operatorLimit,
                    creationBlockedMessage,
                    enablePhysicsBlockBlacklist,
                    enableUnboundAutoBlacklist,
                    physicsForbiddenBlocks,
                    blockPlacementInSubLevel,
                    blockInteractionInSubLevel,
                    subLevelAllowDisassembly,
                    allowOpBypassPlacement,
                    enableDimensionRestriction,
                    mode,
                    restrictedDimensions,
                    allowOpBypassDimension);
        }

        private RuntimeSettings withRestrictedDimensions(List<String> updatedDimensions) {
            return new RuntimeSettings(
                    playerLimit,
                    maxExpandablePlayerLimit,
                    operatorLimit,
                    creationBlockedMessage,
                    enablePhysicsBlockBlacklist,
                    enableUnboundAutoBlacklist,
                    physicsForbiddenBlocks,
                    blockPlacementInSubLevel,
                    blockInteractionInSubLevel,
                    subLevelAllowDisassembly,
                    allowOpBypassPlacement,
                    enableDimensionRestriction,
                    dimensionRestrictionMode,
                    updatedDimensions,
                    allowOpBypassDimension);
        }
    }
}
