package org.ywzj.rvp.client.visual.shockwave;

import org.ywzj.rvp.client.performance.RVP_RenderMetric;
import org.ywzj.rvp.client.performance.RVP_RenderStage;
import org.ywzj.rvp.client.performance.RVP_RenderPerformance;
import com.mojang.logging.LogUtils;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraftforge.client.event.RegisterShadersEvent;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.slf4j.Logger;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.render.RVP_GlStateSync;
import org.ywzj.rvp.client.render.RVP_BlendModeState;
import org.ywzj.rvp.weapon.visual.RVP_PressureWaveGeometry;
import org.ywzj.rvp.weapon.visual.RVP_ShockwaveRuntimeTuning;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.List;

/**
 * 正面压力波合成：提前保存世界深度，最后读取背景，中心通透、白雾内浓外淡，外层保留透明空气折射。
 * 不改主画面深度，不借用其它模组的纹理，也不假定当前一定绑定 Minecraft 主缓冲。
 */
final class RVP_PressureWavePass {
    /** 只读首帧状态日志，供实际客户端区分程序、附件和外部采样状态故障。 */
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 普通冲击波独立程序，核爆沿用其原有入口。 */
    private ShaderInstance shader;
    /** 每层五组 vec4，依次为爆心与内径、外径与强度、雾形与年龄、裁剪框、色散。 */
    private static final int LAYER_FLOATS = 20;
    /** 同一批最多 16 个波面，每个波面两层，共用一块参数上传区。 */
    private final FloatBuffer instances = org.lwjgl.BufferUtils.createFloatBuffer(
            LAYER_FLOATS * 2 * RVP_ShockwaveRenderer.MAX_WAVES);
    /** 当前程序中连续波层参数表的首地址，资源重载后重新查询。 */
    private int waveDataLocation = -1;
    /** 当前轮次在参数表中的起始层索引位置。 */
    private int firstWaveLocation;
    /** 当前背景副本；半精度浮点避免光影画面中超过 1 的颜色被截断。 */
    private int sceneColor;
    /** 全屏波面交替写入的第二张颜色纹理，首次需要时才分配。 */
    private int alternateColor;
    /** 仅挂接自有颜色纹理的临时绘制目标。 */
    private int waveFramebuffer;
    /** 当前着色器是否能复现显卡的八位颜色舍入，首次遇到线性 RGBA8 时检查。 */
    private Boolean byteRounding;
    /** 实例矩形和偏移视口共用的全屏三角形原始插值坐标。 */
    private int rasterUV;
    /** 已缓存插值表的窗口横向偏移。 */
    private int rasterX;
    /** 已缓存插值表的窗口纵向偏移。 */
    private int rasterY;
    /** 当前深度副本，使用最近点采样，避免物体边缘的深度被插值。 */
    private int sceneDepth;
    /** 半宽高与三分之一宽高的积分场，按需分配，跨档切换时复用。 */
    private final int[] opticalFields = new int[2];
    /** 当前程序的积分场读写模式位置，和波层参数表一起刷新。 */
    private int fieldModeLocation;
    /** 副本宽度（像素）。 */
    private int width;
    /** 副本高度（像素）。 */
    private int height;
    /** 本帧世界深度是否已保存；一次合成后立即失效，禁止沿用上一帧的遮挡。 */
    private boolean depthReady;
    /** 保存深度时的视口（左、下、宽、高）；合成时须完全一致，避免窗口变化导致错位。 */
    private final int[] depthViewport = new int[4];
    /** 全屏三角形和实例矩形共用的顶点数组，不触碰原版 BufferUploader 的绑定缓存。 */
    private int vertexArray;
    /** 全屏三角形顶点缓冲。 */
    private int vertexBuffer;

    /**
     * 一帧内不可变的空气层输入。
     * @param center 爆心观察空间坐标
     * @param innerRadius 内半径（格）
     * @param outerRadius 外半径（格）
     * @param brightness 凝结雾强度
     * @param fade 整体淡出与透明度倍率
     * @param refraction 背景折射倍率
     * @param dispersion 折射色散倍率
     * @param age 标准动画年龄（tick）
     * @param bounds 保守屏幕范围
     * @param noiseOrigin 按爆心区分的低频雾形偏移，不随相机转动
     */
    record Wave(Vector3f center, float innerRadius, float outerRadius, float brightness, float fade,
                float refraction, float dispersion, float age, RVP_PressureWaveGeometry.Bounds bounds,
                Vector3f noiseOrigin) { }

    /** 内浓外淡的凝结雾之后叠加透明压力波前；两层中心通透，波前不额外加白光。 */
    static void appendLayers(List<Wave> target, Wave body, RVP_ShockwaveRuntimeTuning.Snapshot tuning,
            float standardAge) {
        target.add(body);
        // 调用独立推力包络，仅加强短促的背景推挤和其后回弹，不改变已认可的雾量、范围与时长。
        float force = tuning.pressureRefraction(standardAge);
        if (force * body.fade <= 0.0001F) { return; }
        // 调用前沿厚度换算，把折射集中到外侧薄层，避免整团空气均匀晃动、显得松软。
        float width = tuning.pressureThickness(standardAge);
        if (width <= 0.0001F) { return; }
        target.add(new Wave(body.center, body.outerRadius * (1 - width), body.outerRadius,
                0, body.fade, force, body.dispersion, body.age, body.bounds, body.noiseOrigin));
    }

