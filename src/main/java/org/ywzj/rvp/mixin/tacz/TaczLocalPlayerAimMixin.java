package org.ywzj.rvp.mixin.tacz;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.compat.RVP_TaczClientCompat;

/** 只拦截 TACZ 进入开镜的动作，保留退出瞄准和原始鼠标事件。 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.gameplay.LocalPlayerAim", remap = false)
public abstract class TaczLocalPlayerAimMixin {
    @Inject(method = "aim(Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void ywzj_rvp$blockAimInVehicle(boolean aiming, CallbackInfo ci) {
        // 载具乘员选中 TACZ 枪械时，按住和切换式开镜都在 TACZ 自己的入口停止。
        if (aiming && RVP_TaczClientCompat.suppressHandheldGun()) {
            ci.cancel();
        }
    }
}
