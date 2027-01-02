package org.ywzj.rvp.mixin;

import net.minecraftforge.network.NetworkEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.drive.RVP_DriveServer;
import org.ywzj.vehicle.network.message.ClientVehicleMoveControl;
import org.ywzj.vehicle.vehicle.control.ControlUnit;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.function.Supplier;

/**
 * 自动飞行接管时屏蔽玩家原生运动输入（鼠标瞄准/键盘运动），仅保留functional武器操作。
 * 原盘旋走既有UAV执行，新公共会话走FlightExecutor；复用本注入点，不增加字节码入口。
 */
@Mixin(ControlUnit.class)
public abstract class ControlUnitMixin {

    @Inject(
            method = "onClientMessageReceived",
            at = @At("HEAD"),
            cancellable = true,
            remap = false
    )
    private static void rvp$suppressMovementOnLoiter(ClientVehicleMoveControl message,
                                                     Supplier<NetworkEvent.Context> ctxSupplier,
                                                     CallbackInfo ci) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        var sender = ctx.getSender();
        // 原始包与驾驶试验重放都必须经过同一套车辆和实际乘位校验。
        if (sender == null || RVP_DriveServer.discardOriginal(ctx)
                || !(sender.getVehicle() instanceof AbstractVehicle vehicle)
                || vehicle.getId() != message.vehicleEntityId) {
            ctx.setPacketHandled(true);
            ci.cancel();
            return;
        }
        var part = vehicle.getOwnOperatorUnit(sender);
        if (part == null || part.getPassenger() != sender) {
            ctx.setPacketHandled(true);
            ci.cancel();
            return;
        }
        var control = part.controlUnit;
        // 调用 UAV 干扰状态：干扰期间部署式车载无人机拒绝运动与功能输入，并清空已锁存输入。
        if (org.ywzj.rvp.ecm.RVP_UavJamManager.isJammed(vehicle)) {
            control.reset();
            ctx.setPacketHandled(true);
            ci.cancel();
            return;
        }
        // 守卫（2026-10-07 修复：此条件曾写反导致全载具运动包被 cancel）：非盘旋且非着舰/接管
        // → return 放行原方法（正常写入运动输入）；盘旋中 或 直升机着舰/接管流程中 → 落到下方
        // 屏蔽段（保留 functional 武器操作，吞运动输入）
        if (!RVP_DriveServer.locked(vehicle)) {
            // 原通道及驾驶重放都在这里通过校验，交还该乘位的控制权。
            if (vehicle instanceof org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle) {
                org.ywzj.rvp.drive.RVP_RotarySeatHandoff.accept(control);
            }
            return;
        }
        // 盘旋时只保留 functional 输入（武器操作），屏蔽运动输入
        control.functionalUp = message.functionalUp;
        control.functionalDown = message.functionalDown;
        control.functionalLeft = message.functionalLeft;
        control.functionalRight = message.functionalRight;
        ctx.setPacketHandled(true);
        ci.cancel();
    }
}
