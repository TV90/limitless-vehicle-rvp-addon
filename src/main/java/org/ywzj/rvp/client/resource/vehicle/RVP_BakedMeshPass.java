package org.ywzj.rvp.client.resource.vehicle;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedBedrockModel;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedBoneDefinition;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedGeometryChunk;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BoneState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.LightTexture;

import java.util.Arrays;
import java.util.WeakHashMap;

/** 主体只遍历一次可见骨树，按 SBM 原顺序分别提交方块与三角形。仅在渲染线程使用。 */
final class RVP_BakedMeshPass {
    /** 烘焙骨定义；资源重载时随所属模型重建。 */
    private final BakedBoneDefinition[] bones;
    /** 动态骨几何，末槽留给静态根，均为原 chunk 引用。 */
    private final BakedGeometryChunk[] chunks;
    /** 预先筛出含几何的根，保持烘焙时的遍历顺序。 */
    private final int[] roots;
    /** 非配对绘制共用临时空间，每次重新计算。 */
    private final Prepared scratch;
    /** 配对载具各自保留矩阵空间。值不引用实例，卸载实体后不持有其动画或世界。 */
    private final WeakHashMap<BakedModelInstance, Prepared> paired = new WeakHashMap<>();

    @FunctionalInterface
    interface Sink {
        void draw(BakedGeometryChunk chunk, PoseStack pose, int light);
    }

    RVP_BakedMeshPass(BakedBedrockModel model) {
        bones = model.bones();
        roots = Arrays.stream(bones).filter(bone -> bone.parentIndex() < 0
                && (bone.hasVerticesInTree() || bone.hasQuadsInTree())).mapToInt(BakedBoneDefinition::index).toArray();
        chunks = new BakedGeometryChunk[bones.length + 1];
        for (BakedGeometryChunk chunk : model.chunks()) {
            chunks[chunk.isRootAttached() ? bones.length : chunk.attachBoneIndex()] = chunk;
        }
        scratch = new Prepared();
    }

    /** 配对标记每辆车每帧唯一，空标记、换实例、换模型或嵌套提交均重新求姿。 */
    Prepared prepare(BakedModelInstance instance, PoseStack pose, Object sample) {
        Prepared result = sample == null ? scratch : paired.get(instance);
        if (result == null) {
            result = new Prepared();
            paired.put(instance, result);
        }
        if (result.inUse) result = new Prepared();
        if (sample == null || result.sample != sample) {
            result.sample = null;
            result.meshCount = result.cubeCount = 0;
            // 原静态根也要保存矩阵，不能引用稍后会被调用者弹出的栈顶。
            if (chunks[bones.length] != null) result.append(bones.length, pose, false);
            for (int index : roots) result.visit(instance, index, pose, false);
            result.sample = sample;
        }
        result.inUse = true;
        return result;
    }

    /** 仅存一对矩阵与继承的自发光状态。绝对亮度由本次提交决定。 */
    private static final class Part {
        /** 对应骨骼原几何，无自身几何的父骨也能向子骨传递姿态。 */
        final BakedGeometryChunk chunk;
        /** 每次从父骨精确复制矩阵，省去逐骨 pushPose 分配。 */
        final PoseStack pose = new PoseStack();
        /** 当前骨或其祖先开启自发光。 */
        boolean illuminated;

        Part(BakedGeometryChunk chunk) { this.chunk = chunk; }
    }

    final class Prepared implements AutoCloseable {
        /** 按骨索引延迟分配，隐藏子树不占姿态栈。 */
        private final Part[] parts = new Part[chunks.length];
        /** 两种材质只保存可见条目的引用，混合骨只算一次变换。 */
        private final Part[] meshes = new Part[chunks.length], cubes = new Part[chunks.length];
        /** 当前有效前缀，旧帧尾部不参与绘制。 */
        private int meshCount, cubeCount;
        /** 完整计算成功后才发布的同帧标记。 */
        private Object sample;
        /** 嵌套调用不能覆盖外层未提交的姿态。 */
        private boolean inUse;

        private void visit(BakedModelInstance instance, int index, PoseStack parent, boolean illuminated) {
            BakedBoneDefinition def = bones[index];
            if (!def.hasVerticesInTree() && !def.hasQuadsInTree()) return;
            BoneState bone = instance.getBone(index);
            if (bone == null || !bone.visible) return;
            Part part = append(index, parent, illuminated || bone.illuminated);
            // 沿用 SBM 的折叠父骨、旋转、枢轴和缩放，保持原浮点运算顺序。
            bone.translateAndRotateAndScale(part.pose);
            for (int child : def.children()) visit(instance, child, part.pose, part.illuminated);
        }

        private Part append(int index, PoseStack parent, boolean illuminated) {
            Part part = parts[index];
            if (part == null) parts[index] = part = new Part(chunks[index]);
            part.pose.last().pose().set(parent.last().pose());
            part.pose.last().normal().set(parent.last().normal());
            part.illuminated = illuminated;
            if (part.chunk != null) {
                if (part.chunk.hasQuads()) cubes[cubeCount++] = part;
                if (part.chunk.hasVertices()) meshes[meshCount++] = part;
            }
            return part;
        }

        boolean hasCubes() { return cubeCount != 0; }
        boolean hasMeshes() { return meshCount != 0; }
        void cubes(int light, Sink sink) { draw(cubes, cubeCount, light, sink); }
        void meshes(int light, Sink sink) { draw(meshes, meshCount, light, sink); }

        private static void draw(Part[] list, int count, int light, Sink sink) {
            for (int i = 0; i < count; ++i) {
                Part part = list[i];
                sink.draw(part.chunk, part.pose, part.illuminated ? LightTexture.FULL_BRIGHT : light);
            }
        }

        @Override public void close() { inUse = false; }
    }
}
