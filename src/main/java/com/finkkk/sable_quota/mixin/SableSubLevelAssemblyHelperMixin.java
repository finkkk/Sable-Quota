package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.QuotaConfig;
import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.blacklist.PhysicsBlacklist;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 第三层防线（Sable 底层统一兜底）：拦截 {@link SubLevelAssemblyHelper#moveBlocks} 与
 * {@link SubLevelAssemblyHelper#gatherConnectedBlocks}，全生态兜住航空学、Let It Walk、
 * {@code /sable assemble}、过山车及未来任意调用 Sable API 的物理化模组。
 *
 * <ul>
 *     <li>不在 {@code assembleBlocks} 返回 {@code null}，彻底杜绝调用方 NPE 崩服。</li>
 *     <li>根据目标坐标是否落在 {@link SubLevelContainer#inBounds(BlockPos)} 区分搬入与拆解方向，
 *         默认放行从 Sub-Level 拆解回主世界的操作，防止旧存档方块无法拆除。</li>
 *     <li>无黑名单方块命中时直接继续原方法执行，实现零拷贝、零额外集合分配。</li>
 * </ul>
 */
@Mixin(value = SubLevelAssemblyHelper.class, remap = false)
public abstract class SableSubLevelAssemblyHelperMixin {

    @Unique
    private static final ThreadLocal<Boolean> SABLE_QUOTA_REENTERING_MOVE = new ThreadLocal<>();

    @Inject(method = "moveBlocks", at = @At("HEAD"), cancellable = true)
    private static void sableQuota$filterForbiddenMovedBlocks(
            ServerLevel sourceLevel,
            SubLevelAssemblyHelper.AssemblyTransform transform,
            Iterable<BlockPos> blocks,
            CallbackInfo callback) {
        if (Boolean.TRUE.equals(SABLE_QUOTA_REENTERING_MOVE.get())
                || blocks == null
                || sourceLevel == null
                || transform == null) {
            return;
        }

        boolean checkBlacklist = QuotaConfig.enablePhysicsBlockBlacklist();
        ServerLevel targetLevel = transform.getLevel();
        boolean dimensionBlocked = targetLevel != null
                && !DimensionPolicy.isAssemblyAllowed(targetLevel, QuotaCreationContext.peekCurrentOwner());
        if (!checkBlacklist && !dimensionBlocked) {
            return;
        }

        ServerSubLevelContainer targetContainer = targetLevel == null
                ? null
                : SubLevelContainer.getContainer(targetLevel);
        boolean allowDisassembly = QuotaConfig.subLevelAllowDisassembly();

        List<BlockPos> filtered = null;
        int visitedBeforeFirstFilter = 0;
        int skippedBlacklistCount = 0;
        boolean skippedByDimension = false;
        BlockPos firstSkippedPos = null;
        BlockState firstSkippedState = null;

        for (BlockPos pos : blocks) {
            boolean movingIntoSubLevel = targetContainer != null
                    && targetContainer.inBounds(transform.apply(pos));
            if (dimensionBlocked && movingIntoSubLevel) {
                if (filtered == null) {
                    filtered = new ArrayList<>();
                    int copied = 0;
                    for (BlockPos previous : blocks) {
                        if (copied >= visitedBeforeFirstFilter) {
                            break;
                        }
                        filtered.add(previous);
                        copied++;
                    }
                    firstSkippedPos = pos.immutable();
                }
                skippedByDimension = true;
                continue;
            }

            if (!checkBlacklist || (!movingIntoSubLevel && allowDisassembly)) {
                if (filtered != null) {
                    filtered.add(pos);
                } else {
                    visitedBeforeFirstFilter++;
                }
                continue;
            }

            BlockState state = sourceLevel.getBlockState(pos);
            if (PhysicsBlacklist.isForbidden(state)) {
                if (filtered == null) {
                    filtered = new ArrayList<>();
                    int copied = 0;
                    for (BlockPos previous : blocks) {
                        if (copied >= visitedBeforeFirstFilter) {
                            break;
                        }
                        filtered.add(previous);
                        copied++;
                    }
                    firstSkippedPos = pos.immutable();
                    firstSkippedState = state;
                }
                skippedBlacklistCount++;
                continue;
            }

            if (filtered != null) {
                filtered.add(pos);
            } else {
                visitedBeforeFirstFilter++;
            }
        }

        if (filtered == null) {
            // 全部方块合规，直接放行原方法（零拷贝、零分配）。
            return;
        }

        if (skippedByDimension) {
            DimensionPolicy.notifyDimensionBlockedRateLimited(targetLevel, firstSkippedPos);
        } else {
            PhysicsBlacklist.notifyAssemblyFiltered(sourceLevel, firstSkippedPos, firstSkippedState, skippedBlacklistCount);
        }
        callback.cancel();
        if (filtered.isEmpty()) {
            return;
        }

        SABLE_QUOTA_REENTERING_MOVE.set(Boolean.TRUE);
        try {
            SubLevelAssemblyHelper.moveBlocks(sourceLevel, transform, filtered);
        } finally {
            SABLE_QUOTA_REENTERING_MOVE.remove();
        }
    }

    @Inject(method = "gatherConnectedBlocks", at = @At("HEAD"), cancellable = true)
    private static void sableQuota$rejectForbiddenGatherOrigin(
            BlockPos startPos,
            ServerLevel level,
            int maxBlocks,
            SubLevelAssemblyHelper.FrontierPredicate predicate,
            CallbackInfoReturnable<SubLevelAssemblyHelper.GatherResult> callback) {
        if (startPos == null || level == null) {
            return;
        }
        if (!DimensionPolicy.isAssemblyAllowed(level, QuotaCreationContext.peekCurrentOwner())) {
            DimensionPolicy.notifyDimensionBlockedRateLimited(level, startPos);
            callback.setReturnValue(new SubLevelAssemblyHelper.GatherResult(
                    Set.of(), 0, new BoundingBox3i(), SubLevelAssemblyHelper.GatherResult.State.NO_BLOCKS));
            return;
        }
        if (!QuotaConfig.enablePhysicsBlockBlacklist()) {
            return;
        }
        BlockState originState = level.getBlockState(startPos);
        if (PhysicsBlacklist.isForbidden(originState)) {
            PhysicsBlacklist.notifyAssemblyFiltered(level, startPos, originState, 1);
            callback.setReturnValue(new SubLevelAssemblyHelper.GatherResult(
                    Set.of(), 0, new BoundingBox3i(), SubLevelAssemblyHelper.GatherResult.State.NO_BLOCKS));
        }
    }

    @ModifyVariable(method = "gatherConnectedBlocks", at = @At("HEAD"), argsOnly = true, index = 3)
    private static SubLevelAssemblyHelper.FrontierPredicate sableQuota$wrapGatherPredicate(
            SubLevelAssemblyHelper.FrontierPredicate predicate) {
        if (!QuotaConfig.enablePhysicsBlockBlacklist() || predicate == null) {
            return predicate;
        }
        return (fromPos, fromState, toPos, toState, direction) ->
                !PhysicsBlacklist.isForbidden(toState)
                        && predicate.isValidConnection(fromPos, fromState, toPos, toState, direction);
    }
}
