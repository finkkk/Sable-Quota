package com.finkkk.sable_quota.quota;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.localization.QuotaFeedback;
import com.mojang.brigadier.context.CommandContextBuilder;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.CommandEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 拦截并纳管由玩家执行的 {@code /sable} 物理结构创建指令。
 *
 * <p>基于 Brigadier 解析后的 {@link CommandContextBuilder} 节点链提取实际执行的字面量命令，
 * 能够穿透 {@code /execute ... run sable ...} 等嵌套包装指令，避免仅靠字符串前缀匹配被绕过。</p>
 */
public final class SableCommandGuard {

    private static final String SABLE_ROOT = "sable";
    private static final String PHOTOMANCY_BLUEPRINT_ROOT = "sableblueprint";
    private static final String SUBCOMMAND_SPAWN = "spawn";
    private static final String SUBCOMMAND_ASSEMBLE = "assemble";
    private static final String SUBCOMMAND_LOAD = "load";
    private static final String ASSEMBLE_SHATTER = "shatter";
    /** Sable 中保证单次最多创建 1 个 Sub-Level 的装配子指令。 */
    private static final Set<String> SINGLE_STRUCTURE_ASSEMBLE_COMMANDS =
            Set.of("area", "connected", "sphere", "cube");

    private SableCommandGuard() {
    }

    /**
     * 在指令实际执行前校验额度并建立玩家归属上下文；
     * 一次可生成任意数量结构的调试指令（如 {@code spawn}、{@code assemble shatter}）无法安全预留名额，直接禁止玩家执行。
     */
    public static void onCommand(CommandEvent event) {
        CommandContextBuilder<CommandSourceStack> context = deepestContext(event.getParseResults().getContext());
        if (!(context.getSource().getEntity() instanceof ServerPlayer player)) {
            return;
        }

        List<String> literals = extractLeadingLiterals(context);
        if (literals.size() < 2) {
            return;
        }

        String root = literals.get(0);
        String action = literals.get(1);

        // 兼容可选模组 Sable Photomancy 的 /sableblueprint load 指令：先校验维度策略再建立玩家上下文，
        // 具体多结构名额由 PhotomancyBlueprintPlacerMixin 按蓝图实际 Sub-Level 数量精确校验。
        if (PHOTOMANCY_BLUEPRINT_ROOT.equals(root)) {
            if (SUBCOMMAND_LOAD.equals(action)) {
                ServerLevel targetLevel = context.getSource().getLevel();
                if (!DimensionPolicy.isAssemblyAllowed(targetLevel, player.getUUID())) {
                    event.setCanceled(true);
                    DimensionPolicy.notifyDimensionBlocked(player, targetLevel.dimension().location());
                    return;
                }
                QuotaCreationContext.begin(player.getUUID());
            }
            return;
        }

        if (!SABLE_ROOT.equals(root)) {
            return;
        }

        String target = literals.size() >= 3 ? literals.get(2) : null;

        boolean createsMultipleStructures = SUBCOMMAND_SPAWN.equals(action)
                || (SUBCOMMAND_ASSEMBLE.equals(action) && ASSEMBLE_SHATTER.equals(target));
        if (createsMultipleStructures) {
            event.setCanceled(true);
            QuotaFeedback.sendCommandCreationBlocked(player);
            return;
        }

        if (SUBCOMMAND_ASSEMBLE.equals(action)
                && target != null
                && SINGLE_STRUCTURE_ASSEMBLE_COMMANDS.contains(target)) {
            ServerLevel targetLevel = context.getSource().getLevel();
            if (!DimensionPolicy.isAssemblyAllowed(targetLevel, player.getUUID())) {
                event.setCanceled(true);
                DimensionPolicy.notifyDimensionBlocked(player, targetLevel.dimension().location());
                return;
            }
            if (!QuotaService.tryBeginCreation(player)) {
                event.setCanceled(true);
                QuotaFeedback.sendCreationBlocked(player);
            }
        }
    }

    /** 沿着 {@code /execute ... run} 等重定向子上下文下钻到最终执行的命令节点上下文。 */
    private static CommandContextBuilder<CommandSourceStack> deepestContext(
            CommandContextBuilder<CommandSourceStack> root) {
        CommandContextBuilder<CommandSourceStack> current = root;
        while (current.getChild() != null) {
            current = current.getChild();
        }
        return current;
    }

    /** 提取当前最终命令上下文中连续的字面量节点名（小写），最多取前 3 层即可区分所有 Sable 装配/生成指令。 */
    private static List<String> extractLeadingLiterals(CommandContextBuilder<CommandSourceStack> context) {
        List<String> literals = new ArrayList<>(3);
        for (ParsedCommandNode<CommandSourceStack> parsedNode : context.getNodes()) {
            if (!(parsedNode.getNode() instanceof LiteralCommandNode<CommandSourceStack> literal)) {
                break;
            }
            literals.add(literal.getLiteral().toLowerCase(Locale.ROOT));
            if (literals.size() == 3) {
                break;
            }
        }
        return literals;
    }
}
