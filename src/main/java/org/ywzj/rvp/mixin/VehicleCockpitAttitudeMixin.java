package org.ywzj.rvp.mixin;

import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.gui.RVP_CockpitAttitude;
import org.ywzj.vehicle.client.gui.RotaryWingVehicleOverlay;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;

/** 固定翼与直升机共用此静态方法。整层取消会误伤速度、高度等信息，故仅拦截座舱刻度。 */
@Mixin(value = RotaryWingVehicleOverlay.class, remap = false)
public abstract class VehicleCockpitAttitudeMixin {
    @Inject(method = "renderRollInfo", at = @At("HEAD"), cancellable = true, remap = false)
    private static void ywzj_rvp$drawCockpitAttitude(GuiGraphics graphics, float partialTick,
            float centerX, float centerY, float scale, AbstractVehicle vehicle,
            LocalVehiclePlayer.ViewType viewType, CallbackInfo ci) {
        if (viewType != LocalVehiclePlayer.ViewType.OPERATOR) return;
        // 沿用本体驾驶位、视角与 HUD 可见性判断，第三人称保留原有姿态线。
        RVP_CockpitAttitude.render(graphics, partialTick, vehicle);
        ci.cancel();
    }
}
