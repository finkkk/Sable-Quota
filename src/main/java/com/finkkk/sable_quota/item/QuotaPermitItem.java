package com.finkkk.sable_quota.item;

import com.finkkk.sable_quota.QuotaConfig;
import com.finkkk.sable_quota.quota.QuotaService;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * 物理结构扩容许可物品（{@code sable_quota:quota_permit}）：
 * 玩家右键使用后将个人物理结构上限永久 +1，但不会超过服务端配置的扩容最大上限
 * （{@code quota.maxExpandableStructuresPerPlayer}，默认 {@code 5}）。
 */
public final class QuotaPermitItem extends Item {

    /** 使用冷却（10 Tick = 0.5 秒），防止误双击连续消耗多张许可。 */
    private static final int USE_COOLDOWN_TICKS = 10;

    public QuotaPermitItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            return InteractionResultHolder.success(stack);
        }
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResultHolder.pass(stack);
        }

        int currentLimit = QuotaService.getLimit(serverPlayer);
        if (currentLimit < 0) {
            serverPlayer.displayClientMessage(
                    Component.translatable("message.sable_quota.permit_unlimited")
                            .withStyle(ChatFormatting.YELLOW),
                    true);
            return InteractionResultHolder.fail(stack);
        }

        int maxExpandable = QuotaConfig.maxExpandablePlayerLimit();
        if (maxExpandable == 0) {
            serverPlayer.displayClientMessage(
                    Component.translatable("message.sable_quota.permit_disabled")
                            .withStyle(ChatFormatting.RED),
                    true);
            return InteractionResultHolder.fail(stack);
        }

        if ((maxExpandable > 0 && currentLimit >= maxExpandable) || currentLimit == Integer.MAX_VALUE) {
            serverPlayer.displayClientMessage(
                    Component.translatable(
                            "message.sable_quota.permit_max_reached",
                            currentLimit,
                            maxExpandable > 0 ? maxExpandable : currentLimit)
                            .withStyle(ChatFormatting.RED),
                    true);
            return InteractionResultHolder.fail(stack);
        }

        int newLimit = currentLimit + 1;
        QuotaService.setPlayerLimit(serverPlayer.getServer(), serverPlayer.getUUID(), newLimit);
        stack.consume(1, serverPlayer);
        serverPlayer.getCooldowns().addCooldown(this, USE_COOLDOWN_TICKS);

        level.playSound(
                null,
                serverPlayer.getX(),
                serverPlayer.getY(),
                serverPlayer.getZ(),
                SoundEvents.PLAYER_LEVELUP,
                SoundSource.PLAYERS,
                0.7F,
                1.25F);

        int owned = QuotaService.getOwnedCount(serverPlayer.getServer(), serverPlayer.getUUID());
        Component successMessage = maxExpandable < 0
                ? Component.translatable("message.sable_quota.permit_used_unlimited_cap", newLimit, owned, newLimit)
                : Component.translatable("message.sable_quota.permit_used", newLimit, owned, newLimit, maxExpandable);
        serverPlayer.displayClientMessage(successMessage.copy().withStyle(ChatFormatting.GREEN), true);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                List<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        tooltipComponents.add(Component.translatable("tooltip.sable_quota.quota_permit.desc")
                .withStyle(ChatFormatting.GRAY));
        tooltipComponents.add(Component.translatable("tooltip.sable_quota.quota_permit.cap_hint")
                .withStyle(ChatFormatting.GOLD));
    }
}
