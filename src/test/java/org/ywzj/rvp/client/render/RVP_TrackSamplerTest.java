package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.mixin.accessor.TrackSegmentAccessor;
import org.ywzj.vehicle.vehicle.part.TrackUnit;

import java.lang.reflect.Method;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 用合成几何直接对照本体私有采样和旋转方法。L1 不依赖游戏世界或 Mixin 织入。 */
class RVP_TrackSamplerTest {
    /** 起点、终点、切线和段长均取自本体构造的曲线，不在测试中复制曲线细分算法。 */
    private record Segment(Vec3 rvp$start, Vec3 rvp$end, Vec3 rvp$tangent, double rvp$length)
            implements TrackSegmentAccessor {}

    /** 仅在测试中统计分段读取次数，包括回绕和端点复核。 */
    private static final class Segments extends AbstractList<TrackSegmentAccessor> {
        /** 本次输入的真实平滑分段。 */
        private final List<Segment> data = new ArrayList<>();
        /** 对照一圈中的分段访问量。 */
        private int visits;

        @Override public TrackSegmentAccessor get(int index) {
            visits++;
            return data.get(index);
        }

        @Override public int size() {
            return data.size();
        }
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    /** 以合成路径直接调用当前本体，逐节核对三向量和最终位置、法线矩阵。 */
    private static void compare(List<Vec3> points, int count, double phase, boolean boundaries)
            throws ReflectiveOperationException {
        var type = Class.forName(TrackUnit.class.getName() + "$TrackPath");
        var constructor = type.getDeclaredConstructor(List.class, List.class);
        constructor.setAccessible(true);
        Object path = constructor.newInstance(points, List.of());
        double length = (double) field(path, "length");
        // 由本体按照绑定曲线确定实际节距。
        Method configure = type.getDeclaredMethod("setModuleLength", double.class);
        configure.setAccessible(true);
        configure.invoke(path, length / count);
        double spacing = (double) field(path, "spacing");
        var segments = new Segments();
        for (var s : (List<?>) field(path, "segments")) {
            segments.data.add(new Segment((Vec3) field(s, "start"), (Vec3) field(s, "end"),
                    (Vec3) field(s, "tangent"), (double) field(s, "length")));
        }
        // 只读原分段、长度和平面法线，查询序列从独立游标开始。
        var sampler = new RVP_TrackSampler();
        sampler.reset(segments, length, (Vec3) field(path, "planeNormal"));
        var actual = new RVP_TrackPoses.Link();
        Method reference = type.getDeclaredMethod("sample", double.class);
        reference.setAccessible(true);
        Method rotation = TrackUnit.class.getDeclaredMethod("trackRotation", reference.getReturnType());
        rotation.setAccessible(true);
        List<Double> queries = new ArrayList<>();
        if (boundaries) {
            double end = 0;
            queries.add(-Double.MIN_VALUE);
            queries.add(0.0);
            for (var s : segments.data) {
                end += s.rvp$length();
                queries.add(Math.nextDown(end));
                queries.add(end);
                queries.add(Math.nextUp(end));
            }
        } else {
            for (int i = 0; i < count; i++) queries.add(phase * length + i * spacing);
        }
        for (double d : queries) {
            // 原方法独立执行三次从首段扣减，作为新游标查找的对照。
            Object expected = reference.invoke(path, d);
            // 连续写同一工作区，核对前一节没有残留。
            sampler.sample(d, spacing, actual);
            Vec3 point = (Vec3) field(expected, "position");
            assertVector(point, actual.position);
            assertVector((Vec3) field(expected, "tangent"), sampler.tangent);
            assertVector((Vec3) field(expected, "inwardNormal"), sampler.inwardNormal);
            var oldPose = pose(point, (Quaternionf) rotation.invoke(null, expected));
            // 使用生产渲染器的轴向约定构造矩阵。
            var newPose = pose(new Vec3(actual.position.x, actual.position.y, actual.position.z), actual.rotation);
            assertTrue(oldPose.pose().equals(newPose.pose(), 1.0E-6f), "位置矩阵偏差，距离 " + d);
            assertTrue(oldPose.normal().equals(newPose.normal(), 1.0E-6f), "法线矩阵偏差，距离 " + d);
        }
        if (!boundaries && count > 10) {
            // 每个序列最多越过两遍路径，每个查询还需访问一次命中段。
            assertTrue(segments.visits <= 6 * segments.size() + 3 * count, "分段访问次数 " + segments.visits);
        }
    }

