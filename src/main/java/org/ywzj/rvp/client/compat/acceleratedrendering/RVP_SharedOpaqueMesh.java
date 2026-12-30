package org.ywzj.rvp.client.compat.acceleratedrendering;

import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.MeshDrawResult;
import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.StaticMeshBufferSource;
import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.StaticMeshRenderer;
import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.capture.GeometryCollector;
import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.capture.MeshGeometryProvider;
import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.debug.MeshRenderDebug;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedGeometryChunk;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedVertexData;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.ModList;
import org.lwjgl.opengl.GL30;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix3fc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.ywzj.rvp.client.light.RVP_LightingCompatibility;
import org.ywzj.rvp.client.shader.RVP_EodasRenderer;
import org.ywzj.rvp.config.RVP_ClientConfig;
import org.ywzj.vehicle.client.shader.ThermalHandler;

/** 将大块刚性 mesh 交给 SBM 已有静态几何缓存；每实例只更新骨骼矩阵、光照和覆盖层。 */
public final class RVP_SharedOpaqueMesh {
    /** 独立缓存所有者；世界退出、资源重载和闲置预算沿用 SBM 的生命周期。 */
    private static final ResourceLocation OWNER = new ResourceLocation("ywzj_rvp", "opaque_vehicle_mesh");
    /** 浮点矩阵的相对容差；拒绝剪切、非均匀缩放及不匹配的法线。 */
    private static final float TRANSFORM_EPSILON = 1.0E-4F;

    /** 几何身份仅含 baked chunk 和实际材质；车辆、位置、动画、光照均不能产生新缓存键。 */
    private record GeometryKey(BakedGeometryChunk chunk, RenderType material) implements MeshGeometryProvider {
        @Override
        public boolean capture(GeometryCollector collector) {
            // 只有缓存缺失时才导出局部几何，直接以缓存键提供几何，避免逐块分配捕获闭包。
            writeGeometry(chunk.vertices(), collector.buffer(material, VertexFormat.Mode.TRIANGLES));
            return true;
        }
    }

    private RVP_SharedOpaqueMesh() { }

    /** 车身已达到开批阈值，同材质的中型部件可共用批次。小件沿用原顶点流。 */
    static int worldBatchMinVertices(int minimum) {
        return Math.max(1024, minimum / 2);
    }

    /** 普通世界的附属部件与加载页预热使用同一阈值，保留独立模型原有的开批条件。 */
    public static int worldBatchMinVertices() {
        return worldBatchMinVertices(RVP_ClientConfig.getAcceleratedDenseMinVertices());
    }

    /** 返回 true 表示 SBM 已接管本次提交，包括正在按预算上传的 PENDING 状态。 */
    static boolean tryDraw(BakedGeometryChunk chunk, RenderType material, Matrix4fc transform,
                           Matrix3fc normal, int light, int overlay, int color, int minVertices,
                           boolean mainTargetDuringThermal) {
        // 先剔除不适用的小块，省去重复的光影、配置和缓存状态查询。
        if (color != -1 || chunk.hasQuads() || !chunk.hasVertices() || chunk.vertexCount() < minVertices) {
            return false;
        }
        // EODAS 本机保留深度裁剪，热成像时仅已经确认的主画面走这里。
        if (RVP_EodasRenderer.submittingOwnship() || !(mainTargetDuringThermal ? canDrawThermal() : isEnabled())) {
            return false;
        }
        // 本体把主画面深度拷给热缓冲。热重绘若要拆分矩阵，主画面保留 AR 的延迟提交，避免模型遮住自己。
        if (mainTargetDuringThermal ? !canUseThermalPoseDirectly(transform, normal) : !supportsTransform(transform, normal)) {
            return false;
        }
        PoseStack pose = new PoseStack();
        pose.last().pose().set(transform);
        pose.last().normal().set(normal);
        // 调用共用缓存，维持世界与展板对待上传几何的现有处理。
        return drawCached(chunk, material, pose, light, overlay).owned();
    }

    /** 世界与展板沿用原共享开关；热缓冲有独立的绘制入口。 */
    public static boolean isEnabled() {
        return RVP_ClientConfig.isSharedOpaqueMeshEnabled()
                && !RVP_LightingCompatibility.shadersActive() && !ThermalHandler.isActive();
    }

