package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.quota.QuotaCreationContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 可选兼容（Sable Photomancy）：在处理蓝图工具与相机（LOAD_BLUEPRINT / CAMERA_PLACE_*）
 * 服务端动作分发前建立玩家归属上下文。
 */
@Pseudo
@Mixin(targets = "dev.rew1nd.sableschematicapi.network.BlueprintToolServerActions", remap = false)
public abstract class PhotomancyToolActionsMixin {

    @Unique
    private static final ThreadLocal<Boolean> SABLE_QUOTA_PUSHED = new ThreadLocal<>();

    @Inject(
            method = "handle(Lnet/minecraft/resources/ResourceLocation;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/nbt/CompoundTag;)V",
            at = @At("HEAD"),
            require = 0
    )
    private static void sableQuota$beforeHandle(
            ResourceLocation actionId,
            ServerPlayer player,
            CompoundTag payload,
            CallbackInfo callback) {
        if (player != null) {
            QuotaCreationContext.pushScoped(player.getUUID());
            SABLE_QUOTA_PUSHED.set(Boolean.TRUE);
        }
    }

    @Inject(
            method = "handle(Lnet/minecraft/resources/ResourceLocation;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/nbt/CompoundTag;)V",
            at = @At("RETURN"),
            require = 0
    )
    private static void sableQuota$afterHandle(
            ResourceLocation actionId,
            ServerPlayer player,
            CompoundTag payload,
            CallbackInfo callback) {
        if (Boolean.TRUE.equals(SABLE_QUOTA_PUSHED.get())) {
            SABLE_QUOTA_PUSHED.remove();
            QuotaCreationContext.popScoped();
        }
    }
}
