package org.ywzj.rvp.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.handler.RVP_VehicleMagnificationInput;
import org.ywzj.vehicle.vehicle.control.InputHandler;

/**
 * 本体放大入口在鼠标 Pre 阶段读取上一次的按住状态。
 * 复用现有注入点，倍率输入改由 {@link RVP_VehicleMagnificationInput} 的按下事件处理。
 */
@Mixin(value = InputHandler.class, remap = false)
public class InputHandlerMagnificationGuardMixin {

    @Inject(method = "handleMagnificationChange", at = @At("HEAD"), remap = false, cancellable = true)
    private static void ywzj_rvp$guardMagnification(CallbackInfo ci) {
        ci.cancel();
    }
}
