package org.ywzj.rvp.mixin;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.rvp.vehicle.RVP_OpticalSightPosition;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;

/**
 * 支持按部件配置观瞄基准枢轴（{@code rvp_optical_sight_pivot}，渲染模型骨块 pivot，像素单位）。
 *
 * 本体 {@code worldOpticalSightPosition} 默认以「武器站自身结构骨枢轴」为基准：
 * {@code pivotOffset + opticalSightOffset}，且随武器站自身旋转（selfRot）。
 * 配置 {@code rvp_optical_sight_pivot} 后，视点按光学枢轴和视点偏移定位。
 * {@code rvp_optical_sight_pivot_follow_yaw} 让偏离枢轴的视点先跟随周视镜的偏航，
 * 再应用炮塔等父部件的旋转。关闭该选项时沿用原有观瞄位置算法。
 */
@Mixin(value = WeaponUnit.class, remap = false)
public class WeaponUnitOpticalSightPivotMixin {

    @Shadow
    @Final
    private Vec3 opticalSightOffset;

    @Shadow
    private VehicleCubeGroup xTurnGroup;

    @Inject(method = "worldOpticalSightPosition", at = @At("HEAD"), cancellable = true, remap = false)
    private void ywzj_rvp$applyOpticalSightPivot(float partialTick, CallbackInfoReturnable<Vec3> cir) {
        WeaponUnit self = (WeaponUnit) (Object) this;
        WeaponUnitData data = self.getData();
        if (!(data instanceof WeaponUnitDataExt ext) || ext.ywzj_rvp$getOpticalSightPivot() == null) {
            return;
        }
        // 配置值为渲染模型骨块 pivot（像素），转方块单位作为观瞄基准枢轴
        Vec3 sightPivot = ext.ywzj_rvp$getOpticalSightPivot().scale(1.0 / 16.0);
        if (opticalSightOffset == null) {
            cir.setReturnValue(self.worldOwnerViewPosition(partialTick));
            return;
        }
        Vec3 offsetFromVehicle = sightPivot.add(opticalSightOffset);
        if (ext.ywzj_rvp$opticalSightPivotFollowsYaw()) {
            // 读取与本体骨骼动画绑定相同的插值偏航角，再由本体应用父部件姿态。
            Vec3 rotated = RVP_OpticalSightPosition.rotateAroundModelPivot(sightPivot, offsetFromVehicle,
                    self.getViewYRot(partialTick));
            cir.setReturnValue(self.worldPositionWithBaseRot(rotated, partialTick));
            return;
        }
        if (self.getOpticalSightType() == WeaponUnitData.OpticalSightType.OPERATOR) {
            cir.setReturnValue(self.worldPositionWithGroupRot(offsetFromVehicle, xTurnGroup, partialTick));
            return;
        }
        cir.setReturnValue(self.worldPositionWithBaseRot(offsetFromVehicle, partialTick));
    }
}
