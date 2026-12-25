package org.ywzj.rvp.mixin;

import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.ywzj.rvp.drive.RVP_VehiclePassage;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.physics.CollisionQuery;
import org.ywzj.vehicle.vehicle.physics.PhysicsEngine;

import java.util.List;

/** 转发本体支撑查询，不更改其他物理路径。 */
@Mixin(value = CollisionQuery.class, remap = false)
public class VehiclePassageQueryMixin {
    @Shadow @Final private AbstractVehicle vehicle;

    @Inject(method = "getVehicleCollisionBoxes", at = @At("RETURN"), remap = false)
    private void rvp$filterSupports(AABB bounds, CallbackInfoReturnable<List<PhysicsEngine.VehicleBox>> cir) {
        RVP_VehiclePassage.filterSupports(vehicle, cir.getReturnValue());
    }
}
