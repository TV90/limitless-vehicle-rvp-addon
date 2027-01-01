package org.ywzj.rvp.client.render;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Vector3d;
import org.ywzj.rvp.mixin.accessor.TrackSegmentAccessor;

import java.util.List;

/** 单侧履带顺序查找。只在重算一圈姿态时使用，所有中间量均为本侧私有。 */
final class RVP_TrackSampler {
    /** 本体 TrackPath.rebuild 生成的只读分段。 */
    private List<TrackSegmentAccessor> segments;
    /** 当前路径一圈的长度，开放路径同样沿用本体的取模规则。 */
    private double length;
    /** 本体绑定路径的平面法线，不根据变形后的悬挂点重新推断。 */
    private Vec3 planeNormal;
    /** 累加和逐段扣减的舍入误差上界，仅在端点归属可能不同处复核。 */
    private double roundoff;
    /** 三个查询序列各自递增并独立回绕，不能共用一个游标。 */
    private final Cursor center = new Cursor();
    /** 中心之前半节。 */
    private final Cursor previous = new Cursor();
    /** 中心之后半节。 */
    private final Cursor next = new Cursor();
    /** 前半节坐标。 */
    private final Vector3d before = new Vector3d();
    /** 后半节坐标。 */
    private final Vector3d after = new Vector3d();
    /** 当前采样的单位切线。下一次采样会覆盖。 */
    final Vector3d tangent = new Vector3d();
    /** 当前采样的单位内法线。下一次采样会覆盖。 */
    final Vector3d inwardNormal = new Vector3d();
    /** 当前链板的局部右轴。 */
    private final Vector3d right = new Vector3d();
    /** 原旋转矩阵的三个列向量依次为右、上、前。 */
    private final Matrix3f rotation = new Matrix3f();

    void reset(List<TrackSegmentAccessor> segments, double length, Vec3 planeNormal) {
        this.segments = segments;
        this.length = length;
        this.planeNormal = planeNormal;
        this.roundoff = Math.ulp(length) * (segments.size() + 1) * 2;
        center.reset();
        previous.reset();
        next.reset();
    }

    void sample(double distance, double spacing, RVP_TrackPoses.Link out) {
        // 与本体 TrackPath.sample 使用相同的三个距离，不假设相邻两次半节加减逐位相等。
        Vec3 middle = center.at(distance, out.position);
        previous.at(distance - spacing * 0.5, before);
        next.at(distance + spacing * 0.5, after);
        after.sub(before, tangent);
        if (squared(tangent) <= 1.0E-8) tangent.set(middle.x, middle.y, middle.z);
        else normalize(tangent);

        // 保留 Vec3 的叉积与退化轴选择，不引入融合乘加或近似归一化。
        cross(planeNormal.x, planeNormal.y, planeNormal.z, tangent.x, tangent.y, tangent.z, inwardNormal);
        if (squared(inwardNormal) <= 1.0E-8) {
            boolean vertical = Math.abs(tangent.y) < 0.9;
            double dot = vertical ? tangent.y : tangent.z;
            inwardNormal.set(0 - tangent.x * dot, (vertical ? 1 : 0) - tangent.y * dot,
                    (vertical ? 0 : 1) - tangent.z * dot);
        }
        normalize(inwardNormal);

        // 与 TrackUnit.trackRotation 一致，前轴为负切线，完成双精度运算后再转单精度。
        cross(inwardNormal.x, inwardNormal.y, inwardNormal.z, -tangent.x, -tangent.y, -tangent.z, right);
        normalize(right);
        rotation.set((float) right.x, (float) right.y, (float) right.z,
                (float) inwardNormal.x, (float) inwardNormal.y, (float) inwardNormal.z,
                (float) -tangent.x, (float) -tangent.y, (float) -tangent.z);
        out.rotation.setFromNormalized(rotation);
    }

    private static void cross(double x, double y, double z, double u, double v, double w, Vector3d dest) {
        dest.set(y * w - z * v, z * u - x * w, x * v - y * u);
    }

    private static double squared(Vector3d v) {
        return v.x * v.x + v.y * v.y + v.z * v.z;
    }

    private static void normalize(Vector3d v) {
        // 与 Vec3.normalize 保持相同的长度阈值和逐分量除法。
        double norm = Math.sqrt(squared(v));
        if (norm < 1.0E-4) v.zero();
        else v.set(v.x / norm, v.y / norm, v.z / norm);
    }

    private final class Cursor {
        /** 该序列最后命中的分段下标。 */
        private int index;
        /** 从路径首端沿实际分段累加到本段起点的距离。 */
        private double start;

        private void reset() {
            index = 0;
            start = 0;
        }

        /** 将插值位置写入指定向量，并返回所属段的原始切线。 */
        private Vec3 at(double distance, Vector3d out) {
            double d = distance % length;
            if (d < 0) d += length;
            if (d < start) reset();
            while (index < segments.size()) {
                // 只访问当前段及新跨过的段，沿用本体段长和严格小于的端点语义。
                var segment = segments.get(index);
                double end = start + segment.rvp$length();
                if (d < end) {
                    // 恰在端点附近时，逐段相减与 d - start 可能落入不同段。
                    if ((index > 0 && d - start <= roundoff) || end - d <= roundoff) return exact(d, out);
                    return interpolate(segment, d - start, out);
                }
                start = end;
                index++;
            }
            // 极小负距离取模再加一圈可能舍入为总长。按本体末段规则处理。
            return exact(d, out);
        }

        private Vec3 exact(double remaining, Vector3d out) {
            for (var segment : segments) {
                // 复现本体 positionAt 的扣减次序，连同退化时的切线一起选取。
                if (remaining < segment.rvp$length()) return interpolate(segment, remaining, out);
                remaining -= segment.rvp$length();
            }
            var last = segments.get(segments.size() - 1);
            Vec3 end = last.rvp$end();
            out.set(end.x, end.y, end.z);
            return last.rvp$tangent();
        }

        private Vec3 interpolate(TrackSegmentAccessor segment, double offset, Vector3d out) {
            // 从原始端点插值，保持本体的除法及 Vec3.lerp 顺序。
            double progress = offset / segment.rvp$length();
            Vec3 a = segment.rvp$start(), b = segment.rvp$end();
            out.set(Mth.lerp(progress, a.x, b.x), Mth.lerp(progress, a.y, b.y), Mth.lerp(progress, a.z, b.z));
            return segment.rvp$tangent();
        }
    }
}
