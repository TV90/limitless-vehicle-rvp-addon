package org.ywzj.rvp.client.render;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.maydaymemory.mae.basic.Pose;
import org.ywzj.vehicle.api.animation.IAnimationEntity;
import org.ywzj.vehicle.api.animation.IAnimationInstance;
import org.ywzj.vehicle.client.render.animation.VehicleAnimationInstance;
import org.ywzj.vehicle.client.render.animation.context.BaseAnimationContext.RenderContext;
import org.ywzj.vehicle.client.render.animation.context.EntityContext;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import static org.ywzj.vehicle.client.render.animation.util.PoseBlenders.BLENDER;

/** 对应本体 1.0.0 的动画姿态入口，供远距代理、工作台预览和 LOD 转发复用。 */
public final class RVP_AnimationPose {
    private RVP_AnimationPose() {}

    /** 从载具解析主模型或座舱动画实例，并按本体流程写入模型姿态。 */
    public static void apply(AbstractVehicle vehicle, float partialTick, BakedModelInstance modelInstance,
                             boolean isCabinView) {
        if (!(vehicle instanceof IAnimationEntity<?, ?> animationEntity)
                || !(animationEntity.getAnimationInstance() instanceof VehicleAnimationInstance<?> instance)) {
            return;
        }
        if (isCabinView) {
            instance = instance.getCabinAnimationInstance();
        }
        apply(instance, partialTick, modelInstance, modelInstance.getBindPose(), null);
    }

    /** 与本体渲染入口一致：设置脚本渲染上下文、推进动画并混合基础姿态。 */
    public static void apply(IAnimationInstance<?> instance, float partialTick, BakedModelInstance modelInstance,
                             Pose basePose, RenderContext renderContext) {
        if (instance == null) {
            return;
        }
        try (var ignored = instance.getContext().pushRenderContext(renderContext, partialTick)) {
            instance.tick();
            modelInstance.applyPose(BLENDER.blend(basePose, instance.getCurrentPose()));
        }
    }

    /** 热成像重绘复用主画面姿态前，从已解析实例反查载具与座舱标记。 */
    public static boolean reusesThermalPose(IAnimationInstance<?> instance, BakedModelInstance modelInstance) {
        if (instance == null || !(instance.getContext() instanceof EntityContext<?, ?> entityContext)
                || !(entityContext.getEntity() instanceof AbstractVehicle vehicle)
                || !(vehicle instanceof IAnimationEntity<?, ?> animationEntity)
                || !(animationEntity.getAnimationInstance() instanceof VehicleAnimationInstance<?> main)) {
            return false;
        }
        return RVP_ThermalVehicleFrame.reuseAnimation(vehicle, modelInstance,
                main.getCabinAnimationInstance() == instance);
    }
}
