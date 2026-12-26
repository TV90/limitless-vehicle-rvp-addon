package org.ywzj.rvp.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.ywzj.rvp.client.state.RVP_AirburstInput;
import org.ywzj.rvp.client.state.RVP_GPSLockInput;
import org.ywzj.rvp.client.state.RVP_SaclosLockInput;
import org.ywzj.vehicle.vehicle.control.InputHandler;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

@Mixin(value = InputHandler.class, remap = false)
public class InputHandlerAirburstMixin {

    /**
     * 本体 0.5.5+ 将 {@code fireControlLock()} 从 {@code onKey} 挪到 {@code handleVehicleAction}。
     */
    @Redirect(
            method = "handleVehicleAction",
            remap = false,
            at = @At(
                    value = "INVOKE",
                    target = "Lorg/ywzj/vehicle/vehicle/part/WeaponUnit;fireControlLock()V"
            )
    )
    private static void ywzj_rvp$redirectFireControlLock(WeaponUnit weaponUnit, int key, int scanCode, int action) {
        // 弹上重新指定不能同时触发宿主锁定、测距或 GPS 装订。
        if (org.ywzj.rvp.client.state.RVP_ClientOpticalState.ownsFireControlPress()) return;
        // 调用指令线锁定输入，TV 的发射前锁定由独立的导引头按键处理。
        if (RVP_SaclosLockInput.tryConsumeLockKey(weaponUnit)) {
            return;
        }
        if (RVP_AirburstInput.tryMeasureOnLockKey(weaponUnit)) {
            return;
        }
        if (RVP_GPSLockInput.trySetOnLockKey(weaponUnit)) {
            return;
        }
        weaponUnit.fireControlLock();
    }
}
