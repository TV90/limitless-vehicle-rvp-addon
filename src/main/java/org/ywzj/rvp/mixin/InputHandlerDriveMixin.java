package org.ywzj.rvp.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess;
import org.ywzj.vehicle.network.message.ClientVehicleMoveControl;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.control.InputHandler;

/** 本体唯一的连续输入发包点为私有静态方法，事件和键位监听都无法取消重复发送。 */
@Mixin(value = InputHandler.class, remap = false)
public abstract class InputHandlerDriveMixin {
    /** 本体直接匹配物理键，必须在切弹和减速板发包前分流个人标记。 */
    @Inject(method = "handleVehicleAction", at = @At("HEAD"), cancellable = true)
    private static void rvp$aircraftMark(int key, int scanCode, int action, CallbackInfo ci) {
        if (org.ywzj.rvp.client.state.RVP_AircraftMark.INSTANCE.handle(key, scanCode, action)) ci.cancel();
    }

    @Inject(method = "sendControl", cancellable = true,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraftforge/network/simple/SimpleChannel;sendToServer(Ljava/lang/Object;)V"))
    private static void rvp$sendDrive(PartUnit<?> part, ClientVehicleMoveControl input, CallbackInfo ci) {
        // 本体已更新当前乘位。只替代驾驶位的发送，其他乘位仍走原通道。
        var vehicle = part.getVehicle();
        if (part.controlUnit == vehicle.getDriverControlUnit()
                && RVP_ClientActionsAccess.sendDrive(vehicle, part.controlUnit)) ci.cancel();
    }

    /** handleVehicleAction 首个发送点为手动换挡。其余四个方法各只有一个驾驶操作。 */
    @Redirect(method = {"handleVehicleAction", "sendToggleEngine", "sendToggleLandingGear",
            "sendToggleAirbrake", "sendToggleControlAssist"}, require = 5,
            at = @At(value = "INVOKE", ordinal = 0,
                    target = "Lnet/minecraftforge/network/simple/SimpleChannel;sendToServer(Ljava/lang/Object;)V"))
    private static void rvp$driveAction(net.minecraftforge.network.simple.SimpleChannel channel, Object message) {
        // 本 Mixin 只在物理客户端装载。未接管、非驾驶员和其他消息均保留原路径。
        if (message instanceof org.ywzj.vehicle.network.message.ClientVehicleAction action
                && org.ywzj.rvp.client.drive.RVP_DriveClient.action(action)) return;
        channel.sendToServer(message);
    }
}
