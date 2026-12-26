package org.ywzj.rvp.mixin;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.ywzj.rvp.drive.RVP_VehiclePassage;
import org.ywzj.rvp.physics.RVP_StepContacts;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.physics.CollisionQuery;
import org.ywzj.vehicle.vehicle.physics.PhysicsEngine;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

import java.util.List;
import java.util.Map;

/** 转发车间支撑和地形墙面接触过滤。 */
@Mixin(value = CollisionQuery.class, remap = false)
public class VehiclePassageQueryMixin {
    /** 当前采样车辆。 */
    @Shadow @Final private AbstractVehicle vehicle;

    @Inject(method = "collectWallContacts", at = @At("RETURN"), remap = false)
    private void rvp$filterSteps(List<VehicleCubeOBB.CubePoint> points, Vector3f[] axes,
            CallbackInfoReturnable<Map<Vec3, List<PhysicsEngine.WallContact>>> cir) {
        // 在本体回退位置和计算冲量之前，仅剔除可跨台阶的墙面接触。
        RVP_StepContacts.filter(vehicle, (CollisionQuery) (Object) this, cir.getReturnValue());
    }

    @Inject(method = "getVehicleCollisionBoxes", at = @At("RETURN"), remap = false)
    private void rvp$filterSupports(AABB bounds, CallbackInfoReturnable<List<PhysicsEngine.VehicleBox>> cir) {
        RVP_VehiclePassage.filterSupports(vehicle, cir.getReturnValue());
    }
}
