package com.finkkk.sable_quota.blacklist;

import com.finkkk.sable_quota.QuotaConfig;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * 第四层防线：纯 NeoForge 原生事件监听器（0 Mixin），防止玩家在已物理化的 Sable Sub-Level
 * （飞船、步行机、过山车等）内手动放置或右键激活黑名单方块。
 *
 * <p>绝不拦截左键挖掘破坏，保证玩家随时可以安全拆掉误放或旧存档中已存在的黑名单方块。</p>
 */
public final class PhysicsBlacklistEvents {

    private static final int OP_BYPASS_PERMISSION_LEVEL = 2;
    private static final ResourceLocation SIMULATED_HONEY_GLUE =
            ResourceLocation.fromNamespaceAndPath("simulated", "honey_glue");

    private PhysicsBlacklistEvents() {
    }

    /** 将全部黑名单相关事件以合适优先级注册到 NeoForge 游戏事件总线。 */
    public static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, PhysicsBlacklistEvents::onEntityPlace);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, PhysicsBlacklistEvents::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, PhysicsBlacklistEvents::onRightClickItem);
        NeoForge.EVENT_BUS.addListener(PhysicsBlacklistEvents::onTagsUpdated);
        NeoForge.EVENT_BUS.addListener(PhysicsBlacklistEvents::onServerStarting);
        NeoForge.EVENT_BUS.addListener(PhysicsBlacklistEvents::onServerStopped);
    }

    private static void onEntityPlace(BlockEvent.EntityPlaceEvent event) {
        if (!QuotaConfig.enablePhysicsBlockBlacklist() || !QuotaConfig.blockPlacementInSubLevel()) {
            return;
        }
        // 99.99% 普通方块在此 1 步短路返回，不执行任何坐标/容器查询。
        BlockState placedState = event.getPlacedBlock();
        if (!PhysicsBlacklist.isForbidden(placedState)) {
            return;
        }
        if (!(event.getLevel() instanceof Level level)) {
            return;
        }
        if (!isInsideSubLevelBounds(level, event.getPos())) {
            return;
        }
        if (canBypass(event.getEntity())) {
            return;
        }

        event.setCanceled(true);
        if (event.getEntity() instanceof ServerPlayer player) {
            player.displayClientMessage(
                    Component.translatable(
                            "message.sable_quota.blacklist_place_blocked",
                            placedState.getBlock().getName())
                            .withStyle(ChatFormatting.RED),
                    true);
        }
    }

    private static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Level level = event.getLevel();
        if (isHoneyGlueBlockedInDimension(level, event.getEntity(), event.getItemStack())) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
            if (event.getEntity() instanceof ServerPlayer player) {
                DimensionPolicy.notifyHoneyGlueBlocked(player, level.dimension().location());
            }
            return;
        }

        if (!QuotaConfig.enablePhysicsBlockBlacklist() || !QuotaConfig.blockInteractionInSubLevel()) {
            return;
        }
        BlockPos pos = event.getPos();
        BlockState state = level.getBlockState(pos);
        // 普通方块 1 步短路返回。
        if (!PhysicsBlacklist.isForbidden(state)) {
            return;
        }
        if (!isInsideSubLevelBounds(level, pos)) {
            return;
        }
        if (canBypass(event.getEntity())) {
            return;
        }

        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.FAIL);
        if (event.getEntity() instanceof ServerPlayer player) {
            player.displayClientMessage(
                    Component.translatable(
                            "message.sable_quota.blacklist_interact_blocked",
                            state.getBlock().getName())
                            .withStyle(ChatFormatting.RED),
                    true);
        }
    }

    private static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        Level level = event.getLevel();
        if (!isHoneyGlueBlockedInDimension(level, event.getEntity(), event.getItemStack())) {
            return;
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.FAIL);
        if (event.getEntity() instanceof ServerPlayer player) {
            DimensionPolicy.notifyHoneyGlueBlocked(player, level.dimension().location());
        }
    }

    private static boolean isHoneyGlueBlockedInDimension(Level level, Entity actor, ItemStack stack) {
        if (!QuotaConfig.enableDimensionRestriction()
                || stack == null
                || stack.isEmpty()
                || !(level instanceof ServerLevel serverLevel)) {
            return false;
        }
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!SIMULATED_HONEY_GLUE.equals(itemId)) {
            return false;
        }
        return !DimensionPolicy.isAssemblyAllowed(serverLevel, actor == null ? null : actor.getUUID());
    }

    private static void onTagsUpdated(TagsUpdatedEvent event) {
        PhysicsBlacklist.rebuildFromConfig();
    }

    private static void onServerStarting(ServerStartingEvent event) {
        PhysicsBlacklist.rebuildFromConfig();
        DimensionPolicy.rebuildFromConfig();
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        PhysicsBlacklist.clearRuntimeCaches();
        DimensionPolicy.clearRuntimeCaches();
    }

    private static boolean isInsideSubLevelBounds(Level level, BlockPos pos) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        return container != null && container.inBounds(pos);
    }

    private static boolean canBypass(Entity entity) {
        return QuotaConfig.allowOpBypassPlacement()
                && entity instanceof ServerPlayer player
                && player.hasPermissions(OP_BYPASS_PERMISSION_LEVEL);
    }
}
