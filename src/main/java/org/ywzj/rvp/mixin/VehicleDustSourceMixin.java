package org.ywzj.rvp.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.particle.RVP_ParticleLight;
import org.ywzj.vehicle.util.ParticleUtil;

/** BLOCK 选项没有来源字段。仅标记本体同步发射接地扬尘的范围，不接管发射过程。 */
@Mixin(value = ParticleUtil.class, remap = false)
public abstract class VehicleDustSourceMixin {
    @Inject(method = "spawnTrackDust", at = @At("HEAD"))
    private static void ywzj_rvp$beginDust(CallbackInfo ci) {
        // 让下游工厂识别本次载具发射。
        RVP_ParticleLight.beginDust();
    }

    @Inject(method = "spawnTrackDust", at = @At("RETURN"))
    private static void ywzj_rvp$endDust(CallbackInfo ci) {
        // 离开发射函数后，普通方块碎屑继续使用原工厂。
        RVP_ParticleLight.endDust();
    }
}
