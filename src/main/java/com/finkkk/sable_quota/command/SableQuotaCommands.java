package com.finkkk.sable_quota.command;

import com.finkkk.sable_quota.QuotaConfig;
import com.finkkk.sable_quota.SableQuota;
import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.blacklist.PhysicsBlacklist;
import com.finkkk.sable_quota.compat.UnboundCompat;
import com.finkkk.sable_quota.localization.ServerTranslations;
import com.finkkk.sable_quota.quota.QuotaSavedData;
import com.finkkk.sable_quota.quota.QuotaService;
import com.finkkk.sable_quota.quota.StructureDeletionService;
import com.finkkk.sable_quota.quota.StructureLocationService;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 注册并实现 {@code /sablequota} 服务端管理与查询指令。
 *
 * <p>普通玩家可查询自身配额与结构列表（支持点击列表条目复制结构 UUID）；
 * 查询他人、修改上限、强制跨维度删除结构与重载配置均要求权限等级 2。</p>
 */
public final class SableQuotaCommands {

    private static final int STRUCTURES_PER_PAGE = 10;
    private static final int ADMIN_PERMISSION_LEVEL = 2;

    /** 为结构管理指令提供当前已追踪结构的 UUID 自动补全。 */
    private static final SuggestionProvider<CommandSourceStack> SUGGEST_TRACKED_STRUCTURES = (context, builder) ->
            SharedSuggestionProvider.suggest(
                    QuotaSavedData.get(context.getSource().getServer())
                            .getAllTrackedStructureIds()
                            .stream()
                            .map(UUID::toString),
                    builder);

    /** 为 {@code /sablequota blacklist check/add} 提供已注册方块 ID 自动补全。 */
    private static final SuggestionProvider<CommandSourceStack> SUGGEST_BLOCK_IDS = (context, builder) ->
            SharedSuggestionProvider.suggest(
                    BuiltInRegistries.BLOCK.keySet().stream().map(ResourceLocation::toString),
                    builder);

    /** 为 {@code /sablequota blacklist remove} 提供当前配置黑名单条目的自动补全。 */
    private static final SuggestionProvider<CommandSourceStack> SUGGEST_BLACKLIST_ENTRIES = (context, builder) ->
            SharedSuggestionProvider.suggest(QuotaConfig.physicsForbiddenBlocks(), builder);

    /** 为 {@code /sablequota dimension add/check} 提供服务器已加载维度 ID 自动补全。 */
    private static final SuggestionProvider<CommandSourceStack> SUGGEST_SERVER_DIMENSIONS = (context, builder) ->
            SharedSuggestionProvider.suggest(
                    context.getSource().getServer().levelKeys().stream().map(key -> key.location().toString()),
                    builder);

    /** 为 {@code /sablequota dimension remove} 提供当前配置维度列表自动补全。 */
    private static final SuggestionProvider<CommandSourceStack> SUGGEST_RESTRICTED_DIMENSIONS = (context, builder) ->
            SharedSuggestionProvider.suggest(QuotaConfig.restrictedDimensions(), builder);

