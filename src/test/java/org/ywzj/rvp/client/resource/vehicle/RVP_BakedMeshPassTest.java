package org.ywzj.rvp.client.resource.vehicle;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.*;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.phys.AABB;
import org.joml.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RVP_BakedMeshPassTest {
    record Submission(BakedGeometryChunk chunk, Matrix4f pose, Matrix3f normal, int light) { }

    private static List<Submission> read(RVP_BakedMeshPass.Prepared prepared, int light, boolean cubes) {
        List<Submission> result = new ArrayList<>();
        RVP_BakedMeshPass.Sink record = (chunk, pose, value) -> result.add(
                new Submission(chunk, new Matrix4f(pose.last().pose()), new Matrix3f(pose.last().normal()), value));
        if (cubes) prepared.cubes(light, record);
        else prepared.meshes(light, record);
        return result;
    }

    @Test
    void sharesChunksButKeepsNestedAnimationVisibilityAndLightingIdenticalToSbm() {
        RecordingModel model = new RecordingModel();
        RVP_BakedMeshPass pass = new RVP_BakedMeshPass(model);
        BakedModelInstance a = model.createInstance(), b = model.createInstance();
        a.getBone(0).rotation.rotateY(0.9F);
        a.getBone(1).rotation.rotateX(-0.4F);
        a.getBone(1).illuminated = true;
        b.getBone(0).rotation.rotateY(-1.2F);
        b.getBone(1).visible = false;
        for (BakedModelInstance instance : List.of(a, b, a)) {
            List<Submission> actual;
            PoseStack stack = new PoseStack();
            stack.translate(500, 100, 100);
            stack.mulPoseMatrix(new Matrix4f().scaling(30, 30, -30));
            Matrix4f before = new Matrix4f(stack.last().pose());
            try (var prepared = pass.prepare(instance, stack, null)) {
                assertFalse(prepared.hasCubes());
                actual = read(prepared, 32, false);
            }
            model.expected.clear();
            model.renderBoneTree(instance, stack, null, 32, 0, 1, 1, 1, 1, false);
            assertEquals(model.expected.size(), actual.size());
            for (int i = 0; i < actual.size(); i++) {
                Submission expected = model.expected.get(i), got = actual.get(i);
                assertSame(expected.chunk(), got.chunk(), "必须共享原始 chunk，不能为回放克隆顶点");
                assertEquals(expected.pose(), got.pose());
                assertEquals(expected.normal(), got.normal());
                assertEquals(expected.light(), got.light());
            }
            assertTrue(before.equals(stack.last().pose()), "遍历必须恢复调用方姿势栈");
        }
        assertFalse(b.getBone(1).visible, "绘制其它实例不能恢复本实例的损坏隐藏部件");
    }

    @Test
    void failedMeshDrawRestoresNestedPoseStack() {
        RecordingModel model = new RecordingModel();
        PoseStack stack = new PoseStack();
        RVP_BakedMeshPass pass = new RVP_BakedMeshPass(model);
        BakedModelInstance instance = model.createInstance();
        try (var outer = pass.prepare(instance, stack, null)) {
            List<Submission> before = read(outer, 32, false);
            instance.getBone(0).rotation.rotateY(1.3F);
            assertThrows(IllegalStateException.class, () -> {
                try (var nested = pass.prepare(instance, stack, null)) {
                    assertNotSame(outer, nested);
                    nested.meshes(32, (chunk, pose, light) -> {
                        if (chunk.attachBoneIndex() == 2) throw new IllegalStateException("draw");
                    });
                }
            });
            assertEquals(before, read(outer, 32, false));
        }
        assertTrue(stack.clear());
        assertTrue(stack.last().pose().equals(new Matrix4f()));
    }

    @Test
    void pairedPassReusesExactVisiblePosesButRecomputesLightAndExpiresNextFrame() {
        RecordingModel model = new RecordingModel();
        RVP_BakedMeshPass pass = new RVP_BakedMeshPass(model);
        BakedModelInstance[] instances = new BakedModelInstance[12];
        Object[] keys = new Object[12];
        List<List<Submission>> expected = new ArrayList<>();
        PoseStack stack = new PoseStack();
        for (int i = 0; i < instances.length; ++i) {
            stack.translate(.301F, -.02F, .8F);
            BakedModelInstance instance = instances[i] = model.createInstance();
            instance.getBone(0).rotation.rotateX(.24F * i);
            instance.getBone(1).illuminated = true;
            instance.getBone(2).visible = (i & 1) == 0;
            // 世界本身可能全亮。热重绘只应让自发光子树保持全亮。
            try (var world = pass.prepare(instance, stack, keys[i] = new Object())) {
                assertTrue(read(world, LightTexture.FULL_BRIGHT, false).stream()
                        .allMatch(s -> s.light() == LightTexture.FULL_BRIGHT));
            }
            model.expected.clear();
            model.renderBoneTree(instance, stack, null, 17, 0, 1, 1, 1, 1, false);
            expected.add(List.copyOf(model.expected));
            instance.getBone(0).visible = false;
        }
        for (int i = instances.length - 1; i >= 0; --i) {
            // 两次绘制间插入其它相机以及骨骼变化，只有同一次配对应看到原始几何。
            try (var preview = pass.prepare(instances[i], stack, null)) {
                assertEquals(1, read(preview, 17, false).size());
            }
            try (var heat = pass.prepare(instances[i], stack, keys[i])) {
                assertEquals(expected.get(i), read(heat, 17, false));
            }
            try (var next = pass.prepare(instances[i], stack, new Object())) {
                assertEquals(1, read(next, 17, false).size());
            }
        }
    }

    @Test
    void mixedBoneSubmitsBothMaterialsOnceAndSkipsHiddenCubes() {
        var cube = new BakedQuadData(new float[12], new float[3], new float[8], 1);
        var mixed = new BakedGeometryChunk(1, cube, RecordingModel.chunk(1).vertices(), new String[]{"b1"});
        RecordingModel model = new RecordingModel(mixed);
        RVP_BakedMeshPass pass = new RVP_BakedMeshPass(model);
        BakedModelInstance instance = model.createInstance();
        PoseStack stack = new PoseStack();
        for (boolean visible : new boolean[]{true, false, true}) {
            instance.getBone(1).visible = visible;
            try (var prepared = pass.prepare(instance, stack, null)) {
                assertEquals(visible, prepared.hasCubes());
                assertTrue(prepared.hasMeshes());
                for (boolean cubes : new boolean[]{true, false}) {
                    model.expected.clear();
                    model.renderBoneTree(instance, stack, null, 48, 0, 1, 1, 1, 1, cubes);
                    assertEquals(model.expected, read(prepared, 48, cubes));
                }
            }
        }
    }

    /** 用 SBM 自己的公开遍历记录作为对照，避免测试仅重复新实现。 */
    static final class RecordingModel extends BakedBedrockModel {
        final List<Submission> expected = new ArrayList<>();
        RecordingModel() { this(chunk(1)); }
        RecordingModel(BakedGeometryChunk middle) {
            super(new BakedBoneDefinition[]{bone(0, -1, new int[]{1}), bone(1, 0, new int[]{2}), bone(2, 1, new int[0])},
                    Map.of("b0", 0, "b1", 1, "b2", 2),
                    new BakedGeometryChunk[]{chunk(-1), chunk(0), middle, chunk(2)},
                    new BoneLocator[0], Map.of(), new QueryTransform[0], Map.of(), null, new AABB(0, 0, 0, 2, 2, 2));
        }
        @Override
        public void renderChunkForPass(BakedGeometryChunk chunk, PoseStack pose, VertexConsumer consumer,
                                       int light, int overlay, float r, float g, float b, float a,
                                       boolean quadsPass, boolean skipCull) {
            if (quadsPass ? chunk.hasQuads() : chunk.hasVertices()) expected.add(new Submission(chunk,
                    new Matrix4f(pose.last().pose()), new Matrix3f(pose.last().normal()), light));
        }
        static BakedBoneDefinition bone(int index, int parent, int[] children) {
            Matrix4f folded = new Matrix4f().translate(0.2F, 1.3F, -0.1F).rotateZ(0.2F);
            return new BakedBoneDefinition("b" + index, index, parent, children,
                    0.3F, 0.4F, 0.5F, 0, 2, 0, null, null,
                    folded, new Matrix3f(folded), new Quaternionf(), new Vector3f(), true, true);
        }
        static BakedGeometryChunk chunk(int index) {
            return new BakedGeometryChunk(index, null, new BakedVertexData(
                    new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0}, new float[]{0, 0, 1, 0, 0, 1, 0, 0, 1},
                    new float[]{0, 0, 1, 0, 0, 1}, 3), new String[]{"b" + index});
        }
    }
}
