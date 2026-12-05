package org.ywzj.rvp.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.shader.RVP_EodasRenderer;

@Mixin(GameRenderer.class)
public abstract class GameRendererEodasMixin {
    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void rvp$prepareEodas(float partialTick, long finishTimeNano, PoseStack pose, CallbackInfo ci) {
        RVP_EodasRenderer.beginFrame();
    }
}
