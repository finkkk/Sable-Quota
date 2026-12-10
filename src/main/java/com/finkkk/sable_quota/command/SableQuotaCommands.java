package com.finkkk.sable_quota.command;

import com.finkkk.sable_quota.QuotaConfig;
import com.finkkk.sable_quota.SableQuota;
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
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Collection;
import java.util.List;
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

    /** 为 {@code /sablequota delete <structure_id>} 提供当前已追踪结构的 UUID 自动补全。 */
    private static final SuggestionProvider<CommandSourceStack> SUGGEST_TRACKED_STRUCTURES = (context, builder) ->
            SharedSuggestionProvider.suggest(
                    QuotaSavedData.get(context.getSource().getServer())
                            .getAllTrackedStructureIds()
                            .stream()
                            .map(UUID::toString),
                    builder);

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
