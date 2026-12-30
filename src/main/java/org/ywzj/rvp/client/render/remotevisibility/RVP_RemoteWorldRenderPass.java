package org.ywzj.rvp.client.render.remotevisibility;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.Camera;
import net.minecraftforge.client.event.RegisterShadersEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.compat.distanthorizons.RVP_DhDepthCopy;
import org.ywzj.rvp.client.compat.distanthorizons.RVP_DhGlStateScope;
import org.ywzj.rvp.client.compat.distanthorizons.RVP_RemoteVehicleOffscreenTarget;
import org.ywzj.rvp.client.render.RVP_GlStateSync;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection.DepthTransform;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection.ProjectionPlan;

import java.io.IOException;

/** 普通远距几何共用的世界深度换算、离屏绘制和合回入口；不访问 DH API 或 DH 附件。 */
public final class RVP_RemoteWorldRenderPass {
    /** 与 DH 复用资源实现，实例仅属于普通远距通道。 */
    private static final RVP_RemoteVehicleOffscreenTarget TARGET = new RVP_RemoteVehicleOffscreenTarget();
    /** 当前世界深度的只读采样副本，避免采样正在写入的附件。 */
    private static final RVP_DhDepthCopy WORLD_DEPTH = new RVP_DhDepthCopy();
    /** 热重绘需要车落入世界之前的遮挡。其间普通弹体仍可独立使用 WORLD_DEPTH。 */
    private static final RVP_DhDepthCopy VEHICLE_BACKGROUND = new RVP_DhDepthCopy();
    private static ProjectionPlan thermalPlan;
    /** 本帧上次提交后的远距深度，保留原世界 far 外的遮挡信息。 */
    private static final RVP_DhDepthCopy PREVIOUS_DEPTH = new RVP_DhDepthCopy();
    /** 把世界和本帧历史深度换算到当前离屏投影的 shader，由 Minecraft 管理生命周期。 */
    private static ShaderInstance depthSeedShader;
    /** 以原世界深度编码合回完整颜色的 shader，由 Minecraft 管理生命周期。 */
    private static ShaderInstance compositeShader;
    /** 上次提交所用的真实投影；新帧/资源释放后为空。 */
    private static Matrix4f previousProjection;
    /** 上次提交所在的 viewport，变化时不能复用逐像素深度。 */
    private static int[] previousViewport;

    private RVP_RemoteWorldRenderPass() { }

