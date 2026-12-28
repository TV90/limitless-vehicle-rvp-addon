package org.ywzj.rvp.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.part.LandingGearUnit;
import org.ywzj.vehicle.vehicle.part.SuspensionUnit;

/** 刚性主轮由机身支点承载，本体的多弹簧静载标定无法从单个前轮推算主轮反力。 */
@Mixin(value = SuspensionUnit.class, remap = false)
public abstract class FixedWingNoseSuspensionMixin {
    /** 单前轮保留载具包按轴距和质量设定的自由长度。全轮悬挂仍由本体标定。 */
    @Inject(method = "calibrateRestLengths", at = @At("HEAD"), cancellable = true)
    private static void ywzj_rvp$keepNosePreload(AbstractVehicle vehicle, CallbackInfo ci) {
        if (!(vehicle instanceof FixedWingVehicle)) return;
        String pack = vehicle.getVehicleId().getNamespace();
        if (!pack.equals("rvp") && !pack.equals("rvp_america")
                && !pack.equals("rvp_sponsor") && !pack.equals("rvp_eu")) return;
        // 通过实际父部件限定为可收放起落架下的唯一悬挂。
        var wheels = vehicle.getSuspensionUnits();
        if (wheels.size() == 1 && "suspension_nose".equals(wheels.get(0).getId())
                && wheels.get(0).getBasePartUnit() instanceof LandingGearUnit) {
            ci.cancel();
        }
    }
}
