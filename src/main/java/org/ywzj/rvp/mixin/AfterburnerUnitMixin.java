package org.ywzj.rvp.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.render.RVP_AircraftPlumeRenderer;
import org.ywzj.rvp.client.resource.vehicle.RVP_FixedWingVehicleDisplay;
import org.ywzj.vehicle.client.resource.vehicle.FixedWingVehicleDisplay;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.AfterburnerUnit;

/** 只接管指定外观的加力绘制，开关同步、推力和喷口转向仍由 LV 处理。 */
@Mixin(value = AfterburnerUnit.class, remap = false)
public abstract class AfterburnerUnitMixin {
    /** LV 喷口位置。 */
    @Shadow @Final private Vec3 afterburnerOffset;
    /** LV 喷口尺寸。 */
    @Shadow @Final private float scale;
    @Shadow private FixedWingVehicleDisplay getFixedWingDisplay() { throw new AssertionError(); }

    /** 上一游戏刻的点火进度，供渲染插值。 */
    @Unique private float rvp$previous;
    /** 当前点火进度，仅存在于对应的客户端喷口实例。 */
    @Unique private float rvp$power;

    @Inject(method = "tick", at = @At("TAIL"))
    private void rvp$updatePlume(CallbackInfo ci) {
        AfterburnerUnit unit = (AfterburnerUnit) (Object) this;
        rvp$previous = rvp$power;
        rvp$power = unit.isOn() ? Math.min(1f, rvp$power + 1f / 24f) : Math.max(0f, rvp$power - 1f / 9f);
    }

    /** 读本帧完整父链变换。只读渲染实例，不改骨骼，也不在资源重载后复用旧索引。 */
    @Unique
    private static boolean rvp$followNozzle(AfterburnerUnit unit, RVP_FixedWingVehicleDisplay display, PoseStack pose) {
        if (!(unit.getVehicle() instanceof FixedWingVehicle jet) || jet.afterburnerUnits == null) return false;
        String name = display.getAfterburnerBone(jet.afterburnerUnits.indexOf(unit));
        if (name.isEmpty()) return false;
        var model = jet.getVehicleModelInstance();
        if (model == null) return false;
        var bone = model.getBone(name);
        if (bone == null) return false;
        var matrix = model.getGlobalTransform(bone.index());
        if (matrix == null || !matrix.isFinite()) return false;
        // SBM 的全局变换已经包含围绕枢轴的平移，以格为单位。先乘矩阵，再应用原始喷口坐标。
        pose.mulPoseMatrix(matrix);
        return true;
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void rvp$drawPlume(PoseStack pose, MultiBufferSource buffers, int light, float partial, CallbackInfo ci) {
        if (!(getFixedWingDisplay() instanceof RVP_FixedWingVehicleDisplay display)
                || !display.usesProceduralAfterburner()) return;
        ci.cancel();
        if (rvp$power == 0f && rvp$previous == 0f) return;
        AfterburnerUnit unit = (AfterburnerUnit) (Object) this;
        var aircraft = unit.getVehicle();
        var local = LocalVehiclePlayer.instance;
        if (local.vehicle == aircraft && local.viewType == LocalVehiclePlayer.ViewType.SCOPE) return;
        double distanceSq = net.minecraft.client.Minecraft.getInstance().gameRenderer.getMainCamera()
                .getPosition().distanceToSqr(aircraft.position());
        if (distanceSq >= 256 * 256) return;
        float intensity = rvp$previous + (rvp$power - rvp$previous) * partial;
        pose.pushPose();
        try {
            boolean bound = rvp$followNozzle(unit, display, pose);
            pose.translate(afterburnerOffset.x, afterburnerOffset.y, afterburnerOffset.z);
            pose.scale(scale, scale, scale);
            if (!bound) {
                // 原坐标与脚本旋转仍可独立使用，跟骨时避免叠加第二次偏转。
                if (unit.getYRot() != 0) pose.mulPose(Axis.YP.rotationDegrees(unit.getYRot()));
                if (unit.getXRot() != 0) pose.mulPose(Axis.XP.rotationDegrees(unit.getXRot()));
            }
            // 纯热流机型仍不绘制明焰，战斗机在明焰之外共享局部折射通道。
            if (display.usesExhaustHeatHaze()) {
                // 复用同一处局部矩阵、喷口偏移和点火插值，只暂存可见的近景热流。
                org.ywzj.rvp.client.light.RVP_ExhaustHeatHaze.submit(pose.last().pose(), distanceSq,
                        aircraft.tickCount + partial, intensity);
                return;
            }
            // 在机体局部变换栈内提交该喷口的加力效果。
            RVP_AircraftPlumeRenderer.submit(pose.last().pose(), buffers, distanceSq,
                    aircraft.tickCount + partial, intensity, display.getAfterburnerHeightRatio());
            // 沿用可见外焰的点火进度，左右喷口使用不同相位，避免双发同步摆动。
            org.ywzj.rvp.client.light.RVP_ExhaustHeatHaze.submitAfterburner(
                    pose.last().pose(), distanceSq, aircraft.tickCount + partial + (float) afterburnerOffset.x * 13f,
                    RVP_AircraftPlumeRenderer.jetProgress(intensity));
        } finally {
            pose.popPose();
        }
    }
}
