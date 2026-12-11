package com.finkkk.sable_quota.compat;

import com.finkkk.sable_quota.SableQuota;
import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.localization.QuotaFeedback;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.finkkk.sable_quota.quota.QuotaService;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 可选模组 Create Simulated（1.3.x / Create Aeronautics 1.3.3 内置版）的运行时兼容逻辑。
 *
 * <p>本类不直接引用任何 {@code dev.simulated_team.simulated} 类型，确保未安装 Simulated 或 Aeronautics 时
 * 模组依然可以零报错加载运行。</p>
 */
public final class SimulatedCompatHandler {

    private static final ResourceLocation SIMULATED_SWIVEL_BEARING =
            ResourceLocation.fromNamespaceAndPath("simulated", "swivel_bearing");
    private static final String ASSEMBLED_PROPERTY = "assembled";

    /**
     * 缓存 Veil {@code ServerPacketContext#player()} 反射句柄，避免每次点击物理装配器都重复查找方法。
     */
    private static final ClassValue<Optional<Method>> PACKET_PLAYER_ACCESSORS = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            try {
                return Optional.of(type.getMethod("player"));
            } catch (NoSuchMethodException exception) {
                SableQuota.LOGGER.warn("Simulated packet context {} has no player() accessor", type.getName());
                return Optional.empty();
            }
        }
    };
    private static final AtomicBoolean PACKET_ACCESSOR_ERROR_LOGGED = new AtomicBoolean();

    private SimulatedCompatHandler() {
    }

    /**
     * 监听玩家空手右键旋转轴承（{@code simulated:swivel_bearing}）的交互事件。
     *
     * <p>与 Simulated 1.3.3 {@code SwivelBearingBlock#useItemOn} 保持完全一致的前置条件：
     * 仅在方块交互未被其他模组拒绝、玩家允许建造（{@code mayBuild}）、未潜行且当前手为空、
     * 轴承尚未装配（{@code assembled == false}）时才执行额度校验并记录待装配发起者。</p>
     */
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getUseBlock().isFalse()
                || !(event.getLevel() instanceof ServerLevel level)
                || !(event.getEntity() instanceof ServerPlayer player)
                || !event.getItemStack().isEmpty()
                || !player.mayBuild()
                || player.isShiftKeyDown()) {
            return;
        }

        BlockState state = level.getBlockState(event.getPos());
        if (!BuiltInRegistries.BLOCK.getKey(state.getBlock()).equals(SIMULATED_SWIVEL_BEARING)
                || getBooleanProperty(state, ASSEMBLED_PROPERTY)) {
            return;
        }

        if (!DimensionPolicy.isAssemblyAllowed(level, player.getUUID())) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
            DimensionPolicy.notifyDimensionBlocked(player, level.dimension().location());
            return;
        }

        if (!QuotaService.hasCapacity(player)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
            QuotaFeedback.sendCreationBlocked(player);
            return;
        }

        QuotaCreationContext.rememberSwivelBearing(level, event.getPos(), player.getUUID());
    }

    /**
     * 通过反射从 Simulated / Veil 服务端网络包上下文中提取发送者 {@link ServerPlayer}。
     */
    public static ServerPlayer resolvePacketPlayer(Object context) {
        if (context == null) {
            return null;
        }
        Optional<Method> accessor = PACKET_PLAYER_ACCESSORS.get(context.getClass());
        if (accessor.isEmpty()) {
            return null;
        }
        try {
            Object player = accessor.orElseThrow().invoke(context);
            return player instanceof ServerPlayer serverPlayer ? serverPlayer : null;
        } catch (IllegalAccessException | InvocationTargetException exception) {
            if (PACKET_ACCESSOR_ERROR_LOGGED.compareAndSet(false, true)) {
                SableQuota.LOGGER.warn("Unable to identify the player making a Simulated assembly request", exception);
            }
            return null;
        }
    }

    private static boolean getBooleanProperty(BlockState state, String name) {
        for (Property<?> property : state.getProperties()) {
            if (property.getName().equals(name) && state.getValue(property) instanceof Boolean value) {
                return value;
            }
        }
        return false;
    }
}
