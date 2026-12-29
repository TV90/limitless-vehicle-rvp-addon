package org.ywzj.rvp.mixin;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.maydaymemory.mae.basic.Pose;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.client.render.RVP_AnimationPose;
import org.ywzj.rvp.client.render.RVP_LodModelManager;
import org.ywzj.vehicle.api.animation.IAnimationInstance;
import org.ywzj.vehicle.client.render.animation.context.BaseAnimationContext.RenderContext;
import org.ywzj.vehicle.client.render.entity.vehicle.VehicleRender;
import org.ywzj.vehicle.client.resource.vehicle.VehicleDisplay;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/**
 * 整模型 LOD 渲染重定向：
 * <p>
 * LOD 激活时，把 {@link VehicleRender#render} 中的模型、实例、贴图替换为 LOD 版本，
 * 按该级动画设置分流：
 * <ul>
 *   <li>{@code getModel()} → LOD 的 {@link VehicleBedrockModel}；</li>
 *   <li>{@code getModelInstance()} → 当前档位的独立实例；</li>
 *   <li>{@code getTexture()} → LOD 贴图；</li>
 *   <li>{@code applyAnimationPose(...)} → 静态跳过，动态只复用一次主模求姿。</li>
 * </ul>
 * 非 LOD 载具仅同帧热重绘复用已求出的动画。部件/饰品/弹孔仍走原实例渲染。
 */
@OnlyIn(Dist.CLIENT)
@Mixin(value = VehicleRender.class, remap = false)
public abstract class VehicleRenderLodMixin {

    /** 当前帧正在渲染的载具的 LOD 状态（HEAD 注入时解析一次，避免每处重算）。 */
    private static RVP_LodModelManager.VehicleLodState ywzj_rvp$lodState;

    @Inject(method = "render", at = @At("HEAD"), remap = false)
    private void ywzj_rvp$resolveLod(AbstractVehicle vehicle,
                                     float pEntityYaw,
                                     float pPartialTick,
                                     PoseStack pPoseStack,
                                     MultiBufferSource bufferSource,
                                     int pPackedLight,
                                     CallbackInfo ci) {
        ywzj_rvp$lodState = RVP_LodModelManager.resolve(vehicle);
    }

    @Redirect(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lorg/ywzj/vehicle/client/resource/vehicle/VehicleDisplay;getModel()Lorg/ywzj/vehicle/client/resource/vehicle/VehicleBedrockModel;"
            ),
            remap = false
    )
    private VehicleBedrockModel ywzj_rvp$lodModel(VehicleDisplay<?, ?> display) {
        RVP_LodModelManager.VehicleLodState state = ywzj_rvp$lodState;
        return state != null ? state.model : display.getModel();
    }

    @Redirect(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lorg/ywzj/vehicle/entity/vehicle/AbstractVehicle;getVehicleModelInstance()Lcom/github/mcmodderanchor/simplebedrockmodel/v2/common/model/runtime/BakedModelInstance;"
            ),
            remap = false
    )
    private BakedModelInstance ywzj_rvp$lodInstance(AbstractVehicle vehicle) {
        RVP_LodModelManager.VehicleLodState state = ywzj_rvp$lodState;
        return state != null ? state.instance : vehicle.getVehicleModelInstance();
    }

    @Redirect(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lorg/ywzj/vehicle/client/resource/vehicle/VehicleDisplay;getTexture()Lnet/minecraft/resources/ResourceLocation;"
            ),
            remap = false
    )
    private ResourceLocation ywzj_rvp$lodTexture(VehicleDisplay<?, ?> display) {
        RVP_LodModelManager.VehicleLodState state = ywzj_rvp$lodState;
        return state != null && state.texture != null ? state.texture : display.getTexture();
    }

    @Redirect(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lorg/ywzj/vehicle/client/render/entity/vehicle/VehicleRender;applyAnimationPose(Lorg/ywzj/vehicle/api/animation/IAnimationInstance;FLcom/github/mcmodderanchor/simplebedrockmodel/v2/common/model/runtime/BakedModelInstance;Lcom/maydaymemory/mae/basic/Pose;Lorg/ywzj/vehicle/client/render/animation/context/BaseAnimationContext$RenderContext;)V"
            ),
            remap = false
    )
    private void ywzj_rvp$skipLodAnimation(IAnimationInstance<?> instance,
                                           float pPartialTick,
                                           BakedModelInstance modelInstance,
                                           Pose basePose,
                                           RenderContext renderContext) {
        // 复用既有动画转发点，热缓冲只读取同车同实例的姿态；缺少主画面记录时仍按本体流程求姿。
        if (ywzj_rvp$lodState != null && ywzj_rvp$lodState.instance == modelInstance) {
            var pose = ywzj_rvp$lodState.pose;
            if (pose != null && !RVP_AnimationPose.reusesThermalPose(instance, modelInstance)) {
                pose.apply(instance, pPartialTick, renderContext);
            }
        } else if (!RVP_AnimationPose.reusesThermalPose(instance, modelInstance)) {
            RVP_AnimationPose.apply(instance, pPartialTick, modelInstance, basePose, renderContext);
        }
    }
}
