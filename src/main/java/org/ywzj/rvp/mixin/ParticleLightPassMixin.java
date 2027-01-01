package org.ywzj.rvp.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.particle.RVP_ParticleLight;

/** 只拦截 Forge 的六参数绘制入口，原版五参数入口也转发至此。 */
@Mixin(targets = "net.minecraft.client.particle.ParticleEngine")
public abstract class ParticleLightPassMixin {
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/culling/Frustum;)V",
            at = @At("HEAD"), remap = false)
    private void ywzj_rvp$beginParticleLights(CallbackInfo ci) {
        // 每次引擎绘制单独计，避免同帧多个视图共用结果。
        RVP_ParticleLight.beginPass();
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/culling/Frustum;)V",
            at = @At("RETURN"), remap = false)
    private void ywzj_rvp$endParticleLights(CallbackInfo ci) {
        // 绘制完成立即释放对当前世界的引用。
        RVP_ParticleLight.endPass();
    }
}
