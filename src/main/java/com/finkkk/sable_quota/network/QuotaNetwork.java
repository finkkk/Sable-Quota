package com.finkkk.sable_quota.network;

import com.finkkk.sable_quota.SableQuota;
import com.finkkk.sable_quota.client.QuotaClientHooks;
import com.finkkk.sable_quota.localization.ServerTranslations;
import com.finkkk.sable_quota.quota.QuotaSavedData;
import com.finkkk.sable_quota.quota.QuotaService;
import com.finkkk.sable_quota.quota.StructureDeletionService;
import com.finkkk.sable_quota.registry.ModRegistry;
import com.mojang.authlib.GameProfile;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 物理结构终端的网络通信注册与服务端权威处理器。
 *
 * <p>核心设计原则：</p>
 * <ul>
 *     <li>所有权限判断（是否允许查看他人结构、是否允许远程删除）完全由服务端复核。</li>
 *     <li>快照构建先一次性扫描内存中已加载的 Sub-Level（不唤醒任何未加载区块/结构），
 *         再按 O(1) 组装全服列表，避免大服多维度下产生 N×D 次重复查找。</li>
 *     <li>通过 {@link FMLEnvironment#dist} 隔离客户端屏幕打开调用，确保专用服务端不加载任何客户端类。</li>
 * </ul>
 */
public final class QuotaNetwork {

    private static final String PROTOCOL_VERSION = "1";
    private static final int ADMIN_PERMISSION_LEVEL = 2;
    private static final long REFRESH_COOLDOWN_TICKS = 5;

    /** 服务端主线程维护的刷新节流表，避免客户端高频发包刷屏。 */
    private static final Map<UUID, Long> LAST_REFRESH_TICK = new HashMap<>();

    private QuotaNetwork() {
    }

    /** 注册所有终端相关的 C2S / S2C 自定义网络负载。 */
    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
        registrar.playToClient(
                OpenQuotaTerminalPayload.TYPE,
                OpenQuotaTerminalPayload.STREAM_CODEC,
                QuotaNetwork::handleOpenTerminal);
        registrar.playToServer(
                RequestQuotaTerminalRefreshPayload.TYPE,
                RequestQuotaTerminalRefreshPayload.STREAM_CODEC,
                QuotaNetwork::handleRefreshRequest);
        registrar.playToServer(
                DeleteQuotaStructurePayload.TYPE,
                DeleteQuotaStructurePayload.STREAM_CODEC,
                QuotaNetwork::handleDeleteRequest);
    }

    /** 向指定玩家收集并下发当前视角的物理结构快照（普通玩家仅自己，OP 为全服）。 */
    public static void sendOpenTerminal(ServerPlayer player, String feedbackMessage, boolean feedbackError) {
        OpenQuotaTerminalPayload payload = buildSnapshot(player, feedbackMessage, feedbackError);
        PacketDistributor.sendToPlayer(player, payload);
    }

    /** 清理服务器停止时的刷新节流缓存。 */
    public static void clearServerState() {
        LAST_REFRESH_TICK.clear();
    }

    private static void handleOpenTerminal(OpenQuotaTerminalPayload payload, IPayloadContext context) {
        if (!FMLEnvironment.dist.isClient()) {
            return;
        }
        context.enqueueWork(() -> QuotaClientHooks.openOrUpdateTerminal(payload));
    }

    private static void handleRefreshRequest(RequestQuotaTerminalRefreshPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !isHoldingTerminal(player)) {
                return;
            }
            long now = player.serverLevel().getGameTime();
            Long lastTick = LAST_REFRESH_TICK.get(player.getUUID());
            if (lastTick != null && now >= lastTick && now - lastTick < REFRESH_COOLDOWN_TICKS) {
                return;
            }
            LAST_REFRESH_TICK.put(player.getUUID(), now);
            sendOpenTerminal(player, "", false);
        });
    }

    private static void handleDeleteRequest(DeleteQuotaStructurePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!player.hasPermissions(ADMIN_PERMISSION_LEVEL)) {
                sendOpenTerminal(
                        player,
                        ServerTranslations.text(player, "screen.sable_quota.terminal.no_permission").getString(),
                        true);
                return;
            }

            UUID structureId = payload.structureId();
            try {
                StructureDeletionService.DeleteResult result =
                        StructureDeletionService.delete(player.getServer(), structureId);
                switch (result.status()) {
                    case DELETED -> sendOpenTerminal(
                            player,
                            ServerTranslations.text(
                                    player,
                                    result.initiallyLoaded()
                                            ? "command.sable_quota.delete_success_loaded"
                                            : "command.sable_quota.delete_success_unloaded",
                                    structureId.toString(),
                                    result.dimension().toString()).getString(),
                            false);
                    case NOT_FOUND -> sendOpenTerminal(
                            player,
                            ServerTranslations.text(
                                    player,
                                    "command.sable_quota.delete_not_found",
                                    structureId.toString()).getString(),
                            true);
                    case LOAD_FAILED -> sendOpenTerminal(
                            player,
                            ServerTranslations.text(
                                    player,
                                    "command.sable_quota.delete_load_failed",
                                    structureId.toString(),
                                    result.dimension().toString()).getString(),
                            true);
                }
            } catch (RuntimeException exception) {
                SableQuota.LOGGER.error("Failed to delete Sable structure {} from terminal UI", structureId, exception);
                String reason = exception.getMessage() == null || exception.getMessage().isBlank()
                        ? exception.getClass().getSimpleName()
                        : exception.getMessage();
                sendOpenTerminal(
                        player,
                        ServerTranslations.text(
                                player,
                                "command.sable_quota.delete_failed",
                                structureId.toString(),
                                reason).getString(),
                        true);
            }
        });
    }

    private static boolean isHoldingTerminal(ServerPlayer player) {
        return player.getMainHandItem().is(ModRegistry.QUOTA_TERMINAL.get())
                || player.getOffhandItem().is(ModRegistry.QUOTA_TERMINAL.get());
    }

    /**
     * 构建终端界面的结构列表快照：
     * 1. 先一次性索引各维度当前内存中已加载的 Sub-Level（不触发任何区块加载）。
     * 2. 根据查看者是否为 OP 收集自己或全服已归属结构，并同步更新已加载结构的最后坐标。
     * 3. 按“已加载优先 → 所属玩家名 → 结构 UUID”稳定排序，避免刷新时列表顺序跳动。
     */
    private static OpenQuotaTerminalPayload buildSnapshot(ServerPlayer viewer,
                                                          String feedbackMessage,
                                                          boolean feedbackError) {
        MinecraftServer server = viewer.getServer();
        QuotaSavedData data = QuotaSavedData.get(server);
        boolean isOperator = viewer.hasPermissions(ADMIN_PERMISSION_LEVEL);

        QuotaService.QuotaStatus viewerStatus = QuotaService.getStatus(viewer);
        Map<UUID, LoadedSubLevelSnapshot> loadedMap = collectLoadedSubLevels(server);
        Map<UUID, String> ownerNameCache = new HashMap<>();

        List<TerminalStructureEntry> entries = new ArrayList<>();
        if (isOperator) {
            for (Map.Entry<UUID, UUID> ownership : data.getAllStructureOwners().entrySet()) {
                entries.add(buildEntry(
                        server, data, loadedMap, ownerNameCache,
                        ownership.getKey(), ownership.getValue()));
            }
        } else {
            UUID viewerId = viewer.getUUID();
            for (UUID structureId : data.getStructuresOwnedBy(viewerId)) {
                entries.add(buildEntry(
                        server, data, loadedMap, ownerNameCache,
                        structureId, viewerId));
            }
        }

        UUID viewerId = viewer.getUUID();
        entries.sort(Comparator
                .comparing((TerminalStructureEntry entry) -> !entry.ownerId().equals(viewerId))
                .thenComparing(TerminalStructureEntry::ownerName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing((TerminalStructureEntry entry) -> !entry.loaded())
                .thenComparing(entry -> entry.structureId().toString()));

        return new OpenQuotaTerminalPayload(
                isOperator,
                viewerStatus.owned(),
                viewerStatus.limitInfo().limit(),
                List.copyOf(entries),
                feedbackMessage,
                feedbackError);
    }

    private static Map<UUID, LoadedSubLevelSnapshot> collectLoadedSubLevels(MinecraftServer server) {
        Map<UUID, LoadedSubLevelSnapshot> loaded = new HashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            SubLevelContainer container = SubLevelContainer.getContainer(level);
            if (!(container instanceof ServerSubLevelContainer serverContainer)) {
                continue;
            }
            for (ServerSubLevel subLevel : serverContainer.getAllSubLevels()) {
                if (subLevel.isRemoved()) {
                    continue;
                }
                var position = subLevel.logicalPose().position();
                loaded.put(subLevel.getUniqueId(), new LoadedSubLevelSnapshot(
                        level.dimension(), position.x(), position.y(), position.z()));
            }
        }
        return loaded;
    }

    private static TerminalStructureEntry buildEntry(MinecraftServer server,
                                                     QuotaSavedData data,
                                                     Map<UUID, LoadedSubLevelSnapshot> loadedMap,
                                                     Map<UUID, String> ownerNameCache,
                                                     UUID structureId,
                                                     UUID ownerId) {
        String ownerName = ownerNameCache.computeIfAbsent(ownerId, id -> resolveOwnerName(server, id));
        LoadedSubLevelSnapshot loaded = loadedMap.get(structureId);
        if (loaded != null) {
            data.updateStructureLocation(structureId, loaded.dimension(), loaded.x(), loaded.y(), loaded.z());
            BlockPos pos = BlockPos.containing(loaded.x(), loaded.y(), loaded.z());
            return new TerminalStructureEntry(
                    structureId, ownerId, ownerName,
                    true, loaded.dimension().location().toString(),
                    pos.getX(), pos.getY(), pos.getZ(),
                    true);
        }

        QuotaSavedData.StructureLocation lastKnown = data.getStructureLocation(structureId);
        if (lastKnown != null) {
            BlockPos pos = BlockPos.containing(lastKnown.x(), lastKnown.y(), lastKnown.z());
            return new TerminalStructureEntry(
                    structureId, ownerId, ownerName,
                    true, lastKnown.dimension().toString(),
                    pos.getX(), pos.getY(), pos.getZ(),
                    false);
        }

        return new TerminalStructureEntry(
                structureId, ownerId, ownerName,
                false, "", 0, 0, 0, false);
    }

    private static String resolveOwnerName(MinecraftServer server, UUID ownerId) {
        ServerPlayer online = server.getPlayerList().getPlayer(ownerId);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        GameProfileCache cache = server.getProfileCache();
        if (cache != null) {
            GameProfile profile = cache.get(ownerId).orElse(null);
            if (profile != null && profile.getName() != null && !profile.getName().isBlank()) {
                return profile.getName();
            }
        }
        return ownerId.toString().substring(0, 8);
    }

    private record LoadedSubLevelSnapshot(ResourceKey<Level> dimension, double x, double y, double z) {
    }
}
