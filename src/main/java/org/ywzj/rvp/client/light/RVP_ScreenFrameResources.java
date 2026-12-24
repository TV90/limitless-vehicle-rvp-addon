package org.ywzj.rvp.client.light;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.ywzj.rvp.client.render.RVP_GlStateSync;
import org.ywzj.rvp.client.render.RVP_BlendModeState;
import org.ywzj.rvp.light.RVP_BloomParameters;
import org.ywzj.rvp.client.performance.RVP_RenderPerformance;
import org.ywzj.rvp.client.performance.RVP_RenderMetric;
import org.ywzj.rvp.client.performance.RVP_RenderStage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 灯光共享场景副本；所有灯共用一次颜色、一次近景和可选的一次 DH 深度，不逐灯创建帧缓冲。
 * 冲击波当前资源封装在私有 pass 内，灯光使用独立目标，不改动既有折射资源。
 */
final class RVP_ScreenFrameResources {
    /** 本帧场景颜色副本。 */
    private int sceneColor;
    /** 本帧场景深度副本，不允许跨帧使用。 */
    private int sceneDepth;
    /** DH 远景深度副本，与近景分别按各自的矩阵重建。 */
    private int distantDepth;
    /** DH 深度宽度，可与主画面的内部渲染分辨率不同。 */
    private int distantWidth;
    /** DH 深度高度。 */
    private int distantHeight;
    /** 只读取外部深度的自有 FBO；每次重新挂接，避免外部重建后编号复用。 */
    private int depthReadFramebuffer;
    /** 光照贡献纹理。 */
    private int lightTexture;
    /** 光照贡献帧缓冲，只写自身附件。 */
    private int lightFramebuffer;
    /** 独立光晕来源，使用光晕半径生成，绝不读取照亮半径产生的颜色。 */
    private int glowTexture;
    /** 独立光晕来源绘制目标，仅在需要光晕时申请。 */
    private int glowFramebuffer;
    /** 单条喷焰可见发光比例，使用一像素缓冲，避免广域光晕每个像素重复检查整个尾焰。 */
    private int plumeVisibilityTexture;
    /** 一像素可见度绘制目标；逐条喷焰覆盖复用，不分配每弹体纹理。 */
    private int plumeVisibilityFramebuffer;
    /** 四种尺寸的光晕纹理，每层两张交替读写；第二张最后保存该层及更远层的加权结果。 */
    private final int[][] bloomTextures = new int[RVP_BloomParameters.LEVELS][2];
    /** 与各层纹理一一对应的绘制目标；不逐光源申请显存。 */
    private final int[][] bloomFramebuffers = new int[RVP_BloomParameters.LEVELS][2];
    /** 独立全屏三角形，避免碰原版 BufferUploader 的缓存。 */
    private int vertexArray;
    /** 全屏三角形顶点缓冲。 */
    private int vertexBuffer;
    /** 场景宽度，单位像素。 */
    private int width;
    /** 场景高度，单位像素。 */
    private int height;
    /** 本帧深度准备完成。 */
    private boolean depthReady;
    /** 当前输出矩形的保守像素数量，仅供性能统计，不改变GL裁剪。 */
    private long profilePixels;
    /** 当前绘制每像素最多体积步数；0表示该程序未声明体积步数指标。 */
    private int profileRaySteps;
    /** 深度所属的主目标，窗口重建后不复用旧附件。 */
    private int sourceFramebuffer;
    /** 清屏前保存的清除色，清空离屏目标后必须原样交回其它渲染阶段。 */
    private static final java.nio.FloatBuffer CLEAR_COLOR = org.lwjgl.BufferUtils.createFloatBuffer(4);

    /** 屏幕像素矩形，坐标为 OpenGL 纹理左下角原点，单位像素。 */
    record Region(int x, int y, int width, int height) {}

    /** 在光影最终处理和手持物阶段之前保存近景；外部当前绑定的 MRT 不影响只读复制。 */
    boolean captureDepth() {
        Minecraft mc = Minecraft.getInstance();
        // 调用与显卡回归共用的捕获入口；当前外部绑定不代表 Minecraft 主目标无效。
        return captureDepth(mc.getMainRenderTarget().frameBufferId, mc.getMainRenderTarget().getDepthTextureId(),
                mc.getMainRenderTarget().width, mc.getMainRenderTarget().height);
    }

