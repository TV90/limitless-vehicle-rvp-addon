package org.ywzj.rvp.client.render;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BoneState;
import org.ywzj.vehicle.api.animation.IAnimationInstance;
import org.ywzj.vehicle.client.render.animation.context.BaseAnimationContext.RenderContext;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import org.ywzj.vehicle.vehicle.part.LightUnit;

import java.util.ArrayList;
import java.util.HashSet;

/** 动画和脚本的索引来自主模。只在切档时匹配同名骨，逐帧复用一次求姿结果，不绘制主模。 */
public final class RVP_LodPose {
    /** 源实例保持脚本操作、隐藏与本体动画一致。 */
    private final BakedModelInstance source;
    /** 两端使用相同的活动骨层级和枢轴。无对应骨的低模静态装饰保留自身姿态。 */
    private final Pair[] pairs;
    /** 远模灯罩直接使用全亮标记，无需额外绘制灯束或几何。 */
    private final Lamp[] lamps;
    private record Lamp(int index, BoneState bone) {}

    private record Pair(BoneState from, BoneState to, boolean partControlled) {
        void copy() {
            // 平移取相对绑定点的增量，兼容烘焙时折叠无动画父骨造成的局部坐标差。
            to.x = to.definition().bindX() + (from.x - from.definition().bindX());
            to.y = to.definition().bindY() + (from.y - from.definition().bindY());
            to.z = to.definition().bindZ() + (from.z - from.definition().bindZ());
            to.rotation.set(from.rotation);
            to.rotationInEuler.set(from.rotationInEuler);
            to.xScale = from.xScale;
            to.yScale = from.yScale;
            to.zScale = from.zScale;
            // 本体已在目标实例上按部件脱离状态写入 visible，同一帧不得重新点亮脱离骨。
            to.visible = from.visible && (!partControlled || to.visible);
            to.illuminated = from.illuminated;
        }
    }

    /** 换涂装会重建主模实例，即使换回同一张贴图也不能复用之前的骨引用。 */
    boolean usesSource(BakedModelInstance current) {
        return source == current;
    }

    RVP_LodPose(AbstractVehicle vehicle, BakedModelInstance source, BakedModelInstance target) {
        this.source = source;
        var partBones = new HashSet<String>();
        if (!vehicle.remote) {
            for (var unit : vehicle.getPartUnits()) {
                if (unit.getRenderBoneName() != null) partBones.add(unit.getRenderBoneName());
            }
        }
        var matched = new ArrayList<Pair>();
        for (var bone : target.getBoneIndexes()) {
            var from = source.getBone(bone.name());
            if (from != null) matched.add(new Pair(from, bone, partBones.contains(bone.name())));
        }
        pairs = matched.toArray(Pair[]::new);
        var lenses = new ArrayList<Lamp>();
        for (var part : vehicle.getPartUnits()) {
            if (part instanceof LightUnit light) {
                var lens = target.getBone("light_" + light.getId());
                if (lens != null) lenses.add(new Lamp(light.getIndex(), lens));
            }
        }
        lamps = lenses.toArray(Lamp[]::new);
    }

    /** 本地渲染沿用原动画上下文。 */
    public void apply(IAnimationInstance<?> animation, float partialTick, RenderContext context) {
        RVP_AnimationPose.apply(animation, partialTick, source, source.getBindPose(), context);
        copy();
        if (lamps.length != 0 && animation != null && animation.getContext()
                instanceof org.ywzj.vehicle.client.render.animation.context.EntityContext<?, ?> contextEntity
                && contextEntity.getEntity() instanceof AbstractVehicle vehicle) updateLights(vehicle);
    }

    /** 远端代理已经写入服务端快照，只推进显示控制器。 */
    public void applyRemote(AbstractVehicle proxy) {
        RVP_AnimationPose.apply(proxy, 1.0F, source, false);
        copy();
        updateLights(proxy);
    }

    private void updateLights(AbstractVehicle vehicle) {
        for (var lamp : lamps) {
            if (vehicle.getPartUnit(lamp.index).orElse(null) instanceof LightUnit light) {
                lamp.bone.illuminated = light.isActive();
            }
        }
    }

    private void copy() {
        for (Pair pair : pairs) pair.copy();
    }
}
