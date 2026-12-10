package org.ywzj.rvp.mixin.tacz;

import net.minecraftforge.client.event.ViewportEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.compat.RVP_TaczClientCompat;

/** 载具接管镜头时，跳过 TACZ 对世界 FOV 的倍率与平滑处理。 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.event.CameraSetupEvent", remap = false)
public abstract class TaczCameraSetupEventMixin {
    @Inject(method = "applyScopeMagnification", at = @At("HEAD"), cancellable = true, require = 0)
    private static void ywzj_rvp$keepVehicleFov(ViewportEvent.ComputeFov event, CallbackInfo ci) {
        // 保留 Forge 事件上已有的 FOV 数值，载具及其他处理器仍可处理这个事件。
        if (event.usedConfiguredFov() && RVP_TaczClientCompat.suppressHandheldGun()) {
            ci.cancel();
        }
    }
}