    /** 展板镜像只作用于顶点，不能让 SBM 根据它重新推导法线，否则左右受光会翻转。 */
    public static boolean tryDrawPanel(BakedGeometryChunk chunk, RenderType material, PoseStack pose,
                                       int light, int overlay, int minVertices) {
        if (chunk.hasQuads() || !chunk.hasVertices() || chunk.vertexCount() < minVertices || !isEnabled()) return false;
        PanelTransform split = panelTransform(pose.last().pose(), pose.last().normal());
        if (split == null) return false;
        // 调用 Minecraft 公开矩阵栈：分离屏幕镜像与骨骼法线，不伪造 AR 的世界/GUI 渲染阶段。
        PoseStack view = RenderSystem.getModelViewStack();
        view.pushPose();
        try {
            view.last().pose().mul(split.viewSuffix());
            RenderSystem.applyModelViewMatrix();
            // 调用相同 OWNER、chunk、材质缓存，展板和世界不再各复制一份高面数顶点。
            return tryDraw(chunk, material, split.meshPose(), pose.last().normal(), light, overlay, -1, minVertices, false);
        } finally {
            view.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }

    /** 白热材质沿用现有共享缓存，启用外部光影时维持本体的原绘制。 */
    public static boolean canDrawThermal() {
        return RVP_ClientConfig.isSharedOpaqueMeshEnabled()
                && !RVP_LightingCompatibility.shadersActive() && StaticMeshRenderer.isOwnerEnabled(OWNER);
    }

    /** 只准备共享几何。AR 的 DenseConsumer 和普通批次都通过相同的 GeometryKey 查找。 */
    public static boolean canPrepareWorld() {
        return !RVP_EodasRenderer.submittingOwnship() && StaticMeshRenderer.isOwnerEnabled(OWNER);
    }

    public static int prepareMinVertices() {
        return ModList.get().isLoaded("acceleratedrendering") ? RVP_ClientConfig.getAcceleratedDenseMinVertices()
                : worldBatchMinVertices();
    }

    /** 标准世界缓冲没有 AR 消费者时才由 SBM 直接绘制，保留本机深度裁剪和离屏渲染。 */
    public static boolean canBatchWorld() {
        return !ModList.get().isLoaded("acceleratedrendering") && canBatchPlainBuffer();
    }

    /** AR 没有接管的原版消费者也可以使用同一组已预热几何。 */
    public static boolean canBatchPlainBuffer() {
        return canPrepareWorld()
                && Minecraft.getInstance().getMainRenderTarget().frameBufferId
                == GlStateManager._getInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
    }

    /** 在单次车体绘制中复用材质状态；SBM 调试绘制仍使用支持其属性的即时接口。 */
    public static StaticMeshBufferSource openOpaqueBatch() {
        // 每批只有一个车身材质，已按骨序提交；无需再为每块建分组表和列表。
        return MeshRenderDebug.attributes == null
                ? StaticMeshRenderer.openBatch(OWNER, StaticMeshRenderer.BatchOrder.SUBMISSION)
                : null;
    }

    /** 只提交完整三角网格；调用方已用本体材质绘制同骨上的方块。 */
    public static boolean submitOpaque(StaticMeshBufferSource batch, BakedGeometryChunk chunk, RenderType material,
                                        PoseStack pose, int light) {
        if (!chunk.hasVertices()) return false;
        // 对同向均匀缩放的骨直接复用原姿态，避免每个刚性块往返更新两次全局视图矩阵。
        if (canUseThermalPoseDirectly(pose.last().pose(), pose.last().normal())) {
            return submitOpaquePose(batch, chunk, material, pose, light);
        }
        // 调用共用矩阵拆分，保留原始顶点变换与法线，热缓冲继续使用正在绑定的深度。
        PanelTransform split = panelTransform(pose.last().pose(), pose.last().normal());
        if (split == null) return false;
        PoseStack local = new PoseStack();
        local.last().pose().set(split.meshPose());
        PoseStack view = RenderSystem.getModelViewStack();
        view.pushPose();
        try {
            view.last().pose().mul(split.viewSuffix());
            RenderSystem.applyModelViewMatrix();
            return submitOpaquePose(batch, chunk, material, local, light);
        } finally {
            view.popPose();
            RenderSystem.applyModelViewMatrix();
        }
    }

    static boolean canUseThermalPoseDirectly(Matrix4fc pose, Matrix3fc normal) {
        if (!supportsTransform(pose, normal)) return false;
        float x2 = lengthSquared(pose.m00(), pose.m01(), pose.m02());
        float normalX2 = lengthSquared(normal.m00(), normal.m01(), normal.m02());
        float scale = (float) Math.sqrt(normalX2 / x2);
        // SBM 对光向做归一化。只有两个线性矩阵相差同一正倍数，才等价于原法线变换。
        return new Matrix3f(pose).scale(scale).equals(normal, TRANSFORM_EPSILON * (float) Math.sqrt(normalX2));
    }

    private static boolean submitOpaquePose(StaticMeshBufferSource batch, BakedGeometryChunk chunk,
                                             RenderType material, PoseStack pose, int light) {
        if (batch != null) {
            // SBM 在提交时保存矩阵。待上传的几何仍走原顶点流。
            GeometryKey key = new GeometryKey(chunk, material);
            return batch.submit(key, key, pose, light, OverlayTexture.NO_OVERLAY).hasMesh();
        }
        // SBM 调试模式下维持即时绘制，同样保留尚未上传几何的原始轮廓。
        return drawCached(chunk, material, pose, light, OverlayTexture.NO_OVERLAY) == MeshDrawResult.DRAWN;
    }

    private static MeshDrawResult drawCached(BakedGeometryChunk chunk, RenderType material, PoseStack pose,
                                             int light, int overlay) {
        // 调用 SBM 原缓存，世界、展板与热成像共用同一份局部顶点及生命周期。
        GeometryKey key = new GeometryKey(chunk, material);
        return StaticMeshRenderer.tryDraw(OWNER, key, key, pose, light, overlay);
    }

    /** 两矩阵的乘积仍为原顶点变换；SBM 的逆线性光照变换等于原法线矩阵的转置。 */
    record PanelTransform(Matrix4f viewSuffix, Matrix4f meshPose) { }

    static PanelTransform panelTransform(Matrix4fc pose, Matrix3fc normal) {
        if (!supportsTransform(pose, new Matrix3f(pose))
                || !supportsTransform(new Matrix4f().set(normal), normal)) return null;
        // P = (P * N^T) * N^-T；局部光源 N^T * L 与原来的 L dot (N * vertexNormal) 等价。
        Matrix4f meshPose = new Matrix4f().set(new Matrix3f(normal).invert().transpose());
        Matrix4f suffix = new Matrix4f(pose).mul(new Matrix4f().set(new Matrix3f(normal).transpose()));
        return new PanelTransform(suffix, meshPose);
    }

    /** 仅首次缓存捕获写入未变换顶点；UV2=0 指示 SBM 使用每实例光照。 */
    static void writeGeometry(BakedVertexData data, VertexConsumer consumer) {
        float[] positions = data.positions();
        float[] normals = data.normals();
        float[] uvs = data.uvs();
        for (int i = 0; i < data.vertexCount(); i++) {
            int p = i * 3;
            int uv = i * 2;
            consumer.vertex(positions[p], positions[p + 1], positions[p + 2], 1, 1, 1, 1,
                    uvs[uv], uvs[uv + 1], OverlayTexture.NO_OVERLAY, 0,
                    normals[p], normals[p + 1], normals[p + 2]);
        }
    }

    /** SBM 静态 API 支持刚性/均匀缩放实例；其它姿势继续使用可保留完整法线矩阵的 AR。 */
    static boolean supportsTransform(Matrix4fc pose, Matrix3fc normal) {
        if (!pose.isFinite() || !normal.isFinite() || Math.abs(pose.m03()) > TRANSFORM_EPSILON
                || Math.abs(pose.m13()) > TRANSFORM_EPSILON || Math.abs(pose.m23()) > TRANSFORM_EPSILON
                || Math.abs(pose.m33() - 1) > TRANSFORM_EPSILON) {
            return false;
        }
        float x2 = lengthSquared(pose.m00(), pose.m01(), pose.m02());
        float y2 = lengthSquared(pose.m10(), pose.m11(), pose.m12());
        float z2 = lengthSquared(pose.m20(), pose.m21(), pose.m22());
        float scale2 = Math.max(x2, Math.max(y2, z2));
        if (!Float.isFinite(scale2) || scale2 < 1.0E-10F) {
            return false;
        }
        float tolerance = scale2 * TRANSFORM_EPSILON;
        return Math.abs(x2 - y2) <= tolerance && Math.abs(x2 - z2) <= tolerance
                && Math.abs(dot(pose.m00(), pose.m01(), pose.m02(), pose.m10(), pose.m11(), pose.m12())) <= tolerance
                && Math.abs(dot(pose.m00(), pose.m01(), pose.m02(), pose.m20(), pose.m21(), pose.m22())) <= tolerance
                && Math.abs(dot(pose.m10(), pose.m11(), pose.m12(), pose.m20(), pose.m21(), pose.m22())) <= tolerance
                && sameDirection(pose.m00(), pose.m01(), pose.m02(), normal.m00(), normal.m01(), normal.m02())
                && sameDirection(pose.m10(), pose.m11(), pose.m12(), normal.m10(), normal.m11(), normal.m12())
                && sameDirection(pose.m20(), pose.m21(), pose.m22(), normal.m20(), normal.m21(), normal.m22());
    }

    private static float lengthSquared(float x, float y, float z) {
        return x * x + y * y + z * z;
    }

    private static float dot(float x, float y, float z, float a, float b, float c) {
        return x * a + y * b + z * c;
    }

    private static boolean sameDirection(float x, float y, float z, float a, float b, float c) {
        double product = (double) lengthSquared(x, y, z) * lengthSquared(a, b, c);
        return product > 1.0E-20 && Double.isFinite(product)
                && dot(x, y, z, a, b, c) / Math.sqrt(product) > 1 - TRANSFORM_EPSILON;
    }
}
