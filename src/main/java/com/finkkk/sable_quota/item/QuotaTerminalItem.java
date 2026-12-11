package com.finkkk.sable_quota.item;

import com.finkkk.sable_quota.network.QuotaNetwork;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * 物理结构终端物品：右键打开可视化物理结构管理界面。
 *
 * <p>普通玩家打开后可查看自己创建的全部物理结构、加载状态与坐标；
 * 具备 OP 权限（权限等级 2 及以上）的玩家打开后可查看全服所有玩家的物理结构，
 * 并通过内置远程删除机制跨维度彻底删除已加载或未加载的物理结构。</p>
 */
public final class QuotaTerminalItem extends Item {

    public QuotaTerminalItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer) {
            // 由服务端权威收集最新结构快照并下发打开界面数据包，避免客户端越权或拿到过期数据。
            QuotaNetwork.sendOpenTerminal(serverPlayer, "", false);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                List<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        tooltipComponents.add(Component.translatable("tooltip.sable_quota.quota_terminal.desc")
                .withStyle(ChatFormatting.GRAY));
        tooltipComponents.add(Component.translatable("tooltip.sable_quota.quota_terminal.op_desc")
                .withStyle(ChatFormatting.DARK_AQUA));
    }
}
