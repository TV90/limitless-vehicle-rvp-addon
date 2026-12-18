package org.ywzj.rvp.mixin;

import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.ywzj.rvp.drive.RVP_VehiclePassage;
import org.ywzj.vehicle.vehicle.PhysicsEngine;
import org.ywzj.vehicle.vehicle.structure.OBB;

import java.util.List;

/** 转发本体车车撞击和支撑查询，不更改其他物理路径。 */
@Mixin(value = PhysicsEngine.class, remap = false)
public class VehiclePassageMixin {
    @Inject(method = "push", at = @At("HEAD"), cancellable = true, remap = false)
    private void rvp$beforePush(PhysicsEngine other, CallbackInfo ci) {
        if (RVP_VehiclePassage.skipsPush(((PhysicsEngine) (Object) this).vehicle, other.vehicle)) ci.cancel();
    }

    @Inject(method = "getVehicleCollisionBoxes", at = @At("RETURN"), remap = false)
    private void rvp$filterSupports(AABB bounds, CallbackInfoReturnable<List<OBB>> cir) {
        RVP_VehiclePassage.filterSupports(((PhysicsEngine) (Object) this).vehicle, cir.getReturnValue());
    }
}