    /** 显示专用帧只复制喷焰覆盖的矩形深度；区域内结果与整屏复制完全一致。 */
    boolean captureDepthRegions(List<Region> regions) {
        Minecraft mc = Minecraft.getInstance();
        return captureDepthRegions(mc.getMainRenderTarget().frameBufferId, mc.getMainRenderTarget().getDepthTextureId(),
                mc.getMainRenderTarget().width, mc.getMainRenderTarget().height, regions);
    }

    /** 只按给定屏幕矩形复制近景深度；未覆盖像素不进入 scissor 内采样。 */
    boolean captureDepthRegions(int main, int depth, int requestedWidth, int requestedHeight, List<Region> regions) {
        if (regions == null || regions.isEmpty()) {
            return captureDepth(main, depth, requestedWidth, requestedHeight);
        }
        List<Region> clipped = new ArrayList<>(regions.size());
        for (Region region : regions) {
            if (region == null) {
                continue;
            }
            int x = Math.max(0, region.x());
            int y = Math.max(0, region.y());
            int right = Math.min(requestedWidth, region.x() + region.width());
            int top = Math.min(requestedHeight, region.y() + region.height());
            if (right > x && top > y) {
                clipped.add(new Region(x, y, right - x, top - y));
            }
        }
        if (clipped.isEmpty()) {
            return captureDepth(main, depth, requestedWidth, requestedHeight);
        }
        depthReady = false;
        if (main <= 0 || depth <= 0 || requestedWidth <= 0 || requestedHeight <= 0) { return false; }
        try (var performance = RVP_RenderPerformance.scope(RVP_RenderStage.SCENE_DEPTH); State ignored = new State()) {
            ensureSize(requestedWidth, requestedHeight);
            if (!copyDepthRegions(depth, sceneDepth, width, height, clipped)) { return false; }
            sourceFramebuffer = main;
            depthReady = true;
            return true;
        }
    }

