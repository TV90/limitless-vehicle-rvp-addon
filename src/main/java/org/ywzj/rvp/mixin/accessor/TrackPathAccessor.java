package org.ywzj.rvp.mixin.accessor;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.ywzj.rvp.client.render.RVP_TrackPoses;

import java.util.List;

/** 只读本体已更新悬挂并推进动画的单侧履带，保留本体确定的节距和绕行方向。 */
@Mixin(targets = "org.ywzj.vehicle.vehicle.part.TrackUnit$TrackPath", remap = false)
public abstract class TrackPathAccessor implements RVP_TrackPoses.Path {
    /** 仅属于这一条路径。路径随部件销毁时一同释放，不建立全局车辆索引。 */
    @Unique private RVP_TrackPoses rvp$localPoses;

    @Override
    public RVP_TrackPoses rvp$poses() {
        // 首次实际绘制时才为本侧分配姿态区。
        if (rvp$localPoses == null) rvp$localPoses = new RVP_TrackPoses();
        return rvp$localPoses;
    }

    /** 本次曲线重建后实际使用的分段，有别于结构模型的原始折线。 */
    @Accessor("segments") public abstract List<TrackSegmentAccessor> rvp$segments();

    /** 当前平滑曲线总长，单位为格。 */
    @Accessor("length") public abstract double rvp$length();

    /** 由绑定姿态确定的链板数。 */
    @Accessor("linkCount") public abstract int rvp$linkCount();

    /** 当前曲线上的实际节距，单位为格。 */
    @Accessor("spacing") public abstract double rvp$spacing();

    /** 本侧首节沿曲线的距离，单位为格。 */
    @Accessor("phase") public abstract double rvp$phase();

    /** 由绑定路径绕行方向确定的平面法线。 */
    @Accessor("planeNormal") public abstract Vec3 rvp$planeNormal();
}
