package com.finkkk.sable_quota;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.io.ParsingMode;
import com.electronwill.nightconfig.toml.TomlParser;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;

/**
 * 定义 NeoForge 通用配置，并维护可原子替换的运行时配置快照。
 *
 * <p>运行时读取统一走 {@code volatile} 不可变快照 {@link RuntimeSettings}，避免高频配额校验时加锁；
 * 热重载时先完整解析并校验所有字段，只有全部合法后才一次性切换快照，确保失败时不会留下半更新状态。</p>
 */
public final class QuotaConfig {

    private static final int DEFAULT_PLAYER_LIMIT_VALUE = 3;
    private static final int DEFAULT_OPERATOR_LIMIT_VALUE = -1;

    private static final String PATH_PLAYER_LIMIT = "quota.maxStructuresPerPlayer";
    private static final String PATH_OPERATOR_LIMIT = "quota.maxStructuresPerOperator";
    private static final String PATH_CREATION_BLOCKED = "messages.creationBlocked";

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue DEFAULT_PLAYER_LIMIT;
    public static final ModConfigSpec.IntValue DEFAULT_OPERATOR_LIMIT;
    public static final ModConfigSpec.ConfigValue<String> CREATION_BLOCKED_MESSAGE;

    /** 一次替换完整快照，读取无需加锁，重载失败也不会留下半更新状态。 */
    private static volatile RuntimeSettings runtimeSettings = new RuntimeSettings(
            DEFAULT_PLAYER_LIMIT_VALUE, DEFAULT_OPERATOR_LIMIT_VALUE, "");
    /** 配置监听器和命令执行线程都可能访问该引用，使用 volatile 保证热重载可见性。 */
    private static volatile ModConfig commonConfig;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.push("quota");
        DEFAULT_PLAYER_LIMIT = builder
                .comment("普通玩家默认物理结构上限；-1 表示无限，0 表示禁止创建。")
                .defineInRange("maxStructuresPerPlayer", DEFAULT_PLAYER_LIMIT_VALUE, -1, Integer.MAX_VALUE);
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
        SPEC = builder.build();
    }

    private QuotaConfig() {
    }

    /** 响应 NeoForge 首次加载配置事件，同步初始快照。 */
    public static void onConfigLoading(ModConfigEvent.Loading event) {
        applySpecValues(event.getConfig());
    }

    /** 响应 NeoForge 自动热重载配置事件，刷新运行时快照。 */
    public static void onConfigReloading(ModConfigEvent.Reloading event) {
        applySpecValues(event.getConfig());
    }

    private static void applySpecValues(ModConfig config) {
        if (config.getSpec() == SPEC) {
            commonConfig = config;
            runtimeSettings = new RuntimeSettings(
                    DEFAULT_PLAYER_LIMIT.get(),
                    DEFAULT_OPERATOR_LIMIT.get(),
                    CREATION_BLOCKED_MESSAGE.get());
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
        int operatorLimit = readLimit(parsed, PATH_OPERATOR_LIMIT, DEFAULT_OPERATOR_LIMIT_VALUE);
        Object messageValue = parsed.get(PATH_CREATION_BLOCKED);
        if (messageValue != null && !(messageValue instanceof String)) {
            throw new IllegalArgumentException(PATH_CREATION_BLOCKED + " must be a string");
        }
        String blockedMessage = messageValue instanceof String message ? message : "";
        runtimeSettings = new RuntimeSettings(playerLimit, operatorLimit, blockedMessage);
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

    public static int defaultPlayerLimit() {
        return runtimeSettings.playerLimit();
    }

    public static int defaultOperatorLimit() {
        return runtimeSettings.operatorLimit();
    }

    public static String creationBlockedMessage() {
        return runtimeSettings.creationBlockedMessage();
    }

    private record RuntimeSettings(int playerLimit, int operatorLimit, String creationBlockedMessage) {
    }
}