    /** 与整屏深度复制共用附件借用流程，仅把 glCopyTexSubImage2D 限制在每个喷焰矩形内。 */
    private boolean copyDepthRegions(int sourceTexture, int destination, int expectedWidth, int expectedHeight,
                                     List<Region> regions) {
        if (!GL11.glIsTexture(sourceTexture)) { return false; }
        RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
        RVP_GlStateSync.bindTexture2D(sourceTexture);
        if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH) != expectedWidth
                || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT) != expectedHeight) { return false; }
        if (depthReadFramebuffer == 0) {
            depthReadFramebuffer = GL30.glGenFramebuffers();
            RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, depthReadFramebuffer);
            GL11.glDrawBuffer(GL11.GL_NONE); GL11.glReadBuffer(GL11.GL_NONE);
        } else {
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, depthReadFramebuffer);
        }
        GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
        GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, sourceTexture, 0);
        try {
            if (GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) { return false; }
            RVP_GlStateSync.bindTexture2D(destination);
            for (Region region : regions) {
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, region.x(), region.y(),
                        region.x(), region.y(), region.width(), region.height());
                RVP_RenderPerformance.copy(region.width(), region.height(), 4);
            }
            return true;
        } finally {
            GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
        }
    }

    /** 对已明确归属的世界目标做只读捕获，也供隐藏 GL 上下文验证真实生产实现。 */
    boolean captureDepth(int main, int depth, int requestedWidth, int requestedHeight) {
        depthReady = false;
        if (main <= 0 || depth <= 0 || requestedWidth <= 0 || requestedHeight <= 0) { return false; }
        // 调用完整状态作用域，分配、复制和异常退出均不泄漏绑定或采样器。
        try (var performance = RVP_RenderPerformance.scope(RVP_RenderStage.SCENE_DEPTH); State ignored = new State()) {
            ensureSize(requestedWidth, requestedHeight);
            // 调用借用深度读取，不要求当前 DRAW FBO 等于原版目标，也不改外部 FBO 的附件。
            if (!copyDepth(depth, sceneDepth, width, height)) { return false; }
            sourceFramebuffer = main;
            depthReady = true;
            return true;
        }
    }

    /** 独立保存 DH 的真实尺寸深度；只在有活动灯且 DH 本帧提供来源时执行一次。 */
    boolean captureDistantDepth(int sourceTexture) {
        try (var performance = RVP_RenderPerformance.scope(RVP_RenderStage.SCENE_DISTANT_DEPTH); State ignored = new State()) {
            if (sourceTexture <= 0 || !GL11.glIsTexture(sourceTexture)) { return false; }
            // 调用双向纹理同步，防止 DH 原生恢复之后缓存命中到错误的真实纹理。
            RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
            RVP_GlStateSync.bindTexture2D(sourceTexture);
            int actualWidth = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            int actualHeight = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            if (actualWidth <= 0 || actualHeight <= 0) { return false; }
            if (distantDepth == 0 || distantWidth != actualWidth || distantHeight != actualHeight) {
                if (distantDepth != 0) { RenderSystem.deleteTexture(distantDepth); }
                distantDepth = texture(actualWidth, actualHeight, GL30.GL_DEPTH_COMPONENT32F,
                        GL11.GL_DEPTH_COMPONENT, GL11.GL_NEAREST);
                distantWidth = actualWidth; distantHeight = actualHeight;
            }
            // 调用共享只读复制，每次解绑再挂接，外部以同一编号重建纹理也能读取新对象。
            return copyDepth(sourceTexture, distantDepth, distantWidth, distantHeight);
        }
    }

    /** 从借用深度复制到自有 DEPTH32F；CopyTex 支持来源为 DEPTH24_STENCIL8，不要求 blit 格式相同。 */
    private boolean copyDepth(int sourceTexture, int destination, int expectedWidth, int expectedHeight) {
        if (!GL11.glIsTexture(sourceTexture)) { return false; }
        // 调用双向纹理同步，复制来源不能依赖调用方的缓存一致性。
        RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
        RVP_GlStateSync.bindTexture2D(sourceTexture);
        if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH) != expectedWidth
                || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT) != expectedHeight) { return false; }
        if (depthReadFramebuffer == 0) {
            depthReadFramebuffer = GL30.glGenFramebuffers();
            RVP_GlStateSync.bindFramebuffer(GL30.GL_FRAMEBUFFER, depthReadFramebuffer);
            GL11.glDrawBuffer(GL11.GL_NONE); GL11.glReadBuffer(GL11.GL_NONE);
        } else { RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, depthReadFramebuffer); }
        GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
        GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, sourceTexture, 0);
        try {
            if (GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) { return false; }
            RVP_GlStateSync.bindTexture2D(destination);
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, expectedWidth, expectedHeight);
            // 调用通用工作量计数，深度目标为32位浮点，每像素估算4字节。
            RVP_RenderPerformance.copy(expectedWidth, expectedHeight, 4);
            return true;
        } finally {
            // 借用期立即结束，后续外部删除纹理时不会因 RVP 仍持有附件而延迟销毁。
            GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
        }
    }

    /** 完整世界颜色只复制一次；必须和提前捕获的深度配对，窗口变化时跳过。 */
    boolean captureColor() {
        Minecraft mc = Minecraft.getInstance();
        // 调用与显卡回归共用的颜色捕获，窗口/目标重建后不能消费旧深度。
        return captureColor(mc.getMainRenderTarget().frameBufferId,
                mc.getMainRenderTarget().width, mc.getMainRenderTarget().height);
    }

    /** 读取光影最终输出的主颜色，不依赖当前绑定是否为 Iris 的别名 FBO。 */
    boolean captureColor(int main, int currentWidth, int currentHeight) {
        boolean ready = depthReady;
        depthReady = false;
        if (!ready || sourceFramebuffer != main || currentWidth != width || currentHeight != height) { return false; }
        // 调用同帧颜色复制；深度有效性仍只在首次捕获时消费一次。
        return copyColor();
    }

    /** 爆炸热浪需要已合成灯光和尾烟的背景；只更新颜色，不重读或延长旧深度的有效期。 */
    boolean refreshCompositeColor() {
        Minecraft mc = Minecraft.getInstance();
        // 调用与隐藏显卡回归相同的归属检查，目标和分辨率必须仍属于这次合成。
        return refreshCompositeColor(mc.getMainRenderTarget().frameBufferId,
                mc.getMainRenderTarget().width, mc.getMainRenderTarget().height);
    }

    /** 显式目标入口供生产和显卡回归共用；不能把其它世界/窗口的颜色复制进本帧。 */
    boolean refreshCompositeColor(int main, int currentWidth, int currentHeight) {
        if (sceneColor == 0 || sourceFramebuffer != main || width != currentWidth || height != currentHeight) { return false; }
        // 调用同一只读复制，输入输出保持分离，避免显卡边写主颜色边采样它。
        return copyColor();
    }

    /** 只复制明确所属主目标的颜色，调用方负责帧身份校验及外层GL状态恢复。 */
    private boolean copyColor() {
        // 调用通用性能范围，默认关闭时不申请显卡查询；所有提前返回和异常均自动封口。
        try (var performance = RVP_RenderPerformance.scope(RVP_RenderStage.SCENE_COLOR)) {
            // Iris/Oculus 的 final pass 可能绑定一个共用主颜色的自有 FBO；只从明确的主目标读最终颜色。
            // 调用双向 FBO 同步，已安装 Oculus 但关闭光影时也不能只相信其缓存。
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sourceFramebuffer);
            if (GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) { return false; }
            int previousRead = GL11.glGetInteger(GL11.GL_READ_BUFFER);
            GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            try {
                // 调用双向纹理同步，背景副本只能写入自有纹理。
                RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
                RVP_GlStateSync.bindTexture2D(sceneColor);
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
                // 调用颜色复制计数，RGBA16F目标每像素估算8字节。
                RVP_RenderPerformance.copy(width, height, 8);
            } finally { GL11.glReadBuffer(previousRead); }
            return true;
        }
    }

    /** 只在首次有光或窗口缩放时申请纹理，不触碰磁盘资源。 */
    private void ensureSize(int requestedWidth, int requestedHeight) {
        if (sceneColor != 0 && width == requestedWidth && height == requestedHeight) { return; }
        // 调用独立释放入口，窗口缩放不会积累显存。
        release();
        width = requestedWidth; height = requestedHeight;
        sceneColor = texture(width, height, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_LINEAR);
        sceneDepth = texture(width, height, GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT, GL11.GL_NEAREST);
        lightTexture = texture(width, height, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_LINEAR);
        lightFramebuffer = framebuffer(lightTexture);
        vertexArray = GL30.glGenVertexArrays();
        vertexBuffer = GL15.glGenBuffers();
        GL30.glBindVertexArray(vertexArray);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vertexBuffer);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, new float[] {-1, -1, 0, 3, -1, 0, -1, 3, 0}, GL15.GL_STATIC_DRAW);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 12, 0L);
    }

    /** 光晕单独延迟分配，失败时仍能直接合成基础屏幕光。 */
    void ensureBloom() {
        if (glowTexture == 0) {
            // 调用独立全尺寸光晕来源，照地画面仍保存在 lightTexture，二者不相互覆盖。
            glowTexture = texture(width, height, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_LINEAR);
        }
        if (glowFramebuffer == 0) { glowFramebuffer = framebuffer(glowTexture); }
        for (int level = 0; level < RVP_BloomParameters.LEVELS; level++) {
            for (int index = 0; index < 2; index++) {
                if (bloomTextures[level][index] == 0) {
                    // 调用独立尺寸和纹理分配，极小窗口仍有有效附件。
                    bloomTextures[level][index] = texture(bloomWidth(level), bloomHeight(level),
                            GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_LINEAR);
                }
                if (bloomFramebuffers[level][index] == 0) {
                    // 调用完整性检查，半途失败时纹理仍由统一释放入口回收。
                    bloomFramebuffers[level][index] = framebuffer(bloomTextures[level][index]);
                }
            }
        }
    }

    /** 广域光晕只额外申请一个一像素目标，所有喷焰在本帧顺序复用。 */
    void ensurePlumeVisibility() {
        if (plumeVisibilityTexture != 0) { return; }
        plumeVisibilityTexture = texture(1, 1, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_NEAREST);
        plumeVisibilityFramebuffer = framebuffer(plumeVisibilityTexture);
    }

    /** 申请自己的纹理，不修改其它模组附件上的过滤/比较模式。 */
    private static int texture(int width, int height, int internal, int format, int filter) {
        int texture = GL11.glGenTextures();
        // 调用双向纹理同步，新建对象不能因外部缓存失配而分配到借用纹理上。
        RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0);
        RVP_GlStateSync.bindTexture2D(texture);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internal, width, height, 0, format, GL11.GL_FLOAT, 0L);
        // 调用存储分配估算，记录新分配量而非显卡总占用。
        RVP_RenderPerformance.add(RVP_RenderMetric.ALLOCATION_BYTES, (long) width * height * (internal == GL30.GL_RGBA16F ? 8 : 4));
        return texture;
    }

    /** 检查自身离屏附件完整性，异常由外层合成器限频记录并跳过本帧。 */
    private static int framebuffer(int color) {
        int framebuffer = GL30.glGenFramebuffers();
        // 调用双向 FBO 同步，只挂接本系统新建的目标。
        RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, color, 0);
        GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
        if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            GL30.glDeleteFramebuffers(framebuffer);
            throw new IllegalStateException("RVP lighting framebuffer incomplete");
        }
        return framebuffer;
    }

    /** 设置离屏目标或主画面目标；仅允许写入第一个颜色附件。 */
    void bind(int framebuffer, int width, int height) {
        profilePixels = (long) width * height; profileRaySteps = 0;
        // 调用双向 FBO 同步，目标切换在真实 GL 与引擎缓存两侧同时生效。
        RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
        GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
        GL11.glViewport(0, 0, width, height);
        GL30.glBindVertexArray(vertexArray);
        // 调用双向状态同步，外部原生 GL 与引擎缓存不一致时也必须确实禁写世界深度。
        RVP_GlStateSync.depthTest(false);
        RVP_GlStateSync.depthMask(false);
        RVP_GlStateSync.cull(false);
        RVP_GlStateSync.scissor(false);
        GL11.glDisable(GL11.GL_STENCIL_TEST);
        RVP_GlStateSync.colorMask(true, true, true, true);
        // 自有采样器为空，防止其它模组绑定的阴影比较采样器污染深度读取。
        if (GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_sampler_objects) {
            GL33.glBindSampler(0, 0); GL33.glBindSampler(1, 0); GL33.glBindSampler(2, 0); GL33.glBindSampler(3, 0);
            GL33.glBindSampler(4, 0); GL33.glBindSampler(5, 0);
        }
    }

    /** 完整屏幕三角形只绘制一次，所有光在同一 Shader 循环内完成。 */
    void draw(ShaderInstance shader) {
        shader.apply();
        try {
            // 调用强制同步：背景已经包含原图，残留混合或减法方程会把天空相减成黑色。
            RVP_GlStateSync.blend(false);
            // 调用通用实际绘制计数，像素范围由当前输出尺寸及已知裁剪上界给出。
            RVP_RenderPerformance.draw(profilePixels, profileRaySteps);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally { shader.clear(); }
    }

    /** 已有调用点可给出稳定业务阶段，不需要在通用资源里判断具体shader名称。 */
    void draw(ShaderInstance shader, RVP_RenderStage stage) {
        // 调用统一时间范围，关闭记录时不会申请查询对象。
        try (var performance = RVP_RenderPerformance.scope(stage)) { draw(shader); }
    }

    /** 已知GL剪裁矩形与采样步数的调用方补充上界，不查询显卡状态。 */
    void profileArea(int width, int height, int raySteps) {
        profilePixels = Math.max(0L, (long) width * height); profileRaySteps = Math.max(0, raySteps);
    }

    /** 同一裁剪矩形切到非体积程序时只调整步数，保留已有像素上界。 */
    void profileRaySteps(int raySteps) { profileRaySteps = Math.max(0, raySteps); }

    /** 带业务条目数的绘制归属，光源数量与显卡耗时写入同一阶段。 */
    void draw(ShaderInstance shader, RVP_RenderStage stage, int items) {
        // 调用独立阶段范围，业务条目会同时计入祖先且明确为包含关系。
        try (var performance = RVP_RenderPerformance.scope(stage)) {
            RVP_RenderPerformance.add(RVP_RenderMetric.ITEMS, items);
            draw(shader);
        }
    }

    /** 清空离屏颜色目标；没有环境灯时用清屏代替整屏灯光绘制，同时避免复用上一帧残留贡献。 */
    void clearColorTarget(int framebuffer, int width, int height) {
        // 调用实际 GL 读取清除色，不能假设外部始终是默认值。
        GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, CLEAR_COLOR);
        bind(framebuffer, width, height);
        GL11.glClearColor(0F, 0F, 0F, 0F);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glClearColor(CLEAR_COLOR.get(0), CLEAR_COLOR.get(1), CLEAR_COLOR.get(2), CLEAR_COLOR.get(3));
    }

    /** 源亮度按 1-(1-源)*(1-背景) 叠加，可达到显示峰值，Alpha 完全沿用背景。 */
    void drawEmission(ShaderInstance shader) {
        shader.apply();
        try {
            // 调用和生产状态回归共用的混合入口，避免 HDR 核心改写原场景透明度。
            beginEmissionBlend();
            // 调用同一实际draw统计，不把发光混合误计成额外全屏后处理。
            RVP_RenderPerformance.draw(profilePixels, profileRaySteps);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally { shader.clear(); }
    }

    /** 自发光核心可独立归属阶段；程序喷流仍使用外层自己的阶段范围。 */
    void drawEmission(ShaderInstance shader, RVP_RenderStage stage) {
        // 调用同一计时入口，完整包含显卡混合和绘制提交。
        try (var performance = RVP_RenderPerformance.scope(stage)) { drawEmission(shader); }
    }

    /** 单独设置喷口混合，也供真实 GL 状态回归验证，调用方须处在 State 作用域内。 */
    void beginEmissionBlend() {
        // 调用真实开关与缓存同步，不能继承其它 pass 的错误开关记录。
        RVP_GlStateSync.blend(true);
        RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
        RVP_GlStateSync.blendFunction(GL11.GL_ONE_MINUS_DST_COLOR, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
    }

    /** 多条喷焰以最大值合入 HDR，避免每条 60000 相加导致半精度纹理溢出；场景 Alpha 不在此目标中。 */
    void drawContribution(ShaderInstance shader) {
        shader.apply();
        try {
            // 调用与显卡状态回归共用的峰值合并入口，重叠喷流也只写有限亮度。
            beginContributionBlend();
            // 调用通用绘制统计，HDR来源计入当前业务范围。
            RVP_RenderPerformance.draw(profilePixels, profileRaySteps);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally { shader.clear(); }
    }

    /** HDR 贡献最大值混合，调用方必须处于 State 作用域内，退出恢复外部混合方程。 */
    void beginContributionBlend() {
        // 调用真实开关与缓存同步，保证峰值合并的两个输入都会参与计算。
        RVP_GlStateSync.blend(true);
        RenderSystem.blendEquation(GL14.GL_MAX);
        RVP_GlStateSync.blendFunction(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
    }

    /** 体积烟的 RGB 已乘透明度；按吸收/散射覆盖背景，原场景 Alpha 保持不变。 */
    void drawVolumeSmoke(ShaderInstance shader) {
        shader.apply();
        try {
            // 调用独立预乘混合，烟不能复用喷焰加亮通道，否则灰烟会变成发光白条。
            beginVolumeSmokeBlend();
            // 调用通用绘制统计，烟的采样上界由调用方提供。
            RVP_RenderPerformance.draw(profilePixels, profileRaySteps);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally { shader.clear(); }
    }

    /** 与真实显卡状态回归共用的混合入口，调用方必须处在 State 作用域内。 */
    void beginVolumeSmokeBlend() {
        // 调用强制状态同步，同时维护 OpenGL 实际状态和原版缓存。
        RVP_GlStateSync.blend(true);
        RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
        RVP_GlStateSync.blendFunction(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE);
    }

    /** 释放显存；着色器本身由资源重载管理。 */
    void release() {
        depthReady = false;
        if (sceneColor != 0) { RenderSystem.deleteTexture(sceneColor); sceneColor = 0; }
        if (sceneDepth != 0) { RenderSystem.deleteTexture(sceneDepth); sceneDepth = 0; }
        if (distantDepth != 0) { RenderSystem.deleteTexture(distantDepth); distantDepth = 0; }
        if (depthReadFramebuffer != 0) { GL30.glDeleteFramebuffers(depthReadFramebuffer); depthReadFramebuffer = 0; }
        if (lightTexture != 0) { RenderSystem.deleteTexture(lightTexture); lightTexture = 0; }
        if (lightFramebuffer != 0) { GL30.glDeleteFramebuffers(lightFramebuffer); lightFramebuffer = 0; }
        if (glowTexture != 0) { RenderSystem.deleteTexture(glowTexture); glowTexture = 0; }
        if (glowFramebuffer != 0) { GL30.glDeleteFramebuffers(glowFramebuffer); glowFramebuffer = 0; }
        if (plumeVisibilityTexture != 0) { RenderSystem.deleteTexture(plumeVisibilityTexture); plumeVisibilityTexture = 0; }
        if (plumeVisibilityFramebuffer != 0) { GL30.glDeleteFramebuffers(plumeVisibilityFramebuffer); plumeVisibilityFramebuffer = 0; }
        for (int level = 0; level < RVP_BloomParameters.LEVELS; level++) {
            for (int index = 0; index < 2; index++) {
                if (bloomTextures[level][index] != 0) {
                    RenderSystem.deleteTexture(bloomTextures[level][index]); bloomTextures[level][index] = 0;
                }
                if (bloomFramebuffers[level][index] != 0) {
                    GL30.glDeleteFramebuffers(bloomFramebuffers[level][index]); bloomFramebuffers[level][index] = 0;
                }
            }
        }
        if (vertexBuffer != 0) { GL15.glDeleteBuffers(vertexBuffer); vertexBuffer = 0; }
        if (vertexArray != 0) { GL30.glDeleteVertexArrays(vertexArray); vertexArray = 0; }
        width = 0; height = 0; distantWidth = 0; distantHeight = 0;
    }

    /** 无需绘制的帧也必须丢弃深度。 */
    void discard() { depthReady = false; }
    /** 场景颜色纹理。 */
    int color() { return sceneColor; }
    /** 场景深度纹理。 */
    int depth() { return sceneDepth; }
    /** DH 自有深度副本。 */
    int distantDepth() { return distantDepth; }
    /** 光贡献纹理。 */
    int light() { return lightTexture; }
    /** 光贡献目标。 */
    int lightTarget() { return lightFramebuffer; }
    /** 只供光晕提取的独立输入，不作为最终表面照明贡献。 */
    int glow() { return glowTexture; }
    /** 光晕来源目标，写入时不能采样 glowTexture 自身。 */
    int glowTarget() { return glowFramebuffer; }
    /** 只读一像素尾焰可见发光比例；不得在写入该目标时同时采样。 */
    int plumeVisibility() { return plumeVisibilityTexture; }
    /** 一像素可见度目标。 */
    int plumeVisibilityTarget() { return plumeVisibilityFramebuffer; }
    /** 指定层的只读纹理，调用方不得同时绑定其对应写入目标。 */
    int bloom(int level, int index) { return bloomTextures[level][index]; }
    /** 指定层的绘制目标。 */
    int bloomTarget(int level, int index) { return bloomFramebuffers[level][index]; }
    /** 主目标标识。 */
    int mainTarget() { return sourceFramebuffer; }
    /** 场景宽度。 */
    int width() { return width; }
    /** 场景高度。 */
    int height() { return height; }
    /** 指定层的向上取整宽度；调用统一尺寸计算，防止奇数窗口漏掉边缘。 */
    int bloomWidth(int level) { return RVP_BloomParameters.size(width, level); }
    /** 指定层的向上取整高度；调用统一尺寸计算，至少一个像素。 */
    int bloomHeight(int level) { return RVP_BloomParameters.size(height, level); }

    /** 仅保存本管线会改动的 GL 状态，包含原版缓存、外部采样器和非默认读取目标。 */
    static final class State implements AutoCloseable {
        /** 与实际 GL 混合状态分开保存的 Shader/Effect 调用历史，必须在任何自绘 Shader 之前捕获。 */
        private final RVP_BlendModeState blendModeState = RVP_BlendModeState.capture();
        /** 原绘制目标。 */
        private final int drawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        /** 原读取目标。 */
        private final int readFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        /** 原颜色输出附件列表。 */
        private final int[] drawBuffers = new int[GL11.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS)];
        /** 原视口。 */
        private final int[] viewport = new int[4];
        /** 原裁剪矩形。 */
        private final int[] scissor = new int[4];
        /** 原裁剪开关。 */
        private final boolean scissorEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        /** 光影可能使用模板测试，合成后必须恢复。 */
        private final boolean stencil = GL11.glIsEnabled(GL11.GL_STENCIL_TEST);
        /** 光影遗留的颜色写掩码，不允许屏幕光改变后续 UI 写入。 */
        private final boolean[] colorMask = new boolean[4];
        /** 原深度开关。 */
        private final boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        /** 原深度写掩码。 */
        private final boolean depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        /** 原剔除开关。 */
        private final boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        /** 原混合开关。 */
        private final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        /** RGB 与 Alpha 混合因子。 */
        private final int[] blendFactors = {GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), GL11.glGetInteger(GL14.GL_BLEND_DST_RGB),
                GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA)};
        /** 原 RGB/Alpha 混合方程，喷口独立叠加临时切到加法后必须逐项恢复。 */
        private final int[] blendEquations = {GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB),
                GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA)};
        /** 原实际着色程序。 */
        private final int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        /** RenderSystem 原 Shader 指针。 */
        private final ShaderInstance shader = RenderSystem.getShader();
        /** 原顶点数组。 */
        private final int vao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        /** 原顶点缓冲。 */
        private final int buffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        /** 原活动纹理单元。 */
        private final int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        /** 六个纹理单元的原绑定，最后两个是三维方块形状编号和碰撞盒表。 */
        private final int[] textures = new int[6];
        /** 六个纹理单元的原独立采样器，不能把外部阴影比较模式带入几何查询。 */
        private final int[] samplers = new int[6];
        /** 当前驱动是否支持独立采样器，兼容最低 OpenGL 3.2。 */
        private final boolean samplerSupported = GL.getCapabilities().OpenGL33 || GL.getCapabilities().GL_ARB_sampler_objects;

        State() {
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, scissor);
            java.nio.ByteBuffer mask = org.lwjgl.BufferUtils.createByteBuffer(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
            for (int i = 0; i < 4; i++) { colorMask[i] = mask.get(i) != 0; }
            for (int i = 0; i < drawBuffers.length; i++) { drawBuffers[i] = GL11.glGetInteger(GL20.GL_DRAW_BUFFER0 + i); }
            for (int i = 0; i < textures.length; i++) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + i);
                textures[i] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                if (samplerSupported) { samplers[i] = GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, i); }
            }
            GL13.glActiveTexture(activeTexture);
        }

        @Override
        public void close() {
            // 调用双向状态同步，将外部 FBO、纹理和程序完整交回原版/DH/Oculus。
            RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GL20.glDrawBuffers(Arrays.copyOf(drawBuffers, drawFramebuffer == 0 ? 1 : drawBuffers.length));
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            GL11.glScissor(scissor[0], scissor[1], scissor[2], scissor[3]);
            GL30.glBindVertexArray(vao); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
            for (int i = 0; i < textures.length; i++) {
                RVP_GlStateSync.activeTexture(GL13.GL_TEXTURE0 + i); RVP_GlStateSync.bindTexture2D(textures[i]);
                if (samplerSupported) { GL33.glBindSampler(i, samplers[i]); }
            }
            RVP_GlStateSync.activeTexture(activeTexture);
            // 经过引擎入口恢复 FBO/程序，使 Oculus 的状态缓存与真实 GL 保持一致。
            RenderSystem.setShader(() -> shader); RVP_GlStateSync.useProgram(program);
            // 调用双向状态恢复；烟雾材质和 DH 可能分别改变缓存与原生 GL，不能只相信其中一侧。
            RVP_GlStateSync.depthMask(depthMask);
            RVP_GlStateSync.depthTest(depth);
            RVP_GlStateSync.cull(cull);
            RVP_GlStateSync.scissor(scissorEnabled);
            enabled(GL11.GL_STENCIL_TEST, stencil);
            RVP_GlStateSync.colorMask(colorMask[0], colorMask[1], colorMask[2], colorMask[3]);
            RVP_GlStateSync.restoreBlend(blend, blendFactors[0], blendFactors[1], blendFactors[2], blendFactors[3],
                    blendEquations[0], blendEquations[1]);
            // 调用独立历史恢复，后续本体过载/CRT 不能因 RVP 默认 Shader 而重新启用错误的 Alpha 混合。
            blendModeState.restore();
        }

        /** 恢复一个未经过缓存改写的 GL 能力开关。 */
        private static void enabled(int capability, boolean value) {
            if (value) { GL11.glEnable(capability); } else { GL11.glDisable(capability); }
        }
    }
}
