package com.finkkk.sable_quota.mixin;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 暴露 Create 连续碰撞流形中的两个内部字段，供 {@link CreateContinuousOBBColliderMixin}
 * 判断当前离散碰撞是否存在有效的分离轴。目标属于可选依赖 Create。
 */
@Pseudo
@Mixin(targets = "com.simibubi.create.foundation.collision.ContinuousOBBCollider$ContinuousSeparationManifold", remap = false)
public interface CreateContinuousSeparationManifoldAccessor {

    @Accessor(value = "isDiscreteCollision", remap = false)
    boolean sableQuota$isDiscreteCollision();

    @Accessor(value = "axis", remap = false)
    Vec3 sableQuota$getAxis();
}
