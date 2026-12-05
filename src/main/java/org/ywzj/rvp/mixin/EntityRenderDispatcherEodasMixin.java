package org.ywzj.rvp.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.ywzj.rvp.client.shader.RVP_EodasRenderer;

@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherEodasMixin {
    @WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/"
            + "entity/EntityRenderer;render(Lnet/minecraft/world/entity/Entity;FFLcom/mojang/blaze3d/vertex/"
            + "PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private void rvp$renderOwnship(EntityRenderer<?> renderer, Entity entity, float yaw, float partial,
                                   PoseStack pose, MultiBufferSource source, int light, Operation<Void> original) {
        if (RVP_EodasRenderer.shouldClip(entity)) {
            RVP_EodasRenderer.renderOwnship(source,
                    buffers -> original.call(renderer, entity, yaw, partial, pose, buffers, light));
        } else {
            original.call(renderer, entity, yaw, partial, pose, source, light);
        }
    }
}
