package org.ywzj.rvp.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.control.ControlUnit;
import org.ywzj.vehicle.vehicle.control.InputHandler;

/** 本体唯一的连续输入发包点为私有静态方法，事件和键位监听都无法取消重复发送。 */
@Mixin(value = InputHandler.class, remap = false)
public abstract class InputHandlerDriveMixin {
    @Inject(method = "sendControl", at = @At("HEAD"), cancellable = true)
    private static void rvp$sendDrive(AbstractVehicle vehicle, ControlUnit input, CallbackInfo ci) {
        // 仅在本次输入已由试验通道发送时取消本体包。
        if (RVP_ClientActionsAccess.sendDrive(vehicle, input)) ci.cancel();
    }
}
