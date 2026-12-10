package com.finkkk.sable_quota.mixin;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 防止 Create 6.0.10 连续 OBB 碰撞器在完全退化的离散碰撞候选下解引用为 {@code null} 的分离轴而崩溃。
 *
 * <p>目标属于可选依赖 Create，因此配置为 {@code @Pseudo} 且 {@code require = 0}，未安装 Create 时自动跳过。</p>
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.foundation.collision.ContinuousOBBCollider", remap = false)
public abstract class CreateContinuousOBBColliderMixin {

    /**
     * 当所有测试投影轴上的中心距均为 0 时，Create 6.0.10 会将 {@code axis} 保持为 {@code null}，
     * 随后离散回退分支读取 {@code axis.x} 会直接抛出 {@link NullPointerException}。
     * 此处仅将缺失分离轴的退化候选视为未命中，确保其余正常碰撞候选不受影响。
     */
    @Dynamic("目标方法与字段来自可选的 Create 模组")
    @Redirect(
            method = "collideMany",
            at = @At(
                    value = "FIELD",
                    target = "Lcom/simibubi/create/foundation/collision/ContinuousOBBCollider$ContinuousSeparationManifold;isDiscreteCollision:Z",
                    opcode = Opcodes.GETFIELD
            ),
            remap = false,
            require = 0
    )
    private static boolean sableQuota$skipDiscreteCollisionWithoutAxis(@Coerce Object manifold) {
        CreateContinuousSeparationManifoldAccessor accessor =
                (CreateContinuousSeparationManifoldAccessor) manifold;
        return accessor.sableQuota$isDiscreteCollision() && accessor.sableQuota$getAxis() != null;
    }
}
