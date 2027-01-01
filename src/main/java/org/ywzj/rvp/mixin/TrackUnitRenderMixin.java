package org.ywzj.rvp.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.render.RVP_TrackRenderer;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.vehicle.part.TrackUnit;

/** 客户端在单条履带提交前转发。本体仍负责更新路径、推进相位、选材质和光照。 */
@Mixin(value = TrackUnit.class, remap = false)
public abstract class TrackUnitRenderMixin {
    @Inject(method = "renderTrack", at = @At("HEAD"), cancellable = true, remap = false)
    private static void rvp$renderTrack(@Coerce Object path, VehicleBedrockModel model, PoseStack poses,
                                        VertexConsumer buffer, int light, CallbackInfo callback) {
        // TrackPath 是私有类。仅在整条路径已提交时取消本体循环，避免重复绘制。
        if (RVP_TrackRenderer.render(path, model, poses, buffer, light)) callback.cancel();
    }
}