    /** 普通通道始终注册，不以是否安装/启用 DH 为条件。 */
    public static void registerShaders(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),
                RVP_MOD.modLocation("remote_depth_seed"), DefaultVertexFormat.POSITION), loaded -> depthSeedShader = loaded);
        event.registerShader(new ShaderInstance(event.getResourceProvider(),
                RVP_MOD.modLocation("remote_world_composite"), DefaultVertexFormat.POSITION), loaded -> compositeShader = loaded);
    }

    /** 每个世界帧重新播种；只撤销历史有效性，不逐帧重建 GPU 资源。 */
    public static void beginFrame() {
        thermalPlan = null;
        previousProjection = null;
        previousViewport = null;
    }

    /** 共用入口管理匹配的投影、雾和深度；调用方在 draw 内提交全部缓冲。 */
    public static void render(Matrix4f worldProjection, ProjectionPlan plan, Camera camera, Runnable draw) {
        render(worldProjection, plan, camera, draw, false, false);
    }

    static void renderVehicles(Matrix4f worldProjection, ProjectionPlan plan, Camera camera, boolean thermal, Runnable draw) {
        render(worldProjection, plan, camera, draw, !thermal && org.ywzj.vehicle.client.shader.ThermalHandler.isActive(), thermal);
    }

    private static void render(Matrix4f worldProjection, ProjectionPlan plan, Camera camera, Runnable draw,
                               boolean saveBackground, boolean thermal) {
        RenderSystem.assertOnRenderThread();
        // 调用本帧 far 保留策略，调用顺序或中途缩小需求不能让远端遮挡在粒子阶段丢失。
        Matrix4f history = thermal ? null : previousProjection;
        ProjectionPlan passPlan = thermal ? plan : RVP_RemoteVehicleProjection.retainFrameFarPlane(plan, history);
        Matrix4f passProjection = passPlan.offscreenProjection();
        // 调用生产投影换算，非法矩阵在任何 GL 修改之前拒绝，不能带着错误深度继续扩展绘制。
        DepthTransform worldToPass = transform(worldProjection, passProjection);
        DepthTransform passToWorld = transform(passProjection, worldProjection);
        if (depthSeedShader == null || compositeShader == null) {
            throw new IllegalStateException("RVP 普通远距 shader 尚未加载");
        }
        // 调用现有双向状态恢复作用域，同时照顾真实 GL、Minecraft 缓存和 Shader 混合历史。
        try (RVP_DhGlStateScope state = RVP_DhGlStateScope.capture()) {
            int destination = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int[] viewport = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            if (viewport[2] <= 0 || viewport[3] <= 0) {
                throw new IllegalStateException("RVP 普通远距 viewport 无效");
            }
            if (!java.util.Arrays.equals(previousViewport, viewport)) {
                if (thermal && thermalPlan != null) return;
                // 调用帧历史撤销，窗口缩放/分屏区域变化时不把旧像素当当前遮挡。
                beginFrame();
                history = null;
            }
            RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
            // 调用采样器隔离，外部 mipmap sampler 不能覆盖只有 mip0 的自有纹理采样规则。
            state.unbindSamplers();
            TARGET.ensureSize(viewport[2], viewport[3]);
            // 本体复制到热缓冲的深度已包含远车。反算回远投影会让车身逐像素遮挡自身。
            boolean replay = thermal && thermalPlan == plan;
            var background = saveBackground || replay ? VEHICLE_BACKGROUND : WORLD_DEPTH;
            background.ensureSize(viewport[2], viewport[3]);
            PREVIOUS_DEPTH.ensureSize(viewport[2], viewport[3]);
            // 调用自有深度副本，在写离屏附件前复制世界；支持普通深度与带模板的世界附件。
            if (!replay) background.copyFrom(destination, viewport[0], viewport[1]);
            // 远景的线性深度仅属于当前相机和当前帧。不同分辨率的缓冲不能直接共用。
            var main = net.minecraft.client.Minecraft.getInstance().getMainRenderTarget();
            int terrain = viewport[0] == 0 && viewport[1] == 0 && viewport[2] == main.width && viewport[3] == main.height
                    ? org.ywzj.rvp.client.compat.RVP_WorldMotion.depth() : -1;
            terrainUniforms(depthSeedShader, worldProjection, passProjection, terrain);
            if (!replay) terrainUniforms(compositeShader, worldProjection, passProjection, terrain);
            depthSeedShader.setSampler("HorizonDepth", terrain < 0 ? background.textureId() : terrain);
            seedDepth(passProjection, worldToPass, background.textureId(), history);
            // 原版粒子可使用 ONE/ZERO 写 Alpha，不能假定离屏 Alpha 是累计覆盖率；直接以原画面作底。
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, destination);
            RVP_GlStateSync.bindTexture2D(TARGET.colorTextureId());
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0,
                    viewport[0], viewport[1], viewport[2], viewport[3]);
            RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, TARGET.framebufferId());
            // 调用投影/雾作用域，真实提交与深度播种共用这一张最终投影，异常也在同次调用内恢复。
            try (RVP_RemoteVehicleRenderScope projection = RVP_RemoteVehicleRenderScope.openWorldPass(passPlan, camera, thermal)) {
                draw.run();
            }
            // 调用独立深度复制，跨载具、弹体、粒子阶段保留真实远距深度，不能只保存世界 far 处的截断值。
            RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
            if (!thermal) PREVIOUS_DEPTH.copyFrom(TARGET.framebufferId(), 0, 0);
            if (replay) {
                // 热像重放只需等尺寸复制颜色，目标深度已有本帧载具，不能再次转换或覆盖。
                RVP_GlStateSync.scissor(false);
                RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, TARGET.framebufferId());
                RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, destination);
                GL30.glBlitFramebuffer(0, 0, viewport[2], viewport[3],
                        viewport[0], viewport[1], viewport[0] + viewport[2], viewport[1] + viewport[3],
                        GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
                return;
            }
            composite(destination, viewport, passToWorld, worldToPass, background.textureId());
            // 热缓冲保留本体复制的深度，不能把热源写回后续弹体和粒子的普通世界历史。
            if (thermal) return;
            if (saveBackground) thermalPlan = plan;
            previousProjection = new Matrix4f(passProjection);
            previousViewport = viewport;
        } catch (RuntimeException | Error failure) {
            // 调用历史撤销，异常中断的部分绘制不能成为下一次提交的遮挡依据。
            if (!thermal) beginFrame();
            throw failure;
        }
    }

    /** 先写匹配投影的遮挡深度，保证只写颜色的喷焰/粒子也在实际绘制时接受前景测试。 */
    private static void seedDepth(Matrix4f passProjection, DepthTransform worldToPass, int worldDepth, Matrix4f history) {
        TARGET.bindAndClear();
        RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, TARGET.framebufferId());
        fullscreenState();
        RVP_GlStateSync.colorMask(false, false, false, false);
        RVP_GlStateSync.blend(false);
        depthSeedShader.setSampler("WorldDepthCopy", worldDepth);
        depthSeedShader.setSampler("PreviousDepthCopy", PREVIOUS_DEPTH.textureId());
        setTransform(depthSeedShader, "WorldToPass", worldToPass);
        setTransform(depthSeedShader, "PreviousToPass", history == null
                ? worldToPass : transform(history, passProjection));
        depthSeedShader.safeGetUniform("HasPreviousDepth").set(history == null ? 0 : 1);
        drawFullscreen(depthSeedShader);
        RVP_GlStateSync.colorMask(true, true, true, true);
        RVP_GlStateSync.depthFunction(GL11.GL_LEQUAL);
    }

    /** 颜色已在真实几何阶段完成遮挡；只把可见结果的深度编码换回世界投影。 */
    private static void composite(int destination, int[] viewport, DepthTransform passToWorld,
                                  DepthTransform worldToPass, int worldDepth) {
        RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, destination);
        GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        fullscreenState();
        RVP_GlStateSync.colorMask(true, true, true, true);
        RVP_GlStateSync.blend(false);
        compositeShader.setSampler("PassColor", TARGET.colorTextureId());
        compositeShader.setSampler("PassDepth", TARGET.depthTextureId());
        compositeShader.setSampler("WorldDepthCopy", worldDepth);
        setTransform(compositeShader, "PassToWorld", passToWorld);
        setTransform(compositeShader, "WorldToPass", worldToPass);
        drawFullscreen(compositeShader);
    }

    private static void terrainUniforms(ShaderInstance shader, Matrix4f world, Matrix4f pass, int terrain) {
        shader.safeGetUniform("HasHorizon").set(terrain >= 0 ? 1 : 0);
        shader.safeGetUniform("WorldProjection").set((1 - world.m22()) * .5f, world.m32() * .5f);
        shader.safeGetUniform("HorizonProjection").set((1 - pass.m22()) * .5f, pass.m32() * .5f);
    }

    /** 全屏深度初始化/重编码需要实际写深度；几何阶段在播种完成后恢复 LEQUAL。 */
    private static void fullscreenState() {
        RVP_GlStateSync.scissor(false);
        RVP_GlStateSync.cull(false);
        RVP_GlStateSync.depthTest(true);
        RVP_GlStateSync.depthFunction(GL11.GL_ALWAYS);
        RVP_GlStateSync.depthMask(true);
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
    }

    /** 把最终 float 投影的换算系数传给正式 shader，L1 与 GPU 使用同一生产参数。 */
    private static void setTransform(ShaderInstance shader, String name, DepthTransform transform) {
        shader.safeGetUniform(name).set(transform.scale(), transform.atSourceFar());
    }

    /** 只接受可安全换算的标准透视，避免非标准光影矩阵被误解为普通 Forward-Z。 */
    private static DepthTransform transform(Matrix4f source, Matrix4f target) {
        return RVP_RemoteVehicleProjection.depthTransform(source, target)
                .orElseThrow(() -> new IllegalArgumentException("RVP 普通远距投影无法换算深度"));
    }

    /** 复用已有全屏顶点格式与上传器，不额外持有 VBO/VAO。 */
    private static void drawFullscreen(ShaderInstance shader) {
        RenderSystem.setShader(() -> shader);
        // 调用上传器缓存撤销；模型或 CUSTOM 粒子可能直接绑定过 VAO，不能沿用上次全屏 draw 的缓存。
        BufferUploader.invalidate();
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        builder.vertex(-1, -1, 0).endVertex();
        builder.vertex(1, -1, 0).endVertex();
        builder.vertex(1, 1, 0).endVertex();
        builder.vertex(-1, 1, 0).endVertex();
        BufferUploader.drawWithShader(builder.end());
    }

    /** 资源重载/世界退出时只删除本通道创建的资源，Shader 继续由 Minecraft 的资源管理器关闭。 */
    public static void release() {
        RenderSystem.assertOnRenderThread();
        TARGET.release();
        WORLD_DEPTH.release();
        VEHICLE_BACKGROUND.release();
        PREVIOUS_DEPTH.release();
        // 调用帧历史撤销，释放后不能读取旧投影对应的深度。
        beginFrame();
    }
}
