package org.ywzj.rvp.client.light;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.*;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.render.RVP_GlStateSync;

import java.io.IOException;

/** 只折射喷口局部背景。世界实体阶段收集，透明方块绘制后读颜色，沿喷流插值世界深度。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_ExhaustHeatHaze {
    /** 单块颜色缓存上限，所有喷口共用约 2.25 MiB。 */
    private static final int SIDE = 768;
    /** 最多处理十二个可见喷口，复用投影记录，避免每帧为实体分配数组。 */
    private static final float[][] jets = new float[12][9];
    /** 当前帧通过初筛的喷口数。 */
    private static int count;
    /** 仅在主世界实体绘制区间内提交。 */
    private static boolean collecting;
    /** 前后投影点临时量，仅在渲染线程访问。 */
    private static final Vector4f start = new Vector4f(), end = new Vector4f();
    /** 由 Forge 管理重载的局部折射程序。 */
    private static ShaderInstance shader;
    /** 延迟申请的颜色快照与空顶点数组，顶点由顶点编号生成。 */
    private static int patch, array;

    private RVP_ExhaustHeatHaze() {}

    /** 使用模组总线加载资源，世界阶段不会重复编译。 */
    @Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Resources {
        @SubscribeEvent
        public static void shaders(RegisterShadersEvent event) throws IOException {
            shader = null;
            // 调用模组的资源定位方法，使用独立程序，保留原有战斗机材质。
            event.registerShader(new ShaderInstance(event.getResourceProvider(), RVP_MOD.modLocation("exhaust_heat"),
                    DefaultVertexFormat.POSITION), ready -> shader = ready);
        }
    }

    /** 接收带实体姿态和喷口尺寸的视图变换，负 Z 为机尾。 */
    public static void submit(Matrix4f pose, double distanceSq, float time, float power) {
        if (!collecting || shader == null || power <= .005f || distanceSq >= 96 * 96 || count >= jets.length) return;
        // 视图空间坐标延迟到世界阶段再投影，避免实体渲染结束后继续引用姿态栈。
        pose.transform(start.set(0, 0, -.03f, 1));
        pose.transform(end.set(0, 0, -4.2f * power, 1));
        if (start.z >= -.35f || end.z >= -.35f) return;
        float[] j = jets[count++];
        j[0] = start.x; j[1] = start.y; j[2] = start.z;
        j[3] = end.x; j[4] = end.y; j[5] = end.z;
        j[6] = (float) Math.sqrt(pose.m00()*pose.m00()+pose.m01()*pose.m01()+pose.m02()*pose.m02());
        j[7] = power * Math.min(1f, (float) (9216 - distanceSq) / 5120f);
        j[8] = time + start.x * .06f;
    }

    @SubscribeEvent
    public static void stage(RenderLevelStageEvent event) {
        var phase = event.getStage();
        if (phase == RenderLevelStageEvent.Stage.AFTER_SKY) {
            count = 0;
            collecting = true;
        } else if (phase == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            collecting = false;
        } else if (phase == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS && count > 0) {
            try {
                draw(event.getProjectionMatrix());
            } finally {
                count = 0;
            }
        }
    }

    private static void draw(Matrix4f proj) {
        var target = Minecraft.getInstance().getMainRenderTarget();
        int w = target.viewWidth, h = target.viewHeight;
        if (shader == null || w < 1 || h < 1) return;
        int active = 0;
        // 投影后先剔除画面外和不足两像素的喷流，空帧不读任何显卡状态。
        for (int i = 0; i < count; ++i) {
            float[] j = jets[i];
            proj.transform(start.set(j[0], j[1], j[2], 1));
            proj.transform(end.set(j[3], j[4], j[5], 1));
            if (start.w <= 0 || end.w <= 0) continue;
            float r = .37f * Math.abs(proj.m11()) * h * j[6] / start.w;
            if (!Float.isFinite(r) || r < 2) continue;
            start.div(start.w); end.div(end.w);
            float x = (start.x + 1) * w * .5f, y = (start.y + 1) * h * .5f;
            float u = (end.x + 1) * w * .5f, v = (end.y + 1) * h * .5f;
            if (Math.max(x,u) < -r || Math.min(x,u) > w+r || Math.max(y,v) < -r || Math.min(y,v) > h+r) continue;
            j[0]=x; j[1]=y; j[2]=start.z; j[3]=u; j[4]=v; j[5]=end.z; j[6]=r;
            if (active != i) System.arraycopy(j, 0, jets[active], 0, j.length);
            ++active;
        }
        if (active == 0 || GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) != target.frameBufferId) return;
        // 调用现有合成层的状态保护，一帧中所有喷口只进出一次，恢复原着色器、采样器和读写目标。
        try (var state = new RVP_ScreenFrameResources.State()) {
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
            RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
            if (GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_sampler_objects) GL33.glBindSampler(0, 0);
            if (patch == 0) {
                patch = GL11.glGenTextures();
                array = GL30.glGenVertexArrays();
                RVP_GlStateSync.bindTexture2D(patch);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIDE, SIDE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            }
            // 仅测试已有场景深度，不写深度和透明度，不产生发光混合。
            GL30.glBindVertexArray(array);
            RVP_GlStateSync.depthTest(true);
            RVP_GlStateSync.depthMask(false);
            RVP_GlStateSync.colorMask(true,true,true,false);
            RVP_GlStateSync.cull(false);
            int budget = SIDE * SIDE;
            for (int i = 0; i < active; ++i) {
                float[] j = jets[i];
                float dx = j[3]-j[0], dy = j[4]-j[1], radius = Math.min(160, j[6]);
                float len = (float) Math.sqrt(dx*dx + dy*dy);
                float f = Math.min(1, (SIDE - 2*radius - 16) / Math.max(len,1));
                float u = j[0]+dx*f, v = j[1]+dy*f;
                int x = Math.max(0,(int)Math.floor(Math.min(j[0],u)-radius-6));
                int y = Math.max(0,(int)Math.floor(Math.min(j[1],v)-radius-6));
                int cw = Math.min(w,(int)Math.ceil(Math.max(j[0],u)+radius+6))-x;
                int ch = Math.min(h,(int)Math.ceil(Math.max(j[1],v)+radius+6))-y;
                if (cw < 3 || ch < 3 || cw > SIDE || ch > SIDE || cw*ch > budget) continue;
                budget -= cw*ch;
                // 只复制被用到的矩形，预留采样边距，避免同一附件同时读写。
                RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
                RVP_GlStateSync.bindTexture2D(patch);
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,x,y,cw,ch);
                shader.setSampler("Scene",patch);
                shader.safeGetUniform("Region").set((float)x,(float)y,(float)cw,(float)ch);
                shader.safeGetUniform("Jet").set(j[0],j[1],u,v);
                shader.safeGetUniform("Screen").set((float)w,(float)h,j[2],j[2]+(j[5]-j[2])*f);
                shader.safeGetUniform("Flow").set(radius,j[7],j[8],1f/SIDE);
                shader.apply();
                try {
                    RVP_GlStateSync.blend(false);
                    GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP,0,4);
                } finally { shader.clear(); }
            }
        }
    }
}