    private static void assertVector(Vec3 expected, Vector3d actual) {
        assertEquals(expected.x, actual.x, 1.0E-9);
        assertEquals(expected.y, actual.y, 1.0E-9);
        assertEquals(expected.z, actual.z, 1.0E-9);
    }

    /** 合成单侧路径，可独立指定相位、节数、节距、分段、总长和法线。 */
    private record Path(Segments rvp$segments, double rvp$length, int rvp$linkCount, double rvp$spacing,
                        double rvp$phase, Vec3 rvp$planeNormal, RVP_TrackPoses rvp$poses)
            implements RVP_TrackPoses.Path {}

    private static Segments straight() {
        var segments = new Segments();
        segments.data.add(new Segment(Vec3.ZERO, new Vec3(0, 0, 4), new Vec3(0, 0, 1), 4));
        return segments;
    }

    @Test
    void unsupportedPathDoesNotTouchCallerStack() {
        var poses = new PoseStack();
        var parent = poses.last();
        // 无路径和无有效几何都应在首次提交前回退。
        assertFalse(RVP_TrackRenderer.render(new Object(), null, poses, null, 0));
        var empty = new Path(new Segments(), 0, 0, 0, 0, Vec3.ZERO, new RVP_TrackPoses());
        assertFalse(RVP_TrackRenderer.render(empty, null, poses, null, 0));
        assertSame(parent, poses.last());
        assertTrue(poses.clear());
    }

