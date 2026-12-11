package com.finkkk.sable_quota;

import com.finkkk.sable_quota.blacklist.PhysicsBlacklistEvents;
import com.finkkk.sable_quota.command.SableQuotaCommands;
import com.finkkk.sable_quota.compat.AddonCompatHelper;
import com.finkkk.sable_quota.compat.SimulatedCompatHandler;
import com.finkkk.sable_quota.network.QuotaNetwork;
import com.finkkk.sable_quota.quota.QuotaEventHandlers;
import com.finkkk.sable_quota.quota.SableCommandGuard;
import com.finkkk.sable_quota.registry.ModRegistry;
import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.platform.SableEventPlatform;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * Sable Quota 模组入口：只负责注册配置、事件监听器、管理指令与 Sable 容器生命周期钩子。
 */
@Mod(SableQuota.MODID)
public final class SableQuota {

    public static final String MODID = "sable_quota";
    public static final Logger LOGGER = LogUtils.getLogger();

    public SableQuota(IEventBus modEventBus, ModContainer modContainer) {
        // 注册并监听通用配置文件
        modContainer.registerConfig(ModConfig.Type.COMMON, QuotaConfig.SPEC);
        modEventBus.addListener(QuotaConfig::onConfigLoading);
        modEventBus.addListener(QuotaConfig::onConfigReloading);

        // 注册物品、创造模式分类与网络数据包
        ModRegistry.register(modEventBus);
        modEventBus.addListener(QuotaNetwork::registerPayloads);

        // 注册核心配额事件与指令
        NeoForge.EVENT_BUS.addListener(SableCommandGuard::onCommand);
        NeoForge.EVENT_BUS.addListener(SableQuotaCommands::register);
        NeoForge.EVENT_BUS.addListener(QuotaEventHandlers::onBlockBreak);
        NeoForge.EVENT_BUS.addListener(QuotaEventHandlers::onServerTickPre);
        NeoForge.EVENT_BUS.addListener(QuotaEventHandlers::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(QuotaEventHandlers::onServerStopped);

        // 注册可选模组（Simulated / Aeronautics / Photomancy 等附属模组）交互兼容监听
        NeoForge.EVENT_BUS.addListener(SimulatedCompatHandler::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(AddonCompatHelper::onRightClickBlock);

        // 注册全局防物理化方块黑名单事件（Sub-Level 内防放置/防激活 + 标签同步刷新）
        PhysicsBlacklistEvents.register();

        // 挂载 Sable 维度容器就绪观察器
        SableEventPlatform.INSTANCE.onSubLevelContainerReady(QuotaEventHandlers::onSubLevelContainerReady);

        LOGGER.info("Sable Quota loaded with default limits: players={}, operators={}.",
                QuotaConfig.DEFAULT_PLAYER_LIMIT.getDefault(),
                QuotaConfig.DEFAULT_OPERATOR_LIMIT.getDefault());
    }
}
