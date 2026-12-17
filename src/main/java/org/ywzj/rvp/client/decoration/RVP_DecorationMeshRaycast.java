package org.ywzj.rvp.client.decoration;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedBedrockModel;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedGeometryChunk;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedVertexData;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BoneState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.util.VectorUtil;

/**
 * [RVP] 纯 mesh 载具的饰品放置射线：本体 {@code VectorUtil.hitBone} 只做方块（cube）射线，
 * 纯 {@code poly_mesh} 模型没有 cube 几何时返回 null；这里在 cube 未命中时补一遍烘焙
 * {@code BakedGeometryChunk} 三角网格求交（只在饰品物品右键放置那一下执行一次）。
 *
 * <p>坐标系与本体一致：世界射线先按 {@code VectorUtil.hitBone} 的方法变换到载具模型空间，
 * 再逐骨变换到绑定模型空间，与烘焙顶点做 Möller–Trumbore 求交；命中结果换算成与
 * 本体 {@code HitBone} 相同的 {@code baseBoneName}/{@code offsetFromBone}/局部法线旋转，
 * 供原版 {@code ClientDecorationAction} 直接使用。</p>
 */
public final class RVP_DecorationMeshRaycast {
    /** 重心坐标与线段参数的浮点容差，单位无（比例）；用于边界上的三角形命中。 */
    private static final double BARY_EPSILON = 1.0E-7D;
    /** 行列式绝对值下限，无单位；低于按射线与三角形平行处理。 */
    private static final double DET_EPSILON = 1.0E-10D;

    private RVP_DecorationMeshRaycast() {}

    /** 对载具当前动画姿态下的烘焙 poly_mesh 三角形做线段求交；无命中返回 null。 */
    @Nullable
    public static VectorUtil.HitBone raycast(AbstractVehicle vehicle, Vec3 start, Vec3 end, Vec3 forward) {
        if (vehicle == null || start == null || end == null || forward == null) {
            return null;
        }
        // 调用本体现有模型实例入口：纯 mesh 载具在启用 baked 模型时同样存在该实例。
        BakedModelInstance modelInstance = vehicle.getVehicleModelInstance();
        if (modelInstance == null) {
            return null;
        }
        BakedBedrockModel model = modelInstance.baseModel();
        if (model == null) {
            return null;
        }
        // 调用本体姿态四元数并按 VectorUtil.hitBone 同款方式换算模型原点。
        Quaternionf vehicleRotation = vehicle.rotYXZ();
        Vector3f root = vehicle.centerOffset.toVector3f();
        Vector3f rotatedRoot = new Vector3f(root).rotate(vehicleRotation);
        Vec3 vehicleOrigin = vehicle.position().add(
                root.x - rotatedRoot.x, root.y - rotatedRoot.y, root.z - rotatedRoot.z);
        // 世界 → 模型空间：与本体 ModelRayTracer 的模型旋转/原点口径一致。
        Matrix4f worldToModel = new Matrix4f().rotation(vehicleRotation).invert();
        Vec3 modelStart = transformPoint(worldToModel, start.subtract(vehicleOrigin));
        Vec3 modelEnd = transformPoint(worldToModel, end.subtract(vehicleOrigin));
        Vec3 modelDelta = modelEnd.subtract(modelStart);
        Vec3 worldDelta = end.subtract(start);

        double bestT = Double.MAX_VALUE;
        int bestBoneIndex = -1;
        String bestBoneName = "";
        Vec3 bestWorldHit = null;
        Vec3 bestOffset = null;
        Vec3 bestNormal = null;
        for (BakedGeometryChunk chunk : model.meshChunks()) {
            if (chunk == null || !chunk.hasVertices()) {
                continue;
            }
            BakedVertexData data = chunk.vertices();
            float[] positions = data.positions();
            int vertexCount = data.vertexCount();
            if (positions == null || vertexCount < 3) {
                continue;
            }
            int attachBoneIndex = chunk.attachBoneIndex();
            Matrix4f modelToBind = null;
            if (attachBoneIndex >= 0) {
                // 调用模型实例骨骼可见性：隐藏的骨/子树不参与饰品命中。
                if (!isBoneVisible(modelInstance, attachBoneIndex)) {
                    continue;
                }
                // 调用模型实例骨骼全局变换：烘焙顶点位于绑定模型空间，射线需逆变换回去求交。
                modelToBind = new Matrix4f(modelInstance.getGlobalTransform(attachBoneIndex)).invert();
            }
            Vec3 bindStart = modelToBind == null ? modelStart : transformPoint(modelToBind, modelStart);
            Vec3 bindEnd = modelToBind == null ? modelEnd : transformPoint(modelToBind, modelEnd);
            Vec3 bindDelta = bindEnd.subtract(bindStart);
            for (int base = 0; base + 2 < vertexCount; base += 3) {
                int p0 = base * 3;
                int p1 = p0 + 3;
                int p2 = p0 + 6;
                double t = intersectTriangle(bindStart, bindDelta, positions, p0, p1, p2);
                if (t < 0.0D || t >= bestT) {
                    continue;
                }
                // 三角形几何法线（绑定模型空间），朝向射线来向以匹配可见外表面。
                double e1x = positions[p1] - positions[p0];
                double e1y = positions[p1 + 1] - positions[p0 + 1];
                double e1z = positions[p1 + 2] - positions[p0 + 2];
                double e2x = positions[p2] - positions[p0];
                double e2y = positions[p2 + 1] - positions[p0 + 1];
                double e2z = positions[p2 + 2] - positions[p0 + 2];
                double nx = e1y * e2z - e1z * e2y;
                double ny = e1z * e2x - e1x * e2z;
                double nz = e1x * e2y - e1y * e2x;
                double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (length < 1.0E-9D || !Double.isFinite(length)) {
                    continue;
                }
                nx /= length;
                ny /= length;
                nz /= length;
                if (nx * bindDelta.x + ny * bindDelta.y + nz * bindDelta.z > 0.0D) {
                    nx = -nx;
                    ny = -ny;
                    nz = -nz;
                }
                bestT = t;
                bestBoneIndex = attachBoneIndex;
                bestBoneName = attachBoneIndex >= 0 ? boneName(modelInstance, attachBoneIndex) : "";
                bestWorldHit = start.add(worldDelta.scale(t));
                bestOffset = bindStart.add(bindDelta.scale(t));
                bestNormal = new Vec3(nx, ny, nz);
            }
        }
        if (bestWorldHit == null || bestOffset == null || bestNormal == null) {
            return null;
        }
        // 与本体 HitBone 同语义：把装饰模型 +Z 旋转到命中点局部法线。
        Quaternionf rotation = new Quaternionf();
        rotation.rotationTo(forward.toVector3f(), bestNormal.toVector3f());
        return new VectorUtil.HitBone(bestBoneName, bestBoneIndex, bestOffset, rotation, bestWorldHit);
    }