    @Test
    void plainStackRestoresParentWhenLinkTransformThrows() {
        var failure = new IllegalStateException("模拟链板变换中断");
        var poses = new PoseStack() {
            @Override public void mulPose(Quaternionf rotation) {
                super.mulPose(rotation);
                throw failure;
            }
        };
        poses.pushPose();
        poses.translate(4, -2, 1);
        var parent = poses.last();
        var oldPose = new org.joml.Matrix4f(parent.pose());
        var oldNormal = new org.joml.Matrix3f(parent.normal());
        var path = new Path(straight(), 4, 8, .5, .25, new Vec3(1, 0, 0), new RVP_TrackPoses());
        // 未织入 Embeddium 的 L1 环境仍走原版栈，变换异常不得吞掉或污染外层绘制。
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> RVP_TrackRenderer.render(path, null, poses, null, 0)));
        assertSame(parent, poses.last());
        assertEquals(oldPose, parent.pose());
        assertEquals(oldNormal, parent.normal());
        poses.popPose();
        assertTrue(poses.clear());
    }

    @Test
    void poseCacheReusesOnlyExactLocalInputsAndResetsAtRebuild() {
        var first = straight();
        var second = straight();
        var normal = new Vec3(1, 0, 0);
        var model = new Object();
        var cache = new RVP_TrackPoses();
        var parked = new Path(first, 4, 8, .5, .25, normal, cache);
        // 同一路径的多视图绘制不应再读分段。
        var links = cache.resolve(parked, model);
        int reads = first.visits;
        assertTrue(reads > 0);
        assertSame(links, cache.resolve(parked, model));
        assertEquals(reads, first.visits);
        var position = links[0].position;
        var rotation = links[0].rotation;
        for (double phase : new double[]{Math.nextUp(.25), 3.9, .01, .25}) {
            // 微小相位、倒车回绕和恢复亦要重算，同时复用原数组、向量和四元数。
            var moving = new Path(first, 4, 8, .5, phase, normal, cache);
            assertSame(links, cache.resolve(moving, model));
            assertTrue(first.visits > reads);
            reads = first.visits;
            assertSame(position, links[0].position);
            assertSame(rotation, links[0].rotation);
            assertEquals(phase, position.z);
        }
        // 同长新曲线、模型替换、法线、间距、长度和节数变化分别使缓存失效。
        var rebuilt = new Path(second, 4, 8, .5, .25, normal, cache);
        assertSame(links, cache.resolve(rebuilt, model));
        assertTrue(second.visits > 0);
        var nextModel = new Object();
        var opposite = new Vec3(-1, 0, 0);
        for (Path path : List.of(rebuilt, new Path(second, 4, 8, .5, .25, opposite, cache),
                new Path(second, 4, 8, .4, .25, opposite, cache),
                new Path(second, 3.2, 8, .4, .25, opposite, cache))) {
            reads = second.visits;
            assertSame(links, cache.resolve(path, nextModel));
            assertTrue(second.visits > reads);
        }
        assertEquals(7, cache.resolve(new Path(second, 3.2, 7, .4, .25, opposite, cache), nextModel).length);
        assertNull(cache.resolve(new Path(second, 0, 7, 0, 0, opposite, cache), nextModel));
    }

    @Test
    void counterRotatingSidesAndRecreatedPartsHaveIndependentStorage() {
        var segments = straight();
        var normal = new Vec3(1, 0, 0);
        var model = new Object();
        var left = new Path(segments, 4, 8, .5, .1, normal, new RVP_TrackPoses());
        var right = new Path(segments, 4, 8, .5, 3.9, normal, new RVP_TrackPoses());
        // 即使共享同一段列表，也必须按路径独立保留局部姿态。
        var a = left.rvp$poses().resolve(left, model);
        var b = right.rvp$poses().resolve(right, model);
        assertNotSame(a[0].rotation, b[0].rotation);
        assertEquals(.1, a[0].position.z);
        assertEquals(3.9, b[0].position.z);
        segments.visits = 0;
        assertSame(a, left.rvp$poses().resolve(left, model));
        assertEquals(0, segments.visits);
        var replacement = new Path(segments, 4, 8, .5, .1, normal, new RVP_TrackPoses());
        assertNotSame(a, replacement.rvp$poses().resolve(replacement, model));
        assertTrue(segments.visits > 0);
    }

    private static PoseStack.Pose pose(Vec3 p, Quaternionf rotation) {
        var poses = new PoseStack();
        poses.translate(p.x, p.y, p.z);
        poses.mulPose(rotation);
        return poses.last();
    }

    private static List<Vec3> loop(double side, double compression) {
        var start = new Vec3(side, .1, -2);
        return List.of(start, new Vec3(side, compression, -.7), new Vec3(side, .07, 1.8),
                new Vec3(side, .8, 2), new Vec3(side, .9, -1.6), start);
    }

    @Test
    void bothSidesAndIndependentWrapsMatchOriginal() throws ReflectiveOperationException {
        for (double phase : new double[]{-.361, 0, .327, .998, 1.431}) {
            compare(loop(1.3, .08), 117, phase, false);
            compare(loop(-1.3, -.21), 113, -phase, false);
        }
    }

    @Test
    void recomputedCurvesAndShortOpenPathsKeepBoundaryOwnership() throws ReflectiveOperationException {
        for (double compression : new double[]{-.4, 0, .26, 0}) {
            compare(loop(1, compression), 97, 0, true);
        }
        compare(List.of(Vec3.ZERO, new Vec3(0, 0, .0000011)), 2, 0, true);
        compare(List.of(Vec3.ZERO, new Vec3(0, .5, 2), new Vec3(0, -.3, 4)), 51, 0, true);
    }

    @Test
    void coincidentHalfStepsAndParallelPlaneNormalKeepFallbackAxes() throws ReflectiveOperationException {
        compare(loop(-1, .3), 1, .5, true);
        compare(List.of(Vec3.ZERO, new Vec3(2, 0, 0)), 1, .25, true);
    }
}
