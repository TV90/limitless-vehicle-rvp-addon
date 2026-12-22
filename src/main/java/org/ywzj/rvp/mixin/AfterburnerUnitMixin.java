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
        // 复用 LV 的局部喷口变换，双发和矢量喷口无需另配机型坐标。
        pose.pushPose();
        pose.translate(afterburnerOffset.x, afterburnerOffset.y, afterburnerOffset.z);
        pose.scale(scale, scale, scale);
        if (unit.getYRot() != 0) pose.mulPose(Axis.YP.rotationDegrees(unit.getYRot()));
        if (unit.getXRot() != 0) pose.mulPose(Axis.XP.rotationDegrees(unit.getXRot()));
        RVP_AircraftPlumeRenderer.submit(pose.last().pose(), buffers, distanceSq,
                aircraft.tickCount + partial, intensity, display.getAfterburnerHeightRatio());
        pose.popPose();
    }
}
