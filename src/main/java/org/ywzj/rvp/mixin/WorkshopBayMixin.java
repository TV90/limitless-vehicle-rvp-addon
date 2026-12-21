package org.ywzj.rvp.mixin;

import com.maydaymemory.mae.basic.Pose;
import com.maydaymemory.mae.control.runner.AnimationRunner;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.ywzj.rvp.client.render.RVP_WorkshopAmmo;
import org.ywzj.vehicle.client.render.animation.runner.SwitchableRunner;
import org.ywzj.vehicle.vehicle.part.SwitchableUnit;
import org.ywzj.vehicle.vehicle.part.WeaponBayUnit;

@Mixin(value = SwitchableRunner.class, remap = false)
abstract class WorkshopBayMixin {
    @Shadow @Final private SwitchableUnit<?> unit;
    @Shadow private AnimationRunner runner;
    @Shadow public abstract boolean isInvert();

    // 只采样预览姿态，不改变载具开关、世界动画进度或播放开舱音效。
    @Inject(method = "evaluate", at = @At("HEAD"), cancellable = true)
    private void rvp$previewBay(CallbackInfoReturnable<Pose> cir) {
        if (!(unit instanceof WeaponBayUnit) || runner == null) return;
        long elapsed = RVP_WorkshopAmmo.bayTime(unit.getVehicle());
        if (elapsed < 0) return;
        float duration = runner.getAnimationContext().getMaxProgressInSecond();
        float time = RVP_WorkshopAmmo.baySampleSeconds(elapsed, duration, isInvert());
        cir.setReturnValue(runner.getAnimation().evaluate(time));
    }
}
