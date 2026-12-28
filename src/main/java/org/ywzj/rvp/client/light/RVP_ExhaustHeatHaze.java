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
import org.ywzj.rvp.client.performance.RVP_RenderPerformance;
import org.ywzj.rvp.client.performance.RVP_RenderStage;
import org.ywzj.rvp.client.render.RVP_GlStateSync;

import java.io.IOException;

/** 只折射喷口局部背景。世界实体阶段收集，透明方块绘制后读颜色，沿喷流插值世界深度。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_ExhaustHeatHaze {
    /** 单块颜色缓存上限，所有喷口共用约 2.25 MiB。 */
    private static final int SIDE = RVP_HeatRegion.SIDE;
    /** 最多处理十二个可见喷口，复用投影记录，避免每帧为实体分配数组。 */
    private static final float[][] jets = new float[12][10];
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

    /** 只在渲染线程使用，原地保存单个单元的颜色写掩码。 */
    private static final java.nio.ByteBuffer colorMask = org.lwjgl.BufferUtils.createByteBuffer(4);
    /** 每个喷口的局部快照范围，随帧重用。 */
    private static final RVP_HeatRegion[] regions = new RVP_HeatRegion[jets.length];
    /** 着色器重载时刷新两个实例的轴线和热流参数位置。 */
    private static int locJet, locFlow, locJetB, locFlowB;
    /** 屏幕比例、局部复制范围和场景采样器位置。 */
    private static int locScreen, locRegion, locScene;
    /** 最近确认过格式的主颜色纹理，资源重载后重新检查。 */
    private static int sourceTexture = -1;
    /** 是否可不切换读取帧缓冲而直接复制颜色子区。 */
    private static boolean directCopy;

    static {
        for (int i = 0; i < regions.length; ++i) regions[i] = new RVP_HeatRegion();
    }

    private RVP_ExhaustHeatHaze() {}

    /** 使用模组总线加载资源，世界阶段不会重复编译。 */
    @Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Resources {
        @SubscribeEvent
        public static void shaders(RegisterShadersEvent event) throws IOException {
            shader = null;
            // 调用模组的资源定位方法，使用独立程序，保留原有战斗机材质。
            event.registerShader(new ShaderInstance(event.getResourceProvider(), RVP_MOD.modLocation("exhaust_heat"),
                    DefaultVertexFormat.POSITION), ready -> {
                        // 使用当前重载产生的程序刷新位置，避免逐帧按名称查找。
                        prepare(ready.getId());
                        shader = ready;
                    });
        }
    }

    /** 接收带实体姿态和喷口尺寸的视图变换，负 Z 为机尾。 */
    public static void submit(Matrix4f pose, double distanceSq, float time, float power) {
        // 无明焰机型保留原来的短喷流与强度曲线。
        submitFlow(pose, distanceSq, time, power, false);
    }

    /** 明焰已在更早的世界阶段优先级写入颜色，复用同一局部快照扭曲尾焰和背景。 */
    public static void submitAfterburner(Matrix4f pose, double distanceSq, float time, float jet) {
        // 近距才值得折射。远处只保留原发光绘制，不额外复制屏幕。
        if (jet <= .03f || distanceSq >= 72 * 72) return;
        submitFlow(pose, distanceSq, time, jet, true);
    }

    /** 两种热流共享同一喷口数量和像素预算，避免多机同屏重复开辟缓冲。 */
    private static void submitFlow(Matrix4f pose, double distanceSq, float time, float power, boolean lit) {
        if (!collecting || shader == null || power <= .005f || distanceSq >= 96 * 96 || count >= jets.length) return;
        // 视图空间坐标延迟到世界阶段再投影，避免实体渲染结束后继续引用姿态栈。
        // 明焰避开喷口前缘，从首个激波附近开始，热流淡出位置略长于 6.2 倍的可见火焰。
        pose.transform(start.set(0, 0, lit ? -.52f * power : -.03f, 1));
        pose.transform(end.set(0, 0, (lit ? -7.6f : -3.6f) * power, 1));
        if (start.z >= -.35f || end.z >= -.35f) return;
        float[] j = jets[count++];
        j[0] = start.x; j[1] = start.y; j[2] = start.z;
        j[3] = end.x; j[4] = end.y; j[5] = end.z;
        j[6] = (float) Math.sqrt(pose.m00()*pose.m00()+pose.m01()*pose.m01()+pose.m02()*pose.m02());
        j[7] = lit ? power * Math.min(1f, (float) (5184 - distanceSq) / 2880f)
                : power * Math.min(1f, (float) (9216 - distanceSq) / 5120f);
        j[8] = time + start.x * .06f;
        // 投影后用像素宽度过滤，不让远景的小火苗反复进入局部复制通道。
        j[9] = lit ? 1 : 0;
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
            float r = .32f * Math.abs(proj.m11()) * h * j[6] / start.w;
            if (!Float.isFinite(r) || r < 2) continue;
            if (j[9] != 0) {
                if (r <= 5 || j[7] < .05f) continue;
                j[7] *= Math.min(1f, (r - 5) / 8);
            }
            start.div(start.w); end.div(end.w);
            float x = (start.x + 1) * w * .5f, y = (start.y + 1) * h * .5f;
            float u = (end.x + 1) * w * .5f, v = (end.y + 1) * h * .5f;
            if (Math.max(x,u) < -r || Math.min(x,u) > w+r || Math.max(y,v) < -r || Math.min(y,v) > h+r) continue;
            j[0]=x; j[1]=y; j[2]=start.z; j[3]=u; j[4]=v; j[5]=end.z; j[6]=r;
            // 先完成裁剪，再决定是否需要进入绘制阶段。
            if (!regions[active].project(j, w, h)) continue;
            if (active != i) System.arraycopy(j, 0, jets[active], 0, j.length);
            ++active;
        }
        if (active == 0 || GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) != target.frameBufferId) return;
        // 仅在手动开启屏幕性能采样时发出异步时间戳，平时返回复用的空作用域。
        try (var ignored = RVP_RenderPerformance.scope(RVP_RenderStage.EXHAUST_HEAT)) {
            render(active, w, h, target.frameBufferId, target.getColorTextureId());
        }
    }

    /** 由资源重载回调调用，程序编号即使被驱动复用也重新解析位置。 */
    private static void prepare(int program) {
        locJet = GL20.glGetUniformLocation(program, "Jet");
        locFlow = GL20.glGetUniformLocation(program, "Flow");
        locJetB = GL20.glGetUniformLocation(program, "JetB");
        locFlowB = GL20.glGetUniformLocation(program, "FlowB");
        locScreen = GL20.glGetUniformLocation(program, "Screen");
        locRegion = GL20.glGetUniformLocation(program, "Region");
        locScene = GL20.glGetUniformLocation(program, "Scene");
        sourceTexture = -1;
    }

    /** 仅主目标为兼容的普通 RGBA8 纹理时使用显卡图像复制。其他格式沿用读帧缓冲路径。 */
    private static void checkSource(int color) {
        sourceTexture = color;
        directCopy = false;
        if (color <= 0 || !GL.getCapabilities().OpenGL43) return;
        int attached = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,
                GL30.GL_COLOR_ATTACHMENT0, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
        if (attached != color) return;
        // 只在首次绘制或主目标重建后查一次纹理格式，随后立即切换到局部快照。
        RVP_GlStateSync.bindTexture2D(color);
        int format = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
        directCopy = format == GL11.GL_RGBA8;
    }

    /** 只借用一个纹理单元。不切换绘制帧缓冲、视口或混合方程，不调用全屏合成状态保护。 */
    private static void render(int active, int w, int h, int target, int color) {
        int unit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int vao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean writeDepth = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, colorMask);
        boolean samplers = GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_sampler_objects;
        int sampler = samplers ? GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, 0) : 0;
        // 通过现有同步入口切换实际显卡和引擎缓存，保留光影模组的上游绑定。
        if (unit != GL13.GL_TEXTURE0) RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
        int texture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int read = target;
        try {
            if (sampler != 0) GL33.glBindSampler(0, 0);
            if (sourceTexture != color) checkSource(color);
            if (!directCopy) {
                read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
                if (read != target) RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target);
            }
            if (patch == 0) {
                patch = GL11.glGenTextures();
                array = GL30.glGenVertexArrays();
                RVP_GlStateSync.bindTexture2D(patch);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIDE, SIDE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            } else {
                RVP_GlStateSync.bindTexture2D(patch);
            }
            GL30.glBindVertexArray(array);
            // 直接使用已注册的程序和缓存的参数位置，不触发 ShaderInstance 的混合历史与逐喷口绑定。
            RVP_GlStateSync.useProgram(shader.getId());
            GL20.glUniform1i(locScene, 0);
            if (!depth) RVP_GlStateSync.depthTest(true);
            if (writeDepth) RVP_GlStateSync.depthMask(false);
            if (blend) RVP_GlStateSync.blend(false);
            if (cull) RVP_GlStateSync.cull(false);
            RVP_GlStateSync.colorMask(true, true, true, false);
            drawJets(active, w, h, color);
        } finally {
            // 只还原本通道借过的状态。使用同步入口交还原版及 Oculus 的程序和纹理。
            RVP_GlStateSync.colorMask(colorMask.get(0) != 0, colorMask.get(1) != 0,
                    colorMask.get(2) != 0, colorMask.get(3) != 0);
            if (cull) RVP_GlStateSync.cull(true);
            if (blend) RVP_GlStateSync.blend(true);
            if (writeDepth) RVP_GlStateSync.depthMask(true);
            if (!depth) RVP_GlStateSync.depthTest(false);
            RVP_GlStateSync.useProgram(program);
            GL30.glBindVertexArray(vao);
            if (read != target) RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            RVP_GlStateSync.bindTexture2D(texture);
            if (sampler != 0) GL33.glBindSampler(0, sampler);
            if (unit != GL13.GL_TEXTURE0) RVP_GlStateSync.activeTexture(unit);
        }
    }

    /** 每架双发飞机尽量一次复制、一次实例化绘制。分散的喷口不扩大为整屏矩形。 */
    private static void drawJets(int active, int w, int h, int color) {
        int budget = SIDE * SIDE;
        for (int i = 0; i < active; ++i) {
            RVP_HeatRegion rect = regions[i];
            if (rect.w * rect.h > budget) continue;
            // 只有相邻喷口的联合矩形开销可控时才合并，两个实例读取同一份原始场景。
            boolean pair = i + 1 < active && rect.pair(regions[i + 1], budget);
            budget -= rect.w * rect.h;
            if (directCopy) {
                GL43.glCopyImageSubData(color, GL11.GL_TEXTURE_2D, 0, rect.x, rect.y, 0,
                        patch, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, rect.w, rect.h, 1);
            } else {
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, rect.x, rect.y, rect.w, rect.h);
            }
            GL20.glUniform4f(locRegion, rect.x, rect.y, rect.w, rect.h);
            GL20.glUniform4f(locScreen, 2f / w, 2f / h, rect.endDepth, pair ? regions[i + 1].endDepth : 0);
            putJet(i, locJet, locFlow);
            if (pair) putJet(++i, locJetB, locFlowB);
            GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 8, pair ? 2 : 1);
            // 记录实际复制尺寸与绘制次数，统计关闭时不计时也不查询 GPU。
            if (RVP_RenderPerformance.enabled()) {
                RVP_RenderPerformance.copy(rect.w, rect.h, 4);
                RVP_RenderPerformance.draw((long) rect.w * rect.h * (pair ? 2 : 1), 0);
            }
        }
    }

    /** 每个实例使用自己的起点、终点、深度、半径和噪声相位。 */
    private static void putJet(int i, int locAxis, int locParams) {
        float[] j = jets[i];
        RVP_HeatRegion r = regions[i];
        GL20.glUniform4f(locAxis, j[0], j[1], r.endX, r.endY);
        GL20.glUniform4f(locParams, r.radius, j[7], j[8], j[2]);
    }
}