    /** Möller–Trumbore 无剔除求交；返回线段参数 t（0..1），未命中返回 -1。 */
    static double intersectTriangle(Vec3 origin, Vec3 delta, float[] positions, int p0, int p1, int p2) {
        double ox = origin.x;
        double oy = origin.y;
        double oz = origin.z;
        double dx = delta.x;
        double dy = delta.y;
        double dz = delta.z;
        double v0x = positions[p0];
        double v0y = positions[p0 + 1];
        double v0z = positions[p0 + 2];
        double e1x = positions[p1] - v0x;
        double e1y = positions[p1 + 1] - v0y;
        double e1z = positions[p1 + 2] - v0z;
        double e2x = positions[p2] - v0x;
        double e2y = positions[p2 + 1] - v0y;
        double e2z = positions[p2 + 2] - v0z;
        double px = dy * e2z - dz * e2y;
        double py = dz * e2x - dx * e2z;
        double pz = dx * e2y - dy * e2x;
        double det = e1x * px + e1y * py + e1z * pz;
        if (det > -DET_EPSILON && det < DET_EPSILON) {
            return -1.0D;
        }
        double invDet = 1.0D / det;
        double tx = ox - v0x;
        double ty = oy - v0y;
        double tz = oz - v0z;
        double u = (tx * px + ty * py + tz * pz) * invDet;
        if (u < -BARY_EPSILON || u > 1.0D + BARY_EPSILON) {
            return -1.0D;
        }
        double qx = ty * e1z - tz * e1y;
        double qy = tz * e1x - tx * e1z;
        double qz = tx * e1y - ty * e1x;
        double v = (dx * qx + dy * qy + dz * qz) * invDet;
        if (v < -BARY_EPSILON || u + v > 1.0D + BARY_EPSILON) {
            return -1.0D;
        }
        double t = (e2x * qx + e2y * qy + e2z * qz) * invDet;
        return t >= 0.0D && t <= 1.0D + BARY_EPSILON ? t : -1.0D;
    }

    /** 沿父骨链检查骨与祖先均可见，防止命中隐藏的座舱/收放部件。 */
    private static boolean isBoneVisible(BakedModelInstance instance, int boneIndex) {
        BoneState bone = instance.getBone(boneIndex);
        int guard = 0;
        while (bone != null && guard++ < 64) {
            if (!bone.visible) {
                return false;
            }
            int parent = bone.parentIndex();
            if (parent < 0) {
                break;
            }
            bone = instance.getBone(parent);
        }
        return true;
    }

    /** 读取命中骨名；骨状态缺失时回退空串（根挂点语义）。 */
    private static String boneName(BakedModelInstance instance, int boneIndex) {
        BoneState bone = instance.getBone(boneIndex);
        return bone == null ? "" : bone.name();
    }

    /** 应用 4x4 仿射矩阵到点，返回 Minecraft 向量。 */
    private static Vec3 transformPoint(Matrix4fc matrix, Vec3 point) {
        Vector3f value = new Vector3f((float) point.x, (float) point.y, (float) point.z);
        matrix.transformPosition(value);
        return new Vec3(value.x, value.y, value.z);
    }
}
