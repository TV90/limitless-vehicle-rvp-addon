package org.ywzj.rvp.client.render;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.*;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.client.render.RVP_ThermalVehicleFrame.*;

class RVP_ThermalVehicleFrameTest {
    /** 测试只要求实例共享静态几何，不初始化游戏世界或 OpenGL。 */
    private static BakedBedrockModel model(BakedGeometryChunk chunk) {
        return new BakedBedrockModel(new BakedBoneDefinition[0], Map.of(), new BakedGeometryChunk[]{chunk},
                new BoneLocator[0], Map.of(), new QueryTransform[0], Map.of(), null, new AABB(0, 0, 0, 1, 1, 1));
    }

    private static BakedGeometryChunk triangle() {
        return new BakedGeometryChunk(-1, null, new BakedVertexData(
                new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0}, new float[]{0, 0, 1, 0, 0, 1, 0, 0, 1},
                new float[]{0, 0, 1, 0, 0, 1}, 3), new String[0]);
    }

    @Test
    void twelveVehiclesReuseOnlyTheirOwnAnimationAndExactOrigin() {
        BakedBedrockModel model = model(triangle());
        Snapshot[] snapshots = new Snapshot[12];
        BakedModelInstance[] instances = new BakedModelInstance[12];
        Matrix4f[] submitted = new Matrix4f[12];
        PoseStack stack = new PoseStack();
        MultiBufferSource buffers = type -> null;
        for (int i = 0; i < snapshots.length; ++i) {
            stack.last().pose().translation(i * .71F, 2.613F, -6.51F).rotateXYZ(.49F, i * .213F, .032F);
            stack.last().normal().rotationXYZ(.49F, i * .213F, .032F);
            submitted[i] = new Matrix4f(stack.last().pose());
            snapshots[i] = new Snapshot(stack, .37F);
            instances[i] = model.createInstance();
            assertFalse(snapshots[i].reuseAnimation(instances[i], false));
        }
        // 打乱两遍次序并引入一个浮点步长和动画旋转误差，回放应逐位复用主画面。
        for (int i = snapshots.length - 1; i >= 0; --i) {
            stack.last().pose().set(submitted[i]).m32(Math.nextDown(submitted[i].m32())).rotateX(.001F);
            stack.last().normal().identity();
            Matrix4f original = new Matrix4f(stack.last().pose());
            try (var replay = new Scope(null, buffers, snapshots[i], stack)) {
                assertEquals(.37F, replay.partialTick());
                assertEquals(submitted[i], stack.last().pose());
                assertEquals(new Matrix3f().rotationXYZ(.49F, i * .213F, .032F), stack.last().normal());
                assertTrue(snapshots[i].reuseAnimation(instances[i], true));
                assertFalse(snapshots[i].reuseAnimation(instances[(i + 1) % instances.length], true));
                assertFalse(snapshots[i].reuseAnimation(model.createInstance(), true));
            }
            assertEquals(original, stack.last().pose());
            assertEquals(new Matrix3f(), stack.last().normal());
            assertTrue(stack.clear());
        }
    }

    @Test
    void poseSampleIsExclusiveToThePrimaryInstanceAndOnePair() {
        var model = model(triangle());
        var primary = model.createInstance();
        var attachment = model.createInstance();
        var frame = new Snapshot(new PoseStack(), .3F);
        MultiBufferSource source = type -> null;
        Object sample;
        try (var world = new Scope(null, source, frame, null)) {
            assertNull(world.claimPoseSample(primary));
            assertFalse(world.reuseAnimation(primary));
            assertNull(world.claimPoseSample(attachment));
            sample = world.claimPoseSample(primary);
            assertNotNull(sample);
            assertNull(world.claimPoseSample(primary));
        }
        try (var thermal = new Scope(null, source, frame, new PoseStack())) {
            assertNull(thermal.claimPoseSample(primary), "跳过动画入口的 LOD 不得回放主体姿态");
            assertFalse(thermal.reuseAnimation(attachment));
            assertNull(thermal.claimPoseSample(primary));
            assertTrue(thermal.reuseAnimation(primary));
            assertNull(thermal.claimPoseSample(attachment));
            assertSame(sample, thermal.claimPoseSample(primary));
            assertNull(thermal.claimPoseSample(primary));
        }
        var next = new Snapshot(new PoseStack(), .3F);
        next.reuseAnimation(primary, false);
        try (var world = new Scope(null, source, next, null)) {
            assertNotSame(sample, world.claimPoseSample(primary));
        }
    }

    @Test
    void pendingGeometryStaysOnTheSamePathForOneVehicleAndOneFrame() {
        BakedGeometryChunk shared = triangle(), ready = triangle();
        Snapshot a = new Snapshot(new PoseStack(), .7F);
        Snapshot b = new Snapshot(new PoseStack(), .7F);
        MultiBufferSource buffers = type -> null;
        try (var world = new Scope(null, buffers, a, null)) {
            world.fallback(shared);
            assertTrue(world.useStream(shared), "同一主画面重复提交也应沿用首次回退");
        }
        try (var heat = new Scope(null, buffers, a, new PoseStack())) {
            assertTrue(heat.useStream(shared));
            assertFalse(heat.useStream(ready));
            heat.fallback(ready);
            assertFalse(heat.useStream(ready));
        }
        try (var other = new Scope(null, buffers, b, new PoseStack())) {
            assertFalse(other.useStream(shared));
        }
        assertFalse(new Snapshot(new PoseStack(), .7F).useStream(shared));
    }

    @Test
    void nestedExceptionRestoresCallerAndRejectsForeignBuffer() {
        MultiBufferSource outer = type -> null;
        MultiBufferSource inner = type -> null;
        PoseStack stack = new PoseStack();
        Snapshot snapshot = new Snapshot(stack, .4F);
        stack.translate(5, 0, 2);
        Matrix4f before = new Matrix4f(stack.last().pose());
        try (var world = new Scope(null, outer, snapshot, null)) {
            assertSame(world, current(outer));
            assertNull(current(inner));
            assertThrows(IllegalStateException.class, () -> {
                try (var heat = new Scope(null, inner, snapshot, stack)) {
                    assertSame(heat, current(inner));
                    assertNull(current(outer));
                    throw new IllegalStateException("draw");
                }
            });
            assertSame(world, current(outer));
            assertEquals(before, stack.last().pose());
            assertTrue(stack.clear());
        }
        assertNull(current(outer));
    }
}
