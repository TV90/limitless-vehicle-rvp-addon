package org.ywzj.rvp.client.render;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.ywzj.rvp.mixin.accessor.TrackSegmentAccessor;

import java.util.List;

/** 一条履带的局部姿态与采样工作区。生命周期由本体的 TrackPath 实例决定。 */
public final class RVP_TrackPoses {
    /** 在本体完成悬挂插值与相位推进后读取，路径本身不由渲染器改写。 */
    public interface Path {
        List<TrackSegmentAccessor> rvp$segments();
        double rvp$length();
        int rvp$linkCount();
        double rvp$spacing();
        double rvp$phase();
        Vec3 rvp$planeNormal();
        RVP_TrackPoses rvp$poses();
    }

    /** 只保留链板相对车体的变换，不保留镜头、世界矩阵、光照或渲染缓冲。 */
    static final class Link {
        /** 在局部坐标内保持双精度，交给当前 PoseStack 时再转换。 */
        final Vector3d position = new Vector3d();
        /** 与本体一样用单精度四元数提交旋转。 */
        final Quaternionf rotation = new Quaternionf();
    }

    /** 三路游标及计算工作区，本侧每次重算都从段首开始。 */
    private final RVP_TrackSampler sampler = new RVP_TrackSampler();
    /** 数组长度就是本次链板数，节数变化时重新分配。 */
    private Link[] links = new Link[0];
    /** 本体每次重建都替换不可变段列表，按引用判断，避免遍历比较。 */
    private List<TrackSegmentAccessor> segments;
    /** 最近一次完整计算使用的模型身份，资源替换后强制重算。 */
    private Object model;
    /** 绑定姿态的平面法线。 */
    private Vec3 normal;
    /** 当前平滑路径的总长，单位为格。 */
    private double length;
    /** 相邻链板的距离，单位为格。 */
    private double spacing;
    /** 当前首节相位，单位为格。 */
    private double phase;

    /** 所有输入精确相同时复用，不能以车速或近似相等判断停车。 */
    Link[] resolve(Path path, Object currentModel) {
        // 读取本次实际路径。静止时也必须观察悬挂引起的分段变化。
        var current = path.rvp$segments();
        Vec3 plane = path.rvp$planeNormal();
        int count = path.rvp$linkCount();
        double total = path.rvp$length(), step = path.rvp$spacing(), offset = path.rvp$phase();
        if (current.isEmpty() || count <= 0 || !(total > 0) || !Double.isFinite(total)
                || !(step > 0) || !Double.isFinite(step) || !Double.isFinite(offset)) return null;
        if (segments == current && model == currentModel && normal == plane && links.length == count
                && length == total && spacing == step && phase == offset) return links;

        // 同长度新曲线也需要重新采样，容量只受实际节数影响。
        if (links.length != count) {
            links = new Link[count];
            for (int i = 0; i < count; i++) links[i] = new Link();
        }
        // 清除上次命中标识，完整写完本圈后再发布，避免部分结果被复用。
        segments = null;
        sampler.reset(current, total, plane);
        for (int i = 0; i < count; i++) {
            // 保留本体的乘加顺序，使用每块链板自己的可写位置和四元数。
            sampler.sample(offset + i * step, step, links[i]);
        }
        model = currentModel;
        normal = plane;
        length = total;
        spacing = step;
        phase = offset;
        segments = current;
        return links;
    }
}