    void registerShader(RegisterShadersEvent event) throws IOException {
        // 调用 RVP 资源命名入口，注册获准新增的内浓外淡程序；正面中心仍保持通透。
        event.registerShader(new ShaderInstance(event.getResourceProvider(),
                RVP_MOD.modLocation("pressure_wave_mist_gradient"), DefaultVertexFormat.POSITION), loaded -> {
                    shader = loaded;
                    byteRounding = null;
                    waveDataLocation = -1;
                });
    }

    /**
     * 在世界绘制阶段保存真实遮挡；末尾的过载、热成像等画面处理可能把主缓冲深度写成整屏常数。
     * 这里只复制深度，颜色仍在完整世界合成后读取，以兼容 Fabulous 的天气独立缓冲。
     */
    boolean captureDepth() {
        RenderSystem.assertOnRenderThread();
        depthReady = false;
        if (shader == null) { return false; }
        // 调用通用性能范围，默认关闭时不申请显卡查询；所有提前返回和异常均自动封口。
        try (var performance = RVP_RenderPerformance.scope(RVP_RenderStage.PRESSURE_DEPTH)) {
            // 调用状态作用域，复制过程中不改变其它世界效果使用的绑定、裁剪或采样状态。
            try (State state = new State()) {
                // 调用实际附件查询；不假定世界一定使用 Minecraft 主缓冲或某一种深度格式。
                if (state.viewport[2] <= 0 || state.viewport[3] <= 0 || state.drawBuffers[0] == GL11.GL_NONE
                        || !state.hasDepth()) { return false; }
                // 调用副本分配和深度复制，每帧只在后处理之前读取一次世界遮挡。
                ensureSize(state.viewport[2], state.viewport[3]);
                copyScene(sceneDepth, state.viewport, 0, 0, width, height);
                // 调用深度复制字节估算，32位目标不冒充实际显存带宽。
                RVP_RenderPerformance.copy(state.viewport[2], state.viewport[3], 4);
                System.arraycopy(state.viewport, 0, depthViewport, 0, depthViewport.length);
                depthReady = true;
                return true;
            }
        }
    }

    /** 本帧没有可见波面或世界已失效时，丢弃未消费的深度，不能供下一帧使用。 */
    void discardDepth() { depthReady = false; }

