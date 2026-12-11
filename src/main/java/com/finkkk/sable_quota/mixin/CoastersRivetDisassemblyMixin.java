package com.finkkk.sable_quota.mixin;

import com.finkkk.sable_quota.blacklist.DimensionPolicy;
import com.finkkk.sable_quota.compat.AddonCompatHelper;
import com.finkkk.sable_quota.quota.QuotaCreationContext;
import com.finkkk.sable_quota.quota.QuotaSavedData;
import com.finkkk.sable_quota.quota.QuotaService;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;

/**
 * 可选兼容（Simulated Coasters）：拦截铆钉拆解拆分出新物理体的逻辑，
 * 将新拆出的物理体归属给当前操作者或源物理体所有者，并在配额已满时阻止拆分。
 */
@Pseudo
@Mixin(targets = "dev.silvergold.simulatedcoasters.rivet.RivetDisassembly", remap = false)
public abstract class CoastersRivetDisassemblyMixin {

    @Unique
    private static final ThreadLocal<Boolean> SABLE_QUOTA_PUSHED = new ThreadLocal<>();

    @Inject(method = "splitAttachedBlocks", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sableQuota$beforeSplit(
            ServerLevel level,
            ServerSubLevel source,
            CallbackInfoReturnable<ServerSubLevel> callback) {
        UUID ownerId = QuotaCreationContext.peekCurrentOwner();
        if (ownerId == null && source != null) {
            ownerId = QuotaSavedData.get(level.getServer()).getStructureOwner(source.getUniqueId());
        }

        if (!DimensionPolicy.isAssemblyAllowed(level, ownerId)) {
            DimensionPolicy.notifyDimensionBlocked(level, ownerId);
            callback.setReturnValue(null);
            return;
        }

        if (ownerId == null || !QuotaService.hasCapacity(level.getServer(), ownerId, 1)) {
            AddonCompatHelper.notifyBlocked(level.getServer(), ownerId);
            callback.setReturnValue(null);
            return;
        }

        QuotaCreationContext.pushScoped(ownerId);
        SABLE_QUOTA_PUSHED.set(Boolean.TRUE);
    }

    @Inject(method = "splitAttachedBlocks", at = @At("RETURN"), require = 0)
    private static void sableQuota$afterSplit(
            ServerLevel level,
            ServerSubLevel source,
            CallbackInfoReturnable<ServerSubLevel> callback) {
        if (Boolean.TRUE.equals(SABLE_QUOTA_PUSHED.get())) {
            SABLE_QUOTA_PUSHED.remove();
            QuotaCreationContext.popScoped();
        }
    }
}
