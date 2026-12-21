package org.ywzj.rvp.client.gui;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedBedrockModel;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** 以回放中的骨骼姿态求弹体局部 +Z 最前点，单位为格。 */
final class RVP_ProjectileTip {
    private RVP_ProjectileTip() {}

    /** incoming 指向来袭起点。把局部 -Z 朝向起点，再沿弹轴回退到弹尖与回放点重合。 */
    static void align(PoseStack pose, Vector3f incoming, float tip) {
        if (incoming.lengthSquared() > 1e-8f) {
            pose.mulPose(new Quaternionf().rotateTo(0, 0, -1, incoming.x, incoming.y, incoming.z));
        }
        pose.translate(0, 0, -tip);
    }

    /** 遍历模型的网格和方块顶点，对挂在骨骼上的部分应用当前姿态。 */
    static float offset(BakedBedrockModel model, BakedModelInstance pose, float fallback) {
        float tip = Float.NEGATIVE_INFINITY;
        for (var part : model.chunks()) {
            Matrix4fc transform = part.isRootAttached() ? null : pose.getGlobalTransform(part.attachBoneIndex());
            if (part.hasVertices()) tip = furthestZ(part.vertices().positions(), transform, tip);
            if (part.hasQuads()) tip = furthestZ(part.quads().positions(), transform, tip);
        }
        return Float.isFinite(tip) ? tip : fallback;
    }

    static float furthestZ(float[] xyz, Matrix4fc transform, float tip) {
        for (int i = 0; i < xyz.length; i += 3) {
            float z = transform == null ? xyz[i + 2]
                    : transform.m02() * xyz[i] + transform.m12() * xyz[i + 1]
                    + transform.m22() * xyz[i + 2] + transform.m32();
            if (Float.isFinite(z)) tip = Math.max(tip, z);
        }
        return tip;
    }
}