    /** 只在新波面的首帧由调试日志调用；不绑定或修改任何绘制状态。 */
    void logFrameState() {
        int framebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int attachment = framebuffer == 0 ? GL11.GL_DEPTH : GL30.GL_DEPTH_ATTACHMENT;
        int depthType = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, attachment,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
        // 仅在显卡支持时查询独立采样器对象，调试日志也须兼容原版允许的 OpenGL 3.2。
        var capabilities = GL.getCapabilities();
        boolean samplerSupported = capabilities.OpenGL33 || capabilities.GL_ARB_sampler_objects;
        int sampler0 = samplerSupported ? GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, 0) : -1;
        int sampler1 = samplerSupported ? GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, 1) : -1;
        LOGGER.debug("RVP冲击波绘制状态: shaderLoaded={} worldDepthReady={} framebuffer={} drawBuffer={} depthType={} sampler0={} sampler1={} depthMinFilter={}",
                shader != null, depthReady, framebuffer, GL11.glGetInteger(GL20.GL_DRAW_BUFFER0), depthType, sampler0, sampler1,
                sampler1 <= 0 ? 0 : GL33.glGetSamplerParameteri(sampler1, GL11.GL_TEXTURE_MIN_FILTER));
    }

    void render(Matrix4f projection, Matrix4f view, List<Wave> waves) {
        boolean ready = depthReady;
        depthReady = false;
        if (shader == null || !ready) { return; }
        // 调用通用性能范围，默认关闭时不申请显卡查询；所有提前返回和异常均自动封口。
        try (var performance = RVP_RenderPerformance.scope(RVP_RenderStage.PRESSURE)) {
            RenderSystem.assertOnRenderThread();
            // 调用状态作用域，在异常、窗口缩放和不同光影缓冲下都恢复调用前的 GL 状态。
            try (State state = new State()) {
                // 两阶段视口必须相同；窗口变化时跳过本帧，下一帧重新保存，不能临时读取已被改写的深度。
                if (state.viewport[2] <= 0 || state.viewport[3] <= 0 || state.drawBuffers[0] == GL11.GL_NONE
                        || !Arrays.equals(state.viewport, depthViewport)) { return; }
                shader.setSampler("SceneColor", sceneColor);
                shader.setSampler("SceneDepth", sceneDepth);
                shader.setSampler("OpticalField", sceneDepth);
                shader.setSampler("RasterUV", sceneDepth);
                shader.safeGetUniform("InverseProjection").set(new Matrix4f(projection).invert());
                shader.safeGetUniform("ViewToWorld").set(new Matrix3f(view).invert());
                shader.safeGetUniform("ProjectionScale").set(projection.m00(), projection.m11());
                shader.safeGetUniform("ScreenSize").set((float) width, (float) height);
                GL30.glBindVertexArray(vertexArray);
                // 调用双向状态同步，不能继承 DH 回调留下的错误引擎缓存。
                RVP_GlStateSync.depthTest(false);
                RVP_GlStateSync.depthMask(false);
                RVP_GlStateSync.cull(false);
                RVP_GlStateSync.scissor(true);
                GL11.glDisable(GL11.GL_STENCIL_TEST);
                RVP_GlStateSync.colorMask(true, true, true, true);
                // 场景与深度使用各自纹理参数，不能沿用外部阴影比较或要求 mipmap 的采样器。
                if (state.samplerSupported) {
                    for (int unit = 0; unit < state.samplers.length; unit++) { GL33.glBindSampler(unit, 0); }
                }
                // 只写调用方正在显示的第一个颜色附件，不能污染光影的其它材质缓冲。
                GL11.glDrawBuffer(state.drawBuffers[0]);
                shader.safeGetUniform("CompositeMode").set(0);
                // 相交波面按原顺序合成，互不采样的波面共用同一轮背景快照。
                Layers[] batch = new Layers[waves.size()];
                int count = 0;
                for (int i = 0; i < waves.size(); i++) {
                    Wave body = waves.get(i);
                    // 连续全屏层按原顺序交替合成。外部裁剪不能被全屏透传覆盖。
                    if (!state.scissorEnabled && fullScreen(body) && state.colorMode() != 0) {
                        int end = i + 1;
                        while (end < waves.size() && fullScreen(waves.get(end))) { end++; }
                        if (end - i >= 2 && canAlternate(state)) {
                            if (count > 0) { renderBatch(state, batch, count); count = 0; }
                            renderFullScreen(state, projection, waves, i, end);
                            i = end - 1;
                            continue;
                        }
                    }
                    // appendLayers 的两层共用同一个投影范围；单层事件无需刷新第二次。
                    Wave front = i + 1 < waves.size() && body.bounds.equals(waves.get(i + 1).bounds)
                            && body.outerRadius == waves.get(i + 1).outerRadius && body.center.equals(waves.get(i + 1).center)
                            ? waves.get(i + 1) : null;
                    Layers next = state.layers(body, front, projection);
                    if (next == null) { continue; }
                    if (next.front != null) { i++; }
                    for (int j = 0; j < count; j++) {
                        // 只读余量可以重合；任一方会读取另一方的写入时必须先提交之前的波面。
                        if (next.dependsOn(batch[j]) || state.colorMode() == 0) {
                            renderBatch(state, batch, count);
                            count = 0;
                            break;
                        }
                    }
                    batch[count++] = next;
                }
                if (count > 0) { renderBatch(state, batch, count); }
            }
        }
    }

    /** 只有覆盖整个视口的裁剪框才能完全替换下一张背景。 */
    private static boolean fullScreen(Wave wave) {
        var b = wave.bounds;
        return b.left() <= -1 && b.bottom() <= -1 && b.right() >= 1 && b.top() >= 1;
    }

    /** 只有原目标的逐层颜色精度可复现时才交替写入。 */
    private boolean canAlternate(State state) {
        if (state.colorMode() == 1) { return true; }
        if (byteRounding == null) {
            // 不改变其它渲染器的像素打包缓冲或跳行参数。
            if (GL11.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER_BINDING) != 0
                    || GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS) != 0
                    || GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS) != 0) { return false; }
            byteRounding = checkByteRounding(state);
        }
        return byteRounding;
    }

    /** 一次检查 255 个量化分界的两侧。不同驱动舍入不一致时继续使用原目标逐层写回。 */
    private boolean checkByteRounding(State state) {
        int probe = createTexture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_NEAREST, 256, 1);
        try {
            // 在独立附件生成一行边界样本，不读回游戏画面。
            drawAuxiliary(probe, 0, 0, 256, 1, -2);
            java.nio.ByteBuffer pixels = org.lwjgl.BufferUtils.createByteBuffer(256 * 4);
            RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
            RVP_GlStateSync.bindTexture2D(probe);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            for (int i = 0; i < 255; i++) {
                if ((pixels.get(4 * i) & 255) != i || (pixels.get(4 * i + 1) & 255) != i + 1) {
                    return false;
                }
            }
            return true;
        } finally {
            // 即使舍入不匹配也必须让随后的局部路径回到原视口。
            bindOutput(state);
            shader.safeGetUniform("CompositeMode").set(0);
            RenderSystem.deleteTexture(probe);
        }
    }

    /** 将当前辅助纹理设为唯一写入附件，不改动场景的读取绑定。 */
    private void bindTarget(int texture) {
        if (waveFramebuffer == 0) { waveFramebuffer = GL30.glGenFramebuffers(); }
        RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, waveFramebuffer);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, texture, 0);
    }

    /** 把最终结果直接写回原目标，恢复窗口偏移。 */
    private void bindOutput(State state) {
        RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, state.drawFramebuffer);
        GL11.glViewport(state.viewport[0], state.viewport[1], width, height);
        GL11.glScissor(state.viewport[0], state.viewport[1], width, height);
    }

    /** 只在初始化时绘制插值表或量化样本，不计入冲击波层数。 */
    private void drawAuxiliary(int texture, int x, int y, int w, int h, int mode) {
        bindTarget(texture);
        GL11.glViewport(x, y, w, h);
        GL11.glScissor(x, y, w, h);
        shader.safeGetUniform("CompositeMode").set(mode);
        shader.apply();
        try {
            RVP_GlStateSync.blend(false);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            shader.clear();
        }
    }

    /** 偏移视口变为零原点后，硬件插值末位会变化。保留原插值避免折射逐层放大误差。 */
    private void prepareRasterUV(int x, int y) {
        if (rasterUV == 0 || x != rasterX || y != rasterY) {
            if (rasterUV != 0) { RenderSystem.deleteTexture(rasterUV); }
            rasterX = x;
            rasterY = y;
            // 尺寸和原点不变时，实例矩形与双缓冲跨帧复用同一张表。
            rasterUV = createTexture(GL30.GL_RG32F, GL30.GL_RG, GL11.GL_NEAREST, width + x, height + y);
            drawAuxiliary(rasterUV, x, y, width, height, -1);
        }
        shader.setSampler("RasterUV", rasterUV);
        shader.safeGetUniform("RasterOrigin").set((float) x, (float) y);
    }

    /** 只对连续大范围重叠的波面降低积分场宽高。每个双层波面按投影裁剪框计两次工作量。 */
    static int fieldDivisor(int layers, long coveredPixels, int width, int height) {
        long screen = (long) width * height;
        // 至少 8 层且累计覆盖 6 屏才启用，积分场短边至少 360 像素。
        if (layers >= 16 && coveredPixels >= 12 * screen && Math.min(width, height) >= 1080) { return 3; }
        if (layers >= 8 && coveredPixels >= 6 * screen && Math.min(width, height) >= 720) { return 2; }
        return 1;
    }

    /** 低分辨率只存每层的偏移与雾量。解绑旧输入后才能把同一张纹理挂为绘制目标。 */
    private void integrateField(int field, int w, int h) {
        RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE3);
        RVP_GlStateSync.bindTexture2D(sceneDepth);
        bindTarget(field);
        GL11.glViewport(0, 0, w, h);
        GL11.glScissor(0, 0, w, h);
        GL20.glUniform1i(fieldModeLocation, 1);
        RVP_RenderPerformance.draw((long) w * h, 8);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        GL11.glViewport(0, 0, width, height);
    }

    /** 首层复制一次外部背景，后续层只读上一层的结果，末层直接写回原目标。 */
    private void renderFullScreen(State state, Matrix4f projection, List<Wave> waves, int start, int end) {
        if (alternateColor == 0) {
            // 与原背景副本保持相同的浮点精度和滤波。
            alternateColor = createTexture(GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_LINEAR, width, height);
        }
        copyScene(sceneColor, state.viewport, 0, 0, width, height);
        RVP_RenderPerformance.copy(width, height, 8);
        int x = state.viewport[0], y = state.viewport[1];
        boolean offset = x != 0 || y != 0;
        // 复用精确球面裁剪，先累计实际绘制框，离屏波面和双缓冲透传区域不计入负载。
        Rect[] areas = new Rect[end - start];
        long coveredPixels = 0;
        for (int i = start; i < end; i++) {
            Rect box = state.project(waves.get(i), projection);
            areas[i - start] = box;
            coveredPixels += box.pixels();
        }
        int divisor = fieldDivisor(areas.length, coveredPixels, width, height);
        int reducedWidth = (width + divisor - 1) / divisor;
        int reducedHeight = (height + divisor - 1) / divisor;
        int field = 0;
        if (divisor > 1) {
            int slot = divisor - 2;
            if (opticalFields[slot] == 0) {
                opticalFields[slot] = createTexture(GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_LINEAR,
                        reducedWidth, reducedHeight);
            }
            field = opticalFields[slot];
        } else if (offset) {
            // 原分辨率路径沿用原始插值坐标。
            prepareRasterUV(x, y);
        }
        // 1/2 对应半精度原点/偏移，3/4 对应通过舍入检查的八位原点/偏移。
        shader.safeGetUniform("CompositeMode").set((offset ? 2 : 1) + (state.colorMode() == 2 ? 2 : 0));
        GL11.glViewport(0, 0, width, height);
        GL11.glScissor(0, 0, width, height);
        // 第一层铺满未初始化的临时纹理；原输出保持初始背景，末层写回所有波面的并集。
        Rect previous = new Rect(0, 0, width, height);
        Rect total = Rect.EMPTY;
        // 一次上传连续全屏波面，仍按顺序切换读写纹理，逐层保留折射和颜色舍入。
        instances.clear();
        for (int i = start; i < end; i++) { pack(waves.get(i), Rect.EMPTY); }
        shader.apply();
        try {
            // 同一组内仅切换参数起点，避免逐层重新绑定程序和上传参数。
            uploadLayers();
            int source = sceneColor;
            RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
            for (int i = start; i < end; i++) {
                int target = source == sceneColor ? alternateColor : sceneColor;
                boolean last = i == end - 1;
                // 交替目标仍按原顺序更新，背景颜色不降采样。
                RVP_GlStateSync.bindTexture2D(source);
                Rect current = areas[i - start];
                total = total.union(current);
                Rect area = last ? total : previous.union(current);
                GL20.glUniform1i(firstWaveLocation, i - start);
                // 先在当前档位计算八步积分，切回场景附件后再作为全尺寸合成的输入。
                if (field != 0 && area != Rect.EMPTY) { integrateField(field, reducedWidth, reducedHeight); }
                if (last) { bindOutput(state); }
                else { bindTarget(target); }
                if (area != Rect.EMPTY) {
                    if (field != 0) {
                        // 输出已切回全尺寸目标，第三号单元读取当前层积分场。
                        RVP_GlStateSync.bindTexture2D(field);
                        RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
                        GL20.glUniform1i(fieldModeLocation, 2);
                    }
                    GL11.glScissor((last ? x : 0) + area.left, (last ? y : 0) + area.bottom,
                            area.right - area.left, area.top - area.bottom);
                    RVP_RenderPerformance.add(RVP_RenderMetric.ITEMS, 1);
                    // 仍按全像素八步记上界，边界和被遮挡的可见区间可能需要原分辨率重算。
                    RVP_RenderPerformance.draw(area.pixels(), 8);
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                }
                previous = current;
                source = target;
            }
        } finally {
            // 后续局部实例和辅助绘制不能继承上一个全屏批次的读取模式。
            if (field != 0) { GL20.glUniform1i(fieldModeLocation, 0); }
            shader.clear();
        }
        // 之后可能还有局部波面，恢复原位绘制的采样与丢弃规则。
        shader.setSampler("SceneColor", sceneColor);
        shader.setSampler("RasterUV", sceneDepth);
        shader.safeGetUniform("CompositeMode").set(0);
    }

    /** 两层的写入框相同，首次复制覆盖两层最远取色范围。坐标相对视口原点。 */
    record Layers(Wave body, Wave front, Rect draw, Rect samples) {
        /** 读写范围须双向检查，波前和雾层的折射强度可以不同。 */
        boolean dependsOn(Layers other) {
            return samples.intersects(other.draw) || other.samples.intersects(draw);
        }
    }

    /** 视口像素矩形，右边界和上边界不包含在内。 */
    record Rect(int left, int bottom, int right, int top) {
        /** 球面在视口外时没有需要更新的像素。 */
        static final Rect EMPTY = new Rect(0, 0, 0, 0);

        /** 双缓冲需要透传此前改动，空框不应把范围扩展到原点。 */
        Rect union(Rect other) {
            if (this == EMPTY) { return other; }
            if (other == EMPTY || equals(other)) { return this; }
            return new Rect(Math.min(left, other.left), Math.min(bottom, other.bottom),
                    Math.max(right, other.right), Math.max(top, other.top));
        }

        /** 余量超过绘制框短边时，预先复制大块背景实测更慢，保留逐层复制。 */
        boolean sharePadding(int pad) {
            return pad <= Math.min(right - left, top - bottom);
        }

        /** 裁剪框覆盖的像素数量，用于合并提交后的实际工作量统计。 */
        long pixels() { return (long) (right - left) * (top - bottom); }

        /** 只接触边界的矩形没有公共像素，可同批处理。 */
        boolean intersects(Rect other) {
            return left < other.right && right > other.left && bottom < other.top && top > other.bottom;
        }
    }

    /** 同批各波面互不覆盖，分两轮复制与绘制，避免每次绘制后立即读回。 */
    private void renderBatch(State state, Layers[] batch, int count) {
        int[] viewport = state.viewport;
        if (count > 1) {
            // 实例矩形不能重新插值屏幕 UV，沿用原全屏三角形在当前视口的精确结果。
            prepareRasterUV(viewport[0], viewport[1]);
            bindOutput(state);
        }
        // 先按雾层、压力前沿顺序紧凑排列，单层事件不占用第二轮的实例。
        instances.clear();
        Rect bounds = Rect.EMPTY;
        for (int i = 0; i < count; i++) {
            pack(batch[i].body, batch[i].draw);
            bounds = bounds.union(batch[i].draw);
        }
        for (int i = 0; i < count; i++) {
            if (batch[i].front != null) { pack(batch[i].front, batch[i].draw); }
        }
        int fronts = instances.position() / LAYER_FLOATS - count;
        shader.safeGetUniform("CompositeMode").set(count > 1 ? -3 : 0);
        shader.apply();
        try {
            // 同一组内仅切换参数起点，避免逐层重新绑定程序和上传参数。
            uploadLayers();
            GL11.glScissor(viewport[0] + bounds.left, viewport[1] + bounds.bottom,
                    bounds.right - bounds.left, bounds.top - bounds.bottom);
            for (int layer = 0; layer < (fronts == 0 ? 1 : 2); layer++) {
                long pixels = 0;
                for (int i = 0; i < count; i++) {
                    Layers pair = batch[i];
                    if (layer == 1 && pair.front == null) { continue; }
                    // 第二轮只刷新雾层写过的区域，外围仍复用第一轮的折射余量。
                    Rect area = layer == 0 ? pair.samples : pair.draw;
                    int w = area.right - area.left;
                    int h = area.top - area.bottom;
                    copyScene(sceneColor, viewport, area.left, area.bottom, w, h);
                    RVP_RenderPerformance.copy(w, h, 8);
                    pixels += pair.draw.pixels();
                }
                int items = layer == 0 ? count : fronts;
                GL20.glUniform1i(firstWaveLocation, layer == 0 ? 0 : count);
                RVP_RenderPerformance.add(RVP_RenderMetric.ITEMS, items);
                RVP_RenderPerformance.draw(pixels, 8);
                if (count == 1) { GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3); }
                else { GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, items); }
            }
        } finally {
            shader.clear();
        }
        if (count > 1) {
            shader.setSampler("RasterUV", sceneDepth);
            shader.safeGetUniform("CompositeMode").set(0);
        }
    }

    /** 与普通波面顶点程序的五组参数一一对应，裁剪框坐标相对于视口原点。 */
    private void pack(Wave wave, Rect box) {
        instances.put(wave.center.x).put(wave.center.y).put(wave.center.z).put(wave.innerRadius);
        instances.put(wave.outerRadius).put(wave.brightness)
                .put(wave.brightness == 0 && wave.refraction == 0 ? 0F : wave.fade).put(wave.refraction);
        instances.put(wave.noiseOrigin.x).put(wave.noiseOrigin.y).put(wave.noiseOrigin.z).put(wave.age);
        instances.put(box.left).put(box.bottom).put(box.right).put(box.top);
        instances.put(wave.dispersion).put(0F).put(0F).put(0F);
    }

    /** 程序已绑定，一次上传本批所有波层。 */
    private void uploadLayers() {
        RVP_GlStateSync.blend(false);
        instances.flip();
        if (waveDataLocation < 0) {
            waveDataLocation = GL20.glGetUniformLocation(shader.getId(), "WaveData[0]");
            firstWaveLocation = GL20.glGetUniformLocation(shader.getId(), "FirstWave");
            fieldModeLocation = GL20.glGetUniformLocation(shader.getId(), "FieldMode");
        }
        GL20.glUniform4fv(waveDataLocation, instances);
    }

    /** 只在首次使用或窗口尺寸改变时创建显存资源；不生成或修改任何磁盘贴图。 */
    private void ensureSize(int requestedWidth, int requestedHeight) {
        if (sceneColor != 0 && width == requestedWidth && height == requestedHeight) { return; }
        // 调用本合成器的释放入口，窗口缩放后不保留旧尺寸显存。
        release();
        width = requestedWidth;
        height = requestedHeight;
        // 调用统一纹理分配，颜色采用线性采样，深度采用最近点采样。
        sceneColor = createTexture(GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_LINEAR, width, height);
        sceneDepth = createTexture(GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT, GL11.GL_NEAREST, width, height);
        vertexArray = GL30.glGenVertexArrays();
        vertexBuffer = GL15.glGenBuffers();
        GL30.glBindVertexArray(vertexArray);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vertexBuffer);
        // 前三点仍是原全屏三角形；实例矩形用顶点编号生成四角，第四点仅补齐输入范围。
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER,
                new float[] {-1, -1, 0, 3, -1, 0, -1, 3, 0, 0, 0, 0}, GL15.GL_STATIC_DRAW);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 3 * Float.BYTES, 0L);
    }

    /** 创建只属于本合成器的二维纹理，不改变调用方场景纹理的采样参数。 */
    private int createTexture(int internalFormat, int format, int filter, int width, int height) {
        int texture = GL11.glGenTextures();
        // 调用双向纹理同步，新建显存不允许写到外部原生恢复后的错误绑定上。
        RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
        RVP_GlStateSync.bindTexture2D(texture);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, width, height, 0, format, GL11.GL_FLOAT, 0L);
        return texture;
    }

    /** 从实际绘制缓冲的当前视口复制；深度复制允许原场景使用不同精度的深度格式。 */
    private static void copyScene(int texture, int[] viewport, int x, int y, int w, int h) {
        // 调用双向纹理同步，颜色和深度副本始终写入指定的自有对象。
        RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
        RVP_GlStateSync.bindTexture2D(texture);
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x, y, viewport[0] + x, viewport[1] + y, w, h);
    }

    /** 退出世界或缩放窗口时释放临时显存，注册的着色器由 Minecraft 资源重载管理。 */
    void release() {
        depthReady = false;
        Arrays.fill(depthViewport, 0);
        for (int field : opticalFields) {
            if (field != 0) { RenderSystem.deleteTexture(field); }
        }
        Arrays.fill(opticalFields, 0);
        if (rasterUV != 0) { RenderSystem.deleteTexture(rasterUV); rasterUV = 0; }
        if (waveFramebuffer != 0) { GL30.glDeleteFramebuffers(waveFramebuffer); waveFramebuffer = 0; }
        if (alternateColor != 0) { RenderSystem.deleteTexture(alternateColor); alternateColor = 0; }
        if (sceneColor != 0) { RenderSystem.deleteTexture(sceneColor); sceneColor = 0; }
        if (sceneDepth != 0) { RenderSystem.deleteTexture(sceneDepth); sceneDepth = 0; }
        if (vertexBuffer != 0) { GL15.glDeleteBuffers(vertexBuffer); vertexBuffer = 0; }
        if (vertexArray != 0) { GL30.glDeleteVertexArrays(vertexArray); vertexArray = 0; }
        width = 0;
        height = 0;
    }

    /** 只保存本 pass 会触碰的状态；不改观察矩阵、投影矩阵、视口或世界深度。 */
    private static final class State implements AutoCloseable {
        /** 原 Shader/Effect 混合调用历史，不能用进入时实际的 GL_BLEND 开关替代。 */
        private final RVP_BlendModeState blendModeState = RVP_BlendModeState.capture();
        /** 进入时实际绘制缓冲，不能替换成猜测的主缓冲。 */
        private final int drawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        /** 进入时读取缓冲。 */
        private final int readFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        /** 绘制缓冲原有的读取附件。 */
        private final int sourceReadBuffer;
        /** 绘制缓冲原有的颜色输出附件列表。 */
        private final int[] drawBuffers;
        /** 原视口，复制时保留其偏移量。 */
        private final int[] viewport = new int[4];
        /** 调用方是否已启用剪裁。 */
        private final boolean scissorEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        /** 调用方原剪裁矩形。 */
        private final int[] scissorBox = new int[4];
        /** 原着色程序。 */
        private final int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        /** RenderSystem 的原 Java 着色器指针。 */
        private final ShaderInstance previousShader = RenderSystem.getShader();
        /** 原顶点数组。 */
        private final int vertexArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        /** 原顶点缓冲。 */
        private final int arrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        /** 原活动纹理单元。 */
        private final int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        /** 本程序使用的四个纹理单元的原绑定。 */
        private final int[] textures = new int[4];
        /** 四个输入单元原有的独立采样器；没有独立采样器支持时不查询、不调用。 */
        private final int[] samplers = new int[4];
        /** 保持原版允许的 OpenGL 3.2 下限，不能无条件调用 GL 3.3 采样器入口。 */
        private final boolean samplerSupported = GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_sampler_objects;
        /** 原模板测试开关，特效只在自己的作用域内关闭。 */
        private final boolean stencil = GL11.glIsEnabled(GL11.GL_STENCIL_TEST);
        /** 原颜色写掩码，防止合成被外部遮罩截成缺色画面。 */
        private final boolean[] colorMask = new boolean[4];
        /** 原深度测试开关。 */
        private final boolean depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        /** 原深度写掩码。 */
        private final boolean depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        /** 原背面剔除开关。 */
        private final boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        /** 原混合开关。 */
        private final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        /** 原 RGB 源混合因子。 */
        private final int blendSourceRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        /** 原 RGB 目标混合因子。 */
        private final int blendDestinationRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        /** 原 Alpha 源混合因子。 */
        private final int blendSourceAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        /** 原 Alpha 目标混合因子。 */
        private final int blendDestinationAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        /** 原 RGB 混合方程；仅恢复因子并不能撤销 GL_MAX、减法等方程。 */
        private final int blendEquationRgb = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB);
        /** 原 Alpha 混合方程，允许与 RGB 不同。 */
        private final int blendEquationAlpha = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA);

        private State() {
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, scissorBox);
            java.nio.ByteBuffer mask = org.lwjgl.BufferUtils.createByteBuffer(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
            for (int channel = 0; channel < colorMask.length; channel++) { colorMask[channel] = mask.get(channel) != 0; }
            int[] attachments = new int[GL11.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS)];
            int count = 1;
            for (int index = 0; index < attachments.length; index++) {
                attachments[index] = GL11.glGetInteger(GL20.GL_DRAW_BUFFER0 + index);
                if (attachments[index] != GL11.GL_NONE) { count = index + 1; }
            }
            drawBuffers = Arrays.copyOf(attachments, count);
            for (int unit = 0; unit < textures.length; unit++) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
                textures[unit] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                if (samplerSupported) { samplers[unit] = GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, unit); }
            }
            GL13.glActiveTexture(activeTexture);
            // 调用双向 FBO 同步，读取目标与当前绘制目标配对，兼容已安装 Oculus 的无光影路径。
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, drawFramebuffer);
            sourceReadBuffer = GL11.glGetInteger(GL11.GL_READ_BUFFER);
            GL11.glReadBuffer(drawBuffers[0]);
        }

        /** 同帧只查询一次目标精度；未知格式仍逐层回写原目标。 */
        private int mode = -1;

        private int colorMode() {
            if (mode >= 0) { return mode; }
            mode = 0;
            if (drawFramebuffer == 0 || viewport[0] < 0 || viewport[1] < 0 || GL11.glGetInteger(GL13.GL_SAMPLES) > 1) { return mode; }
            int sizeLimit = GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
            if (viewport[0] > sizeLimit - viewport[2] || viewport[1] > sizeLimit - viewport[3]) { return mode; }
            int attachment = drawBuffers[0];
            int target = GL30.GL_DRAW_FRAMEBUFFER;
            int type = GL30.glGetFramebufferAttachmentParameteri(target, attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE);
            int bits = GL30.glGetFramebufferAttachmentParameteri(target, attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE);
            if (GL30.glGetFramebufferAttachmentParameteri(target, attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_GREEN_SIZE) != bits
                    || GL30.glGetFramebufferAttachmentParameteri(target, attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_BLUE_SIZE) != bits
                    || GL30.glGetFramebufferAttachmentParameteri(target, attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE) != bits
                    || GL30.glGetFramebufferAttachmentParameteri(target, attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_COLOR_ENCODING) != GL11.GL_LINEAR) {
                return mode;
            }
            if (type == GL30.GL_UNSIGNED_NORMALIZED && bits == 8) { mode = 2; }
            if (type == GL11.GL_FLOAT && bits == 16) { mode = 1; }

            return mode;
        }

        /** 检查实际绘制缓冲的深度附件，兼容纹理、渲染缓冲以及窗口默认缓冲。 */
        private boolean hasDepth() {
            int attachment = drawFramebuffer == 0 ? GL11.GL_DEPTH : GL30.GL_DEPTH_ATTACHMENT;
            return GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, attachment,
                    GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) != GL11.GL_NONE
                    && GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, attachment,
                    GL30.GL_FRAMEBUFFER_ATTACHMENT_DEPTH_SIZE) > 0;
        }

        /** 把标准化范围转成窗口像素，并与原剪裁相交。 */
        private Rect project(Wave wave, Matrix4f projection) {
            // 仅收紧普通冲击波，不改变共用八角点算法的载具爆炸、光源和尾焰。
            var bounds = RVP_PressureWaveGeometry.sphereBounds(projection, wave.center.x, wave.center.y,
                    wave.center.z, wave.outerRadius, wave.bounds);
            if (bounds == null) { return Rect.EMPTY; }
            int left = viewport[0] + (int) Math.floor((bounds.left() * 0.5F + 0.5F) * viewport[2]);
            int bottom = viewport[1] + (int) Math.floor((bounds.bottom() * 0.5F + 0.5F) * viewport[3]);
            int right = viewport[0] + (int) Math.ceil((bounds.right() * 0.5F + 0.5F) * viewport[2]);
            int top = viewport[1] + (int) Math.ceil((bounds.top() * 0.5F + 0.5F) * viewport[3]);
            if (scissorEnabled) {
                left = Math.max(left, scissorBox[0]);
                bottom = Math.max(bottom, scissorBox[1]);
                right = Math.min(right, scissorBox[0] + scissorBox[2]);
                top = Math.min(top, scissorBox[1] + scissorBox[3]);
            }
            if (right <= left || top <= bottom) { return Rect.EMPTY; }
            // 将窗口裁剪框换回纹理坐标，复制时再加视口偏移。
            return new Rect(left - viewport[0], bottom - viewport[1],
                    right - viewport[0], top - viewport[1]);
        }

        private Layers layers(Wave wave, Wave front, Matrix4f projection) {
            // 精确写入范围外仍保留折射和双线性采样余量。
            Rect draw = project(wave, projection);
            if (draw == Rect.EMPTY) { return null; }
            float projectionY = projection.m11();
            // 两层分别按真实折射参数计算，不能假定压力波前一定更强。
            int pad = padding(wave, projectionY);
            if (front != null) {
                int shared = Math.max(pad, padding(front, projectionY));
                // 只有共享时才消费下一层，否则下一轮独立按它自己的采样范围复制。
                if (draw.sharePadding(shared)) { pad = shared; }
                else { front = null; }
            }
            return new Layers(wave, front, draw, new Rect(Math.max(0, draw.left - pad),
                    Math.max(0, draw.bottom - pad), Math.min(viewport[2], draw.right + pad),
                    Math.min(viewport[3], draw.top + pad)));
        }

        private int padding(Wave wave, float projectionY) {
            // 使用 P0 的折射、色散和双线性过滤余量。
            return RVP_PressureWaveGeometry.copyPadding(wave.outerRadius, wave.center.z,
                    projectionY, viewport[3], wave.refraction, wave.fade, wave.dispersion);
        }

        @Override
        public void close() {
            // 调用双向状态恢复，不能只恢复显卡而把引擎或 Oculus 的缓存留在特效状态。
            RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GL20.glDrawBuffers(drawBuffers);
            if (mode > 0) { GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]); }
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, drawFramebuffer);
            GL11.glReadBuffer(sourceReadBuffer);
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            GL30.glBindVertexArray(vertexArray);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, arrayBuffer);
            for (int unit = 0; unit < textures.length; unit++) {
                RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0 + unit);
                RVP_GlStateSync.bindTexture2D(textures[unit]);
                if (samplerSupported) { GL33.glBindSampler(unit, samplers[unit]); }
            }
            RVP_GlStateSync.activeTexture(activeTexture);
            RenderSystem.setShader(() -> previousShader);
            RVP_GlStateSync.useProgram(program);
            RVP_GlStateSync.depthTest(depthTest);
            RVP_GlStateSync.depthMask(depthMask);
            RVP_GlStateSync.cull(cull);
            RVP_GlStateSync.scissor(scissorEnabled);
            restoreEnabled(GL11.GL_STENCIL_TEST, stencil);
            RVP_GlStateSync.colorMask(colorMask[0], colorMask[1], colorMask[2], colorMask[3]);
            GL11.glScissor(scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3]);
            // 调用完整混合恢复，因子、RGB/Alpha 方程、实际开关与 Shader 的 BlendMode 缓存一同恢复。
            RVP_GlStateSync.restoreBlend(blend, blendSourceRgb, blendDestinationRgb,
                    blendSourceAlpha, blendDestinationAlpha, blendEquationRgb, blendEquationAlpha);
            // 调用独立历史恢复，冲击波不改变其后本体过载滤镜对混合状态的判断。
            blendModeState.restore();
        }

        /** 恢复未经过 RenderSystem 缓存修改的能力开关。 */
        private static void restoreEnabled(int capability, boolean enabled) {
            if (enabled) { GL11.glEnable(capability); } else { GL11.glDisable(capability); }
        }
    }
}