    private SableQuotaCommands() {
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("sablequota")
                .then(Commands.literal("get")
                        .executes(context -> sendQuota(
                                context.getSource().getPlayerOrException().getGameProfile(), context.getSource()))
                        .then(Commands.argument("player", GameProfileArgument.gameProfile())
                                .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                                .executes(context -> sendQuota(getSingleProfile(context), context.getSource()))))
                .then(Commands.literal("list")
                        .executes(context -> listStructures(
                                context.getSource().getPlayerOrException().getGameProfile(), context.getSource(), 1))
                        .then(Commands.literal("page")
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(context -> listStructures(
                                                context.getSource().getPlayerOrException().getGameProfile(),
                                                context.getSource(),
                                                IntegerArgumentType.getInteger(context, "page")))))
                        .then(Commands.argument("player", GameProfileArgument.gameProfile())
                                .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                                .executes(context -> listStructures(
                                        getSingleProfile(context), context.getSource(), 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(context -> listStructures(
                                                getSingleProfile(context), context.getSource(),
                                                IntegerArgumentType.getInteger(context, "page"))))))
                .then(Commands.literal("set")
                        .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                        .then(Commands.argument("player", GameProfileArgument.gameProfile())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(-1))
                                        .executes(SableQuotaCommands::setQuota))))
                .then(Commands.literal("add")
                        .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                        .then(Commands.argument("player", GameProfileArgument.gameProfile())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                                        .executes(context -> adjustQuota(context, LimitAdjustment.ADD)))))
                .then(Commands.literal("remove")
                        .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                        .then(Commands.argument("player", GameProfileArgument.gameProfile())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                                        .executes(context -> adjustQuota(context, LimitAdjustment.REMOVE)))))
                .then(Commands.literal("reset")
                        .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                        .then(Commands.argument("player", GameProfileArgument.gameProfile())
                                .executes(SableQuotaCommands::resetQuota)))
                .then(Commands.literal("delete")
                        .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                        .then(Commands.argument("structure_id", StringArgumentType.word())
                                .suggests(SUGGEST_TRACKED_STRUCTURES)
                                .executes(SableQuotaCommands::deleteStructure)))
                .then(Commands.literal("untrack")
                        .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                        .then(Commands.argument("structure_id", StringArgumentType.word())
                                .suggests(SUGGEST_TRACKED_STRUCTURES)
                                .executes(context -> untrackStructure(context, false))
                                .then(Commands.literal("force")
                                        .executes(context -> untrackStructure(context, true)))))
                .then(Commands.literal("transfer")
                        .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                        .then(Commands.argument("structure_id", UuidArgument.uuid())
                                .suggests(SUGGEST_TRACKED_STRUCTURES)
                                .then(Commands.argument("player", GameProfileArgument.gameProfile())
                                        .executes(SableQuotaCommands::transferStructure))))
                .then(Commands.literal("blacklist")
                        .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                        .then(Commands.literal("list")
                                .executes(SableQuotaCommands::listPhysicsBlacklist))
                        .then(Commands.literal("check")
                                .executes(SableQuotaCommands::checkHeldOrLookedBlock)
                                .then(Commands.argument("block_id", StringArgumentType.greedyString())
                                        .suggests(SUGGEST_BLOCK_IDS)
                                        .executes(SableQuotaCommands::checkBlockById)))
                        .then(Commands.literal("add")
                                .then(Commands.argument("entry", StringArgumentType.greedyString())
                                        .suggests(SUGGEST_BLOCK_IDS)
                                        .executes(SableQuotaCommands::addBlacklistEntry)))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("entry", StringArgumentType.greedyString())
                                        .suggests(SUGGEST_BLACKLIST_ENTRIES)
                                        .executes(SableQuotaCommands::removeBlacklistEntry))))
                .then(Commands.literal("dimension")
                        .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                        .then(Commands.literal("status")
                                .executes(SableQuotaCommands::dimensionStatus))
                        .then(Commands.literal("list")
                                .executes(SableQuotaCommands::dimensionStatus))
                        .then(Commands.literal("enable")
                                .executes(context -> setDimensionEnabled(context, true)))
                        .then(Commands.literal("disable")
                                .executes(context -> setDimensionEnabled(context, false)))
                        .then(Commands.literal("mode")
                                .then(Commands.literal("blacklist")
                                        .executes(context -> setDimensionMode(context, DimensionPolicy.Mode.BLACKLIST)))
                                .then(Commands.literal("whitelist")
                                        .executes(context -> setDimensionMode(context, DimensionPolicy.Mode.WHITELIST))))
                        .then(Commands.literal("add")
                                .then(Commands.argument("dimension_id", StringArgumentType.greedyString())
                                        .suggests(SUGGEST_SERVER_DIMENSIONS)
                                        .executes(SableQuotaCommands::addRestrictedDimension)))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("dimension_id", StringArgumentType.greedyString())
                                        .suggests(SUGGEST_RESTRICTED_DIMENSIONS)
                                        .executes(SableQuotaCommands::removeRestrictedDimension)))
                        .then(Commands.literal("clear")
                                .executes(SableQuotaCommands::clearRestrictedDimensions))
                        .then(Commands.literal("check")
                                .executes(SableQuotaCommands::checkCurrentDimension)
                                .then(Commands.argument("dimension_id", StringArgumentType.greedyString())
                                        .suggests(SUGGEST_SERVER_DIMENSIONS)
                                        .executes(SableQuotaCommands::checkDimensionById))))
                .then(Commands.literal("reload")
                        .requires(source -> source.hasPermission(ADMIN_PERMISSION_LEVEL))
                        .executes(SableQuotaCommands::reloadConfig)));
    }

    private static GameProfile getSingleProfile(CommandContext<CommandSourceStack> context)
            throws CommandSyntaxException {
        Collection<GameProfile> profiles = GameProfileArgument.getGameProfiles(context, "player");
        if (profiles.size() != 1) {
            throw new SimpleCommandExceptionType(ServerTranslations.text(
                    context.getSource(), "command.sable_quota.single_player_required")).create();
        }
        return profiles.iterator().next();
    }

    private static int sendQuota(GameProfile target, CommandSourceStack source) {
        QuotaService.QuotaStatus status = QuotaService.getStatus(source.getServer(), target);
        QuotaService.LimitInfo limitInfo = status.limitInfo();
        Component limitSource = ServerTranslations.text(source, switch (limitInfo.source()) {
            case PLAYER_OVERRIDE -> "command.sable_quota.source.player_override";
            case OPERATOR_DEFAULT -> "command.sable_quota.source.operator_default";
            case PLAYER_DEFAULT -> "command.sable_quota.source.player_default";
        });
        Component targetName = profileDisplayName(target);

        source.sendSuccess(() -> limitInfo.limit() < 0
                ? ServerTranslations.text(source, "command.sable_quota.get_unlimited",
                        targetName, status.owned(), limitSource)
                : ServerTranslations.text(source, "command.sable_quota.get",
                        targetName, status.owned(), limitInfo.limit(), limitSource), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int setQuota(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        GameProfile target = getSingleProfile(context);
        int amount = IntegerArgumentType.getInteger(context, "amount");
        MinecraftServer server = context.getSource().getServer();
        QuotaService.setPlayerLimit(server, target.getId(), amount);

        int owned = QuotaService.getOwnedCount(server, target.getId());
        Component targetName = profileDisplayName(target);
        context.getSource().sendSuccess(() -> amount < 0
                ? ServerTranslations.text(context.getSource(),
                        "command.sable_quota.set_unlimited", targetName, owned)
                : ServerTranslations.text(context.getSource(),
                        "command.sable_quota.set", targetName, amount, owned), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int resetQuota(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        GameProfile target = getSingleProfile(context);
        MinecraftServer server = context.getSource().getServer();
        boolean removed = QuotaService.resetPlayerLimit(server, target.getId());
        QuotaService.LimitInfo effectiveLimit = QuotaService.getLimitInfo(server, target);
        Component targetName = profileDisplayName(target);

        context.getSource().sendSuccess(() -> ServerTranslations.text(context.getSource(),
                removed ? "command.sable_quota.reset" : "command.sable_quota.reset_no_override",
                targetName, QuotaService.formatLimit(effectiveLimit.limit())), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int adjustQuota(CommandContext<CommandSourceStack> context, LimitAdjustment adjustment)
            throws CommandSyntaxException {
        GameProfile target = getSingleProfile(context);
        int amount = IntegerArgumentType.getInteger(context, "amount");
        MinecraftServer server = context.getSource().getServer();
        int currentLimit = QuotaService.getLimitInfo(server, target).limit();
        Component targetName = profileDisplayName(target);

        if (currentLimit < 0) {
            context.getSource().sendFailure(ServerTranslations.text(context.getSource(),
                    "command.sable_quota.adjust_unlimited", targetName));
            return 0;
        }

        // 使用 long 计算后再裁剪至 [0, Integer.MAX_VALUE]，防止大数值加减发生整型溢出。
        long adjustedLimit = (long) currentLimit + (long) adjustment.direction() * amount;
        int newLimit = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, adjustedLimit));
        QuotaService.setPlayerLimit(server, target.getId(), newLimit);

        context.getSource().sendSuccess(() -> ServerTranslations.text(context.getSource(),
                adjustment.translationKey(),
                targetName, currentLimit, newLimit), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int listStructures(GameProfile target, CommandSourceStack source, int page) {
        MinecraftServer server = source.getServer();
        List<UUID> structureIds = StructureLocationService.getOwnedStructureIds(server, target.getId());
        Component targetName = profileDisplayName(target);

        if (structureIds.isEmpty()) {
            source.sendSuccess(() -> ServerTranslations.text(source,
                    "command.sable_quota.list_empty", targetName), false);
            return Command.SINGLE_SUCCESS;
        }

        int pageCount = (structureIds.size() + STRUCTURES_PER_PAGE - 1) / STRUCTURES_PER_PAGE;
        if (page > pageCount) {
            source.sendFailure(ServerTranslations.text(source,
                    "command.sable_quota.list_invalid_page", page, pageCount));
            return 0;
        }

        int fromIndex = (page - 1) * STRUCTURES_PER_PAGE;
        int toIndex = Math.min(fromIndex + STRUCTURES_PER_PAGE, structureIds.size());
        List<UUID> pageStructures = structureIds.subList(fromIndex, toIndex);
        source.sendSuccess(() -> ServerTranslations.text(source,
                "command.sable_quota.list_header", targetName, structureIds.size(), page, pageCount), false);
        for (UUID structureId : pageStructures) {
            var located = StructureLocationService.locate(server, structureId);
            if (located.isEmpty()) {
                MutableComponent unknownLine = withCopyUuidStyle(
                        source,
                        ServerTranslations.text(source, "command.sable_quota.list_unknown", structureId.toString()),
                        structureId);
                source.sendSuccess(() -> unknownLine, false);
                continue;
            }
            sendStructureLocation(source, located.orElseThrow());
        }
        return pageStructures.size();
    }

    private static void sendStructureLocation(CommandSourceStack source,
                                              StructureLocationService.LocatedStructure structure) {
        String translationKey = structure.loaded()
                ? "command.sable_quota.list_loaded"
                : "command.sable_quota.list_unloaded";
        var blockPos = structure.blockPos();
        MutableComponent line = withCopyUuidStyle(
                source,
                ServerTranslations.text(source, translationKey,
                        structure.structureId().toString(), structure.dimension().toString(),
                        blockPos.getX(), blockPos.getY(), blockPos.getZ()),
                structure.structureId());
        source.sendSuccess(() -> line, false);
    }

    /** 为列表条目附加原版点击复制 UUID 与悬浮提示，方便管理员执行删除指令（无需客户端模组）。 */
    private static MutableComponent withCopyUuidStyle(CommandSourceStack source,
                                                      MutableComponent component,
                                                      UUID structureId) {
        Component hoverTip = ServerTranslations.text(source, "command.sable_quota.list_copy_uuid");
        return component.withStyle(style -> style
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, structureId.toString()))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hoverTip)));
    }

    private static int reloadConfig(CommandContext<CommandSourceStack> context) {
        try {
            QuotaConfig.reloadFromDisk();
            context.getSource().sendSuccess(() -> ServerTranslations.text(context.getSource(),
                    "command.sable_quota.reload_success",
                    QuotaService.formatLimit(QuotaConfig.defaultPlayerLimit()),
                    QuotaService.formatLimit(QuotaConfig.defaultOperatorLimit())), true);
            return Command.SINGLE_SUCCESS;
        } catch (Exception exception) {
            SableQuota.LOGGER.warn("Failed to reload Sable Quota config", exception);
            context.getSource().sendFailure(ServerTranslations.text(context.getSource(),
                    "command.sable_quota.reload_failed", safeMessage(exception)));
            return 0;
        }
    }

    private static int deleteStructure(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String input = StringArgumentType.getString(context, "structure_id");
        UUID structureId;
        try {
            structureId = UUID.fromString(input);
        } catch (IllegalArgumentException exception) {
            source.sendFailure(ServerTranslations.text(source,
                    "command.sable_quota.delete_invalid_uuid", input));
            return 0;
        }

        try {
            StructureDeletionService.DeleteResult result =
                    StructureDeletionService.delete(source.getServer(), structureId);
            return switch (result.status()) {
                case DELETED -> {
                    source.sendSuccess(() -> ServerTranslations.text(source,
                            result.initiallyLoaded()
                                    ? "command.sable_quota.delete_success_loaded"
                                    : "command.sable_quota.delete_success_unloaded",
                            structureId.toString(), result.dimension().toString()), true);
                    yield Command.SINGLE_SUCCESS;
                }
                case NOT_FOUND -> {
                    source.sendFailure(ServerTranslations.text(source,
                            "command.sable_quota.delete_not_found", structureId.toString()));
                    yield 0;
                }
                case LOAD_FAILED -> {
                    source.sendFailure(ServerTranslations.text(source,
                            "command.sable_quota.delete_load_failed",
                            structureId.toString(), result.dimension().toString()));
                    yield 0;
                }
            };
        } catch (RuntimeException exception) {
            SableQuota.LOGGER.error("Failed to delete Sable structure {}", structureId, exception);
            source.sendFailure(ServerTranslations.text(source,
                    "command.sable_quota.delete_failed", structureId.toString(), safeMessage(exception)));
            return 0;
        }
    }

    private static int transferStructure(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        UUID structureId = UuidArgument.getUuid(context, "structure_id");
        GameProfile target = getSingleProfile(context);
        Component targetName = profileDisplayName(target);
        MinecraftServer server = source.getServer();
        QuotaSavedData data = QuotaSavedData.get(server);
        UUID originalOwnerId = data.getStructureOwner(structureId);
        if (originalOwnerId == null) {
            source.sendFailure(ServerTranslations.text(source,
                    "command.sable_quota.transfer_not_tracked", structureId.toString()));
            return 0;
        }
        if (originalOwnerId.equals(target.getId())) {
            source.sendFailure(ServerTranslations.text(source,
                    "command.sable_quota.transfer_same_owner", targetName, structureId.toString()));
            return 0;
        }
        if (!QuotaService.hasCapacity(server, target.getId())) {
            source.sendFailure(ServerTranslations.text(source,
                    "command.sable_quota.transfer_no_capacity", targetName));
            return 0;
        }

        data.transferStructure(structureId, target.getId());
        server.overworld().getDataStorage().save();
        SableQuota.LOGGER.info("Transferred Sable structure quota record {} from {} to {}",
                structureId, originalOwnerId, target.getId());
        source.sendSuccess(() -> ServerTranslations.text(source,
                "command.sable_quota.transfer_success", structureId.toString(), targetName), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int untrackStructure(CommandContext<CommandSourceStack> context, boolean force) {
        CommandSourceStack source = context.getSource();
        String input = StringArgumentType.getString(context, "structure_id");
        UUID structureId;
        try {
            structureId = UUID.fromString(input);
        } catch (IllegalArgumentException exception) {
            source.sendFailure(ServerTranslations.text(source,
                    "command.sable_quota.delete_invalid_uuid", input));
            return 0;
        }

        StructureDeletionService.UntrackResult result = force
                ? StructureDeletionService.untrackQuotaRecord(source.getServer(), structureId)
                : StructureDeletionService.untrackOrphan(source.getServer(), structureId);
        return switch (result.status()) {
            case UNTRACKED -> {
                source.sendSuccess(() -> ServerTranslations.text(source,
                        force ? "command.sable_quota.untrack_force_success" : "command.sable_quota.untrack_success",
                        structureId.toString()), true);
                yield Command.SINGLE_SUCCESS;
            }
            case NOT_TRACKED -> {
                source.sendFailure(ServerTranslations.text(source,
                        "command.sable_quota.untrack_not_tracked", structureId.toString()));
                yield 0;
            }
            case STILL_LOADED -> {
                source.sendFailure(ServerTranslations.text(source,
                        "command.sable_quota.untrack_still_loaded",
                        structureId.toString(), result.loadedDimension().toString()));
                yield 0;
            }
        };
    }

    private static int listPhysicsBlacklist(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        boolean enabled = QuotaConfig.enablePhysicsBlockBlacklist();
        int tagCount = PhysicsBlacklist.countPrimaryTagBlocks();
        List<String> customEntries = QuotaConfig.physicsForbiddenBlocks();
        String statusKey = enabled
                ? "command.sable_quota.blacklist.status_enabled"
                : "command.sable_quota.blacklist.status_disabled";

        source.sendSuccess(() -> ServerTranslations.text(
                source,
                "command.sable_quota.blacklist.list_header",
                ServerTranslations.text(source, statusKey),
                tagCount,
                customEntries.size()), false);

        if (UnboundCompat.isModLoaded()) {
            String unboundStatusKey = QuotaConfig.enableUnboundAutoBlacklist()
                    ? "command.sable_quota.blacklist.status_enabled"
                    : "command.sable_quota.blacklist.status_disabled";
            int unboundCount = PhysicsBlacklist.countUnboundAutoBlocks();
            source.sendSuccess(() -> ServerTranslations.text(
                    source,
                    "command.sable_quota.blacklist.list_unbound_compat",
                    ServerTranslations.text(source, unboundStatusKey),
                    unboundCount), false);
        }

        if (customEntries.isEmpty()) {
            source.sendSuccess(() -> ServerTranslations.text(
                    source, "command.sable_quota.blacklist.list_custom_empty"), false);
        } else {
            source.sendSuccess(() -> ServerTranslations.text(
                    source,
                    "command.sable_quota.blacklist.list_custom_entries",
                    String.join(", ", customEntries)), false);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int checkHeldOrLookedBlock(CommandContext<CommandSourceStack> context)
            throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = source.getPlayerOrException();

        ItemStack held = player.getMainHandItem();
        if (!held.isEmpty() && held.getItem() instanceof BlockItem blockItem) {
            return reportBlacklistCheck(source, blockItem.getBlock().defaultBlockState());
        }

        HitResult hit = player.pick(8.0D, 0.0F, false);
        if (hit instanceof BlockHitResult blockHit && hit.getType() == HitResult.Type.BLOCK) {
            BlockState lookedState = player.level().getBlockState(blockHit.getBlockPos());
            if (!lookedState.isAir()) {
                return reportBlacklistCheck(source, lookedState);
            }
        }

        source.sendFailure(ServerTranslations.text(source, "command.sable_quota.blacklist.check_no_target"));
        return 0;
    }

    private static int checkBlockById(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String rawId = StringArgumentType.getString(context, "block_id").trim();
        ResourceLocation blockId = ResourceLocation.tryParse(rawId);
        if (blockId == null) {
            source.sendFailure(ServerTranslations.text(source, "command.sable_quota.blacklist.invalid_entry", rawId));
            return 0;
        }
        Optional<Block> block = BuiltInRegistries.BLOCK.getOptional(blockId);
        if (block.isEmpty()) {
            source.sendFailure(ServerTranslations.text(
                    source, "command.sable_quota.blacklist.unknown_block", blockId.toString()));
            return 0;
        }
        return reportBlacklistCheck(source, block.orElseThrow().defaultBlockState());
    }

    private static int reportBlacklistCheck(CommandSourceStack source, BlockState state) {
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        PhysicsBlacklist.InspectionResult inspection = PhysicsBlacklist.inspect(state);
        if (!inspection.matched()) {
            source.sendSuccess(() -> ServerTranslations.text(
                    source, "command.sable_quota.blacklist.check_allowed", blockId.toString()), false);
            return Command.SINGLE_SUCCESS;
        }

        String key = QuotaConfig.enablePhysicsBlockBlacklist()
                ? "command.sable_quota.blacklist.check_forbidden"
                : "command.sable_quota.blacklist.check_forbidden_disabled";
        source.sendSuccess(() -> ServerTranslations.text(
                source, key, blockId.toString(), String.join(", ", inspection.sources())), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int addBlacklistEntry(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String rawEntry = StringArgumentType.getString(context, "entry");
        String normalized = PhysicsBlacklist.normalizeEntry(rawEntry);
        if (normalized == null) {
            source.sendFailure(ServerTranslations.text(
                    source, "command.sable_quota.blacklist.invalid_entry", rawEntry));
            return 0;
        }

        boolean added = QuotaConfig.addPhysicsForbiddenEntry(normalized);
        if (!added) {
            source.sendFailure(ServerTranslations.text(
                    source, "command.sable_quota.blacklist.already_exists", normalized));
            return 0;
        }

        source.sendSuccess(() -> ServerTranslations.text(
                source, "command.sable_quota.blacklist.added", normalized), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int removeBlacklistEntry(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String rawEntry = StringArgumentType.getString(context, "entry");
        String normalized = PhysicsBlacklist.normalizeEntry(rawEntry);
        String lookup = normalized != null ? normalized : rawEntry.trim();

        boolean removed = QuotaConfig.removePhysicsForbiddenEntry(lookup);
        if (!removed) {
            source.sendFailure(ServerTranslations.text(
                    source, "command.sable_quota.blacklist.not_found", lookup));
            return 0;
        }

        source.sendSuccess(() -> ServerTranslations.text(
                source, "command.sable_quota.blacklist.removed", lookup), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int dimensionStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String enabledKey = QuotaConfig.enableDimensionRestriction()
                ? "command.sable_quota.blacklist.status_enabled"
                : "command.sable_quota.blacklist.status_disabled";
        String modeKey = QuotaConfig.dimensionRestrictionMode() == DimensionPolicy.Mode.BLACKLIST
                ? "command.sable_quota.dimension.mode_blacklist"
                : "command.sable_quota.dimension.mode_whitelist";
        String opBypassKey = QuotaConfig.allowOpBypassDimension()
                ? "command.sable_quota.blacklist.status_enabled"
                : "command.sable_quota.blacklist.status_disabled";
        List<String> dims = QuotaConfig.restrictedDimensions();

        source.sendSuccess(() -> ServerTranslations.text(
                source,
                "command.sable_quota.dimension.status_header",
                ServerTranslations.text(source, enabledKey),
                ServerTranslations.text(source, modeKey),
                ServerTranslations.text(source, opBypassKey),
                dims.size()), false);

        if (dims.isEmpty()) {
            source.sendSuccess(() -> ServerTranslations.text(
                    source, "command.sable_quota.dimension.list_empty"), false);
        } else {
            source.sendSuccess(() -> ServerTranslations.text(
                    source, "command.sable_quota.dimension.list_entries", String.join(", ", dims)), false);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int setDimensionEnabled(CommandContext<CommandSourceStack> context, boolean enabled) {
        CommandSourceStack source = context.getSource();
        QuotaConfig.setDimensionRestrictionEnabled(enabled);
        String modeKey = QuotaConfig.dimensionRestrictionMode() == DimensionPolicy.Mode.BLACKLIST
                ? "command.sable_quota.dimension.mode_blacklist"
                : "command.sable_quota.dimension.mode_whitelist";
        source.sendSuccess(() -> ServerTranslations.text(
                source,
                enabled ? "command.sable_quota.dimension.enabled" : "command.sable_quota.dimension.disabled",
                ServerTranslations.text(source, modeKey)), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int setDimensionMode(CommandContext<CommandSourceStack> context, DimensionPolicy.Mode mode) {
        CommandSourceStack source = context.getSource();
        QuotaConfig.setDimensionRestrictionMode(mode);
        String modeKey = mode == DimensionPolicy.Mode.BLACKLIST
                ? "command.sable_quota.dimension.mode_blacklist"
                : "command.sable_quota.dimension.mode_whitelist";
        source.sendSuccess(() -> ServerTranslations.text(
                source,
                "command.sable_quota.dimension.mode_set",
                ServerTranslations.text(source, modeKey)), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int addRestrictedDimension(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String raw = StringArgumentType.getString(context, "dimension_id");
        String normalized = DimensionPolicy.normalizeDimensionId(raw);
        if (normalized == null) {
            source.sendFailure(ServerTranslations.text(source, "command.sable_quota.dimension.invalid_id", raw));
            return 0;
        }
        if (!QuotaConfig.addRestrictedDimension(normalized)) {
            source.sendFailure(ServerTranslations.text(
                    source, "command.sable_quota.dimension.already_exists", normalized));
            return 0;
        }
        source.sendSuccess(() -> ServerTranslations.text(
                source, "command.sable_quota.dimension.added", normalized), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int removeRestrictedDimension(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String raw = StringArgumentType.getString(context, "dimension_id");
        String normalized = DimensionPolicy.normalizeDimensionId(raw);
        String lookup = normalized != null ? normalized : raw.trim();
        if (!QuotaConfig.removeRestrictedDimension(lookup)) {
            source.sendFailure(ServerTranslations.text(source, "command.sable_quota.dimension.not_found", lookup));
            return 0;
        }
        source.sendSuccess(() -> ServerTranslations.text(
                source, "command.sable_quota.dimension.removed", lookup), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int clearRestrictedDimensions(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        int removed = QuotaConfig.clearRestrictedDimensions();
        source.sendSuccess(() -> ServerTranslations.text(
                source, "command.sable_quota.dimension.cleared", removed), true);
        return Command.SINGLE_SUCCESS;
    }

    private static int checkCurrentDimension(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        return reportDimensionCheck(source, source.getLevel().dimension().location());
    }

    private static int checkDimensionById(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String raw = StringArgumentType.getString(context, "dimension_id").trim();
        ResourceLocation dimId = ResourceLocation.tryParse(raw);
        if (dimId == null) {
            source.sendFailure(ServerTranslations.text(source, "command.sable_quota.dimension.invalid_id", raw));
            return 0;
        }
        return reportDimensionCheck(source, dimId);
    }

    private static int reportDimensionCheck(CommandSourceStack source, ResourceLocation dimId) {
        if (!QuotaConfig.enableDimensionRestriction()) {
            source.sendSuccess(() -> ServerTranslations.text(
                    source, "command.sable_quota.dimension.check_disabled", dimId.toString()), false);
            return Command.SINGLE_SUCCESS;
        }
        boolean blocked = DimensionPolicy.isDimensionBlockedByPolicy(dimId);
        String modeKey = QuotaConfig.dimensionRestrictionMode() == DimensionPolicy.Mode.BLACKLIST
                ? "command.sable_quota.dimension.mode_blacklist"
                : "command.sable_quota.dimension.mode_whitelist";
        source.sendSuccess(() -> ServerTranslations.text(
                source,
                blocked ? "command.sable_quota.dimension.check_blocked" : "command.sable_quota.dimension.check_allowed",
                dimId.toString(),
                ServerTranslations.text(source, modeKey)), false);
        return Command.SINGLE_SUCCESS;
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }

    private static Component profileDisplayName(GameProfile profile) {
        String name = profile.getName();
        return Component.literal(name == null || name.isBlank() ? profile.getId().toString() : name);
    }

    /** 用方向值统一增减逻辑，避免两套边界与溢出处理产生差异。 */
    private enum LimitAdjustment {
        ADD(1, "command.sable_quota.add"),
        REMOVE(-1, "command.sable_quota.remove");

        private final int direction;
        private final String translationKey;

        LimitAdjustment(int direction, String translationKey) {
            this.direction = direction;
            this.translationKey = translationKey;
        }

        private int direction() {
            return direction;
        }

        private String translationKey() {
            return translationKey;
        }
    }
}
