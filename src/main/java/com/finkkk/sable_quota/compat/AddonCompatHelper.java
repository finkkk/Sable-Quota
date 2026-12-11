package com.finkkk.sable_quota.compat;

import com.finkkk.sable_quota.SableQuota;
import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.localization.QuotaFeedback;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.finkkk.sable_quota.quota.QuotaService;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 第三方 Sable 附属模组（Let It Walk、Sable Photomancy、Simulated Coasters、
 * Create Aeronautics Toolgun）的可选运行时兼容辅助工具。
 *
 * <p>本类不直接导入任何第三方附属模组类，所有辅助查询均通过缓存反射或注册表 ID 完成，
 * 确保任意一个或全部附属模组未安装时都不会产生类加载错误。</p>
 */
public final class AddonCompatHelper {

    private static final ResourceLocation PHOTOMANCY_BLUEPRINT_CANNON =
            ResourceLocation.fromNamespaceAndPath("sable_schematic_api", "blueprint_cannon");
    private static final ResourceLocation PHOTOMANCY_PROJECTOR =
            ResourceLocation.fromNamespaceAndPath("sable_schematic_api", "projector");

    private static final ClassValue<Optional<Method>> SUBLEVELS_METHOD = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            try {
                return Optional.of(type.getMethod("subLevels"));
            } catch (NoSuchMethodException ignored) {
                return Optional.empty();
            }
        }
    };

    private static final ClassValue<Optional<Method>> PROBLEM_METHOD = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            try {
                return Optional.of(type.getMethod("problem"));
            } catch (NoSuchMethodException ignored) {
                return Optional.empty();
            }
        }
    };

    private static final ClassValue<Optional<Method>> PARTS_METHOD = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            try {
                return Optional.of(type.getMethod("parts"));
            } catch (NoSuchMethodException ignored) {
                return Optional.empty();
            }
        }
    };

    private static final ClassValue<Optional<Method>> PLACED_SUBLEVELS_METHOD = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            try {
                return Optional.of(type.getMethod("placedSubLevels"));
            } catch (NoSuchMethodException ignored) {
                return Optional.empty();
            }
        }
    };

    private static final ClassValue<Optional<Field>> CANNON_BLUEPRINT_FIELD = new ClassValue<>() {
        @Override
        protected Optional<Field> computeValue(Class<?> type) {
            return findAccessibleField(type, "cachedBlueprint");
        }
    };

    private static final ClassValue<Optional<Field>> CANNON_PROGRESS_FIELD = new ClassValue<>() {
        @Override
        protected Optional<Field> computeValue(Class<?> type) {
            return findAccessibleField(type, "progress");
        }
    };

    private static volatile Method letItWalkPreviewMethod;
    private static volatile boolean letItWalkPreviewResolved;

    private AddonCompatHelper() {
    }

    /**
     * 记录玩家右键操作 Sable Photomancy 蓝图炮或投影仪的行为，供后续多 Tick 构建时归属配额。
     */
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getUseBlock().isFalse()
                || !(event.getLevel() instanceof ServerLevel level)
                || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }

        BlockState state = level.getBlockState(event.getPos());
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (PHOTOMANCY_BLUEPRINT_CANNON.equals(blockId) || PHOTOMANCY_PROJECTOR.equals(blockId)) {
            QuotaCreationContext.rememberBlockOperator(level, event.getPos(), player.getUUID());
        }
    }

    /**
     * 统一校验当前维度策略与当前线程发起玩家的 {@code requiredSlots} 个可用配额；
     * 若维度禁止物理化、缺少归属或名额不足，会向在线玩家发送对应 Action Bar 提示并返回 {@code null}。
     */
    public static UUID requireCapacityForCurrentOwner(ServerLevel level, int requiredSlots) {
        UUID ownerId = QuotaCreationContext.peekCurrentOwner();
        if (!DimensionPolicy.isAssemblyAllowed(level, ownerId)) {
            DimensionPolicy.notifyDimensionBlocked(level, ownerId);
            return null;
        }
        if (ownerId == null) {
            return null;
        }
        if (!QuotaService.hasCapacity(level.getServer(), ownerId, requiredSlots)) {
            notifyBlocked(level.getServer(), ownerId);
            return null;
        }
        return ownerId;
    }

    /**
     * 统一校验当前线程的发起玩家是否拥有 {@code requiredSlots} 个可用配额；
     * 若缺少归属或名额不足，会向在线玩家发送 Action Bar 提示并返回 {@code null}。
     */
    public static UUID requireCapacityForCurrentOwner(MinecraftServer server, int requiredSlots) {
        UUID ownerId = QuotaCreationContext.peekCurrentOwner();
        if (ownerId == null) {
            return null;
        }
        if (!QuotaService.hasCapacity(server, ownerId, requiredSlots)) {
            notifyBlocked(server, ownerId);
            return null;
        }
        return ownerId;
    }

    /**
     * 在已声明 {@code throws IOException} 的第三方目标方法 Mixin 钩子中抛出真实的 {@link IOException}，
     * 使外层调用方的 {@code catch (IOException)} 分支能够优雅中止放置而不消耗物品。
     */
    public static void throwIOException(String message) {
        sneakyThrow(new IOException(message));
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable throwable) throws T {
        throw (T) throwable;
    }

    /** 向在线玩家发送配额不足提示。 */
    public static void notifyBlocked(MinecraftServer server, UUID ownerId) {
        if (ownerId == null) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(ownerId);
        if (player != null) {
            QuotaFeedback.sendCreationBlocked(player);
        }
    }

    /**
     * 通过反射调用 {@code dev.letitwalk.walker.BuiltLegAssembler#preview(ServerLevel, BlockPos)}
     * 预测一次步行机装配将产生的 Sub-Level 总数（1 个躯干 + 全部腿段）。
     *
     * @return 若步行机结构本身校验失败（{@code problem() != null}）返回 {@code 0}（交由原模组报告构建错误）；
     *         否则返回预计创建的 Sub-Level 数量（至少为 {@code 1}）。
     */
    public static int estimateLetItWalkStructureCount(ServerLevel level, BlockPos corePos) {
        Method previewMethod = resolveLetItWalkPreviewMethod();
        if (previewMethod == null) {
            return 1;
        }
        try {
            Object preview = previewMethod.invoke(null, level, corePos);
            if (preview == null) {
                return 1;
            }
            Optional<Method> problemMethod = PROBLEM_METHOD.get(preview.getClass());
            if (problemMethod.isPresent() && problemMethod.orElseThrow().invoke(preview) != null) {
                // 步行机结构不合法，原模组自身会立即返回错误文本，不触发配额拦截。
                return 0;
            }
            Optional<Method> partsMethod = PARTS_METHOD.get(preview.getClass());
            if (partsMethod.isPresent() && partsMethod.orElseThrow().invoke(preview) instanceof Collection<?> parts) {
                return Math.max(1, parts.size());
            }
        } catch (ReflectiveOperationException exception) {
            SableQuota.LOGGER.debug("Unable to inspect Let It Walk preview part count", exception);
        }
        return 1;
    }

    /**
     * 通过反射读取 Sable Photomancy {@code SableBlueprint#subLevels().size()}，获取蓝图将创建的 Sub-Level 数量。
     */
    public static int countPhotomancyBlueprintSubLevels(Object blueprint) {
        if (blueprint == null) {
            return 1;
        }
        Optional<Method> method = SUBLEVELS_METHOD.get(blueprint.getClass());
        if (method.isEmpty()) {
            return 1;
        }
        try {
            if (method.orElseThrow().invoke(blueprint) instanceof Collection<?> subLevels) {
                return Math.max(1, subLevels.size());
            }
        } catch (ReflectiveOperationException exception) {
            SableQuota.LOGGER.debug("Unable to inspect Photomancy blueprint subLevel count", exception);
        }
        return 1;
    }

    /**
     * 计算 Sable Photomancy 生存蓝图炮当前蓝图还需新分配多少个 Sub-Level（总子结构数减去已分配数）。
     *
     * @return 仍需新分配的 Sub-Level 数量；若均已分配完毕则返回 {@code 0}。
     */
    public static int countPhotomancyCannonRemainingSubLevels(Object cannonBlockEntity) {
        if (cannonBlockEntity == null) {
            return 1;
        }
        try {
            Optional<Field> blueprintField = CANNON_BLUEPRINT_FIELD.get(cannonBlockEntity.getClass());
            Object blueprint = blueprintField.isPresent() ? blueprintField.orElseThrow().get(cannonBlockEntity) : null;
            int total = countPhotomancyBlueprintSubLevels(blueprint);

            int alreadyPlaced = 0;
            Optional<Field> progressField = CANNON_PROGRESS_FIELD.get(cannonBlockEntity.getClass());
            Object progress = progressField.isPresent() ? progressField.orElseThrow().get(cannonBlockEntity) : null;
            if (progress != null) {
                Optional<Method> placedMethod = PLACED_SUBLEVELS_METHOD.get(progress.getClass());
                if (placedMethod.isPresent() && placedMethod.orElseThrow().invoke(progress) instanceof Map<?, ?> placed) {
                    alreadyPlaced = placed.size();
                }
            }
            return Math.max(0, total - alreadyPlaced);
        } catch (ReflectiveOperationException exception) {
            SableQuota.LOGGER.debug("Unable to inspect Photomancy blueprint cannon progress", exception);
            return 1;
        }
    }

    private static Optional<Field> findAccessibleField(Class<?> type, String fieldName) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            try {
                Field field = current.getDeclaredField(fieldName);
                field.setAccessible(true);
                return Optional.of(field);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        return Optional.empty();
    }

    private static Method resolveLetItWalkPreviewMethod() {
        if (letItWalkPreviewResolved) {
            return letItWalkPreviewMethod;
        }
        synchronized (AddonCompatHelper.class) {
            if (!letItWalkPreviewResolved) {
                try {
                    Class<?> assemblerClass = Class.forName("dev.letitwalk.walker.BuiltLegAssembler");
                    letItWalkPreviewMethod = assemblerClass.getMethod("preview", ServerLevel.class, BlockPos.class);
                } catch (ReflectiveOperationException exception) {
                    SableQuota.LOGGER.debug("Let It Walk BuiltLegAssembler#preview unavailable", exception);
                }
                letItWalkPreviewResolved = true;
            }
        }
        return letItWalkPreviewMethod;
    }
}
