package org.ywzj.rvp.mixin.tacz;

import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.compat.RVP_TaczClientCompat;

/** TACZ 在原版准星的 Forge 事件上自绘，也接收已取消的事件。 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.event.RenderCrosshairEvent", remap = false)
public abstract class TaczRenderCrosshairEventMixin {
    @Inject(method = "onRenderOverlay", at = @At("HEAD"), cancellable = true, require = 0)
    private static void ywzj_rvp$keepVehicleCrosshair(RenderGuiOverlayEvent.Pre event, CallbackInfo ci) {
        // 只跳过 TACZ 的自绘回调，保留原版和载具对准星事件的控制。
        if (RVP_TaczClientCompat.suppressHandheldGun()) {
            ci.cancel();
        }
    }
}
