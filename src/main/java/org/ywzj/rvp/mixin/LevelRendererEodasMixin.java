package org.ywzj.rvp.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.shader.RVP_EodasRenderer;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererEodasMixin {
    @Inject(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderType;translucent()Lnet/minecraft/client/renderer/RenderType;"))
    private void rvp$captureEodasEntitiesBeforeTranslucentTerrain(CallbackInfo ci) {
        RVP_EodasRenderer.captureEntityDepth();
    }
}
