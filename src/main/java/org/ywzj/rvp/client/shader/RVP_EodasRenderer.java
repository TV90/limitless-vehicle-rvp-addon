package org.ywzj.rvp.client.shader;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.compat.acceleratedrendering.RVP_AcceleratedMeshCompat;
import org.ywzj.rvp.client.light.RVP_LightingCompatibility;
import org.ywzj.rvp.client.render.RVP_BlendModeState;
import org.ywzj.rvp.client.render.RVP_GlStateSync;
import org.ywzj.rvp.client.state.RVP_EodasState;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;

import java.io.IOException;
import java.util.function.Consumer;

/** 只在本机绘制时启用深度窗口，热像则从正常完成的世界画面上局部合成。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_EodasRenderer {
    private static final int COMPOSITE = 0;
    private static final int OCCLUDE_OWNSHIP = 1;
    private static final int RESTORE_DEPTH = 2;
    /** 裁剪 HUD 时恢复窗口中原有的颜色。 */
    private static final int RESTORE_HUD_COLOR = 3;
    private static final Runnable BEFORE_ACCELERATED_OWNSHIP = RVP_EodasRenderer::beginAcceleratedOwnship;
    private static final Runnable AFTER_ACCELERATED_OWNSHIP = RVP_EodasRenderer::endAcceleratedOwnship;
    private static ShaderInstance windowShader;
    private static FixedWingVehicle aircraft;
    private static Targets targets;
    private static boolean terrainCaptured;
    private static boolean clippedOwnship;
    private static boolean submittingOwnship;
    private static boolean acceleratedOwnshipClipped;
    private static boolean entityDepthCaptured;
    private static boolean windowDrawn;
    private static boolean failed;
    // 只存当前飞机不能加速的材质，普通世界实体仍使用 LevelRenderer 原有批次。
    private static MultiBufferSource.BufferSource ownshipBuffers;

    private RVP_EodasRenderer() {}

    @Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Shaders {
        @SubscribeEvent
        public static void register(RegisterShadersEvent event) throws IOException {
            event.registerShader(new ShaderInstance(event.getResourceProvider(), RVP_MOD.modLocation("eodas_window"),
                    DefaultVertexFormat.POSITION_TEX), shader -> {
                windowShader = shader;
                closeTargets();
                failed = false;
            });
        }
    }

    /** 主画面正式绘制前准备离屏缓冲，切换视角后释放。 */
    public static void beginFrame() {
        aircraft = null;
        terrainCaptured = false;
        clippedOwnship = false;
        submittingOwnship = false;
        acceleratedOwnshipClipped = false;
        entityDepthCaptured = false;
        windowDrawn = false;
        FixedWingVehicle selected = RVP_EodasState.activeAircraft();
        Minecraft mc = Minecraft.getInstance();
        if (selected == null || selected.level() != mc.level || mc.player == null || windowShader == null
                || failed || RVP_LightingCompatibility.shadersActive()) {
            closeTargets();
            return;
        }

        RenderTarget main = mc.getMainRenderTarget();
        if (targets != null && targets.matches(main)) {
            aircraft = selected;
            return;
        }
        closeTargets();
        try {
            targets = new Targets(main);
            if (ownshipBuffers == null) {
                ownshipBuffers = MultiBufferSource.immediate(new BufferBuilder(256 * 1024));
            }
            aircraft = selected;
        } catch (RuntimeException error) {
            failed = true;
            LogUtils.getLogger().warn("[RVP] 无法初始化 EODAS 渲染目标", error);
            closeTargets();
        } finally {
            main.bindWrite(true);
        }
    }

    public static boolean shouldClip(Entity entity) {
        return aircraft != null && aircraft == entity && canClipMainTarget();
    }

    private static boolean canClipMainTarget() {
        return terrainCaptured && targets != null
                && GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == targets.main.frameBufferId
                && !GL11.glIsEnabled(GL11.GL_STENCIL_TEST);
    }

    public static void renderOwnship(MultiBufferSource world, Consumer<MultiBufferSource> draw) {
        try {
            drawDepthWindow(OCCLUDE_OWNSHIP);
            submittingOwnship = true;
            RVP_AcceleratedMeshCompat.withOwnshipLayer(world, ownshipBuffers,
                    BEFORE_ACCELERATED_OWNSHIP, AFTER_ACCELERATED_OWNSHIP, () -> {
                        try {
                            draw.accept(ownshipBuffers);
                        } finally {
                            ownshipBuffers.endBatch();
                        }
                    });
            clippedOwnship = true;
        } finally {
            submittingOwnship = false;
            drawDepthWindow(RESTORE_DEPTH);
        }
    }

    public static boolean submittingOwnship() {
        return submittingOwnship;
    }

    private static void beginAcceleratedOwnship() {
        if (canClipMainTarget()) {
            drawDepthWindow(OCCLUDE_OWNSHIP);
            acceleratedOwnshipClipped = true;
        }
    }

    private static void endAcceleratedOwnship() {
        if (acceleratedOwnshipClipped) {
            acceleratedOwnshipClipped = false;
            drawDepthWindow(RESTORE_DEPTH);
        }
    }

    private static void drawDepthWindow(int mode) {
        try (var state = new WindowDrawState()) {
            RVP_GlStateSync.scissor(false);
            if (mode == OCCLUDE_OWNSHIP) {
                // 场景目标先暂存本次裁剪前的深度，等整帧完成时再存最终画面。
                copyWindow(targets.scene, GL11.GL_DEPTH_BUFFER_BIT);
            }
            targets.main.bindWrite(true);
            RVP_GlStateSync.colorMask(false, false, false, false);
            RVP_GlStateSync.depthMask(true);
            RVP_GlStateSync.depthTest(true);
            RVP_GlStateSync.depthFunction(GL11.GL_ALWAYS);
            drawWindow(mode);
        }
    }

    private static void copyWindow(RenderTarget destination, int buffer) {
        RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, targets.main.frameBufferId);
        RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, destination.frameBufferId);
        GL30.glBlitFramebuffer(targets.left, targets.bottom,
                targets.left + targets.captureWidth, targets.bottom + targets.captureHeight,
                0, 0, targets.captureWidth, targets.captureHeight, buffer, GL11.GL_NEAREST);
    }

    private static void captureWindow(RenderTarget destination, int buffer) {
        int previousDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int previousRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        try {
            RVP_GlStateSync.scissor(false);
            copyWindow(destination, buffer);
        } finally {
            RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
            RVP_GlStateSync.scissor(scissor);
        }
    }

    /** 包括晚提交的实体材质，同时避开稍后写入深度的透明地形。 */
    public static void captureEntityDepth() {
        if (aircraft != null && targets != null && clippedOwnship && !entityDepthCaptured) {
            captureWindow(targets.entities, GL11.GL_DEPTH_BUFFER_BIT);
            entityDepthCaptured = true;
        }
    }

    /** LV 过载滤镜会改写主目标深度，在常规全屏后处理运行前保存世界遮挡。 */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void captureWorldDepth(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL
                && aircraft != null && targets != null && entityDepthCaptured) {
            captureWindow(targets.scene, GL11.GL_DEPTH_BUFFER_BIT);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (aircraft == null || targets == null) return;
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) {
            captureWindow(targets.terrain, GL11.GL_DEPTH_BUFFER_BIT);
            terrainCaptured = true;
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL && entityDepthCaptured) {
            try (var state = new WindowDrawState()) {
                RVP_GlStateSync.scissor(false);
                // 保留画面已合成的颜色，遮挡判断仍使用全屏后处理之前的世界深度。
                copyWindow(targets.scene, GL11.GL_COLOR_BUFFER_BIT);
                targets.main.bindWrite(true);
                RVP_GlStateSync.colorMask(true, true, true, false);
                RVP_GlStateSync.depthMask(false);
                RVP_GlStateSync.depthTest(false);
                drawWindow(COMPOSITE);
                windowDrawn = true;
            }
        }
    }

    public static boolean windowDrawn() {
        return windowDrawn && RVP_EodasState.activeAircraft() == aircraft;
    }

    /** HUD 即将绘制时，只保存窗口下已有的画面和图层。 */
    public static boolean captureBeforeHud(GuiGraphics graphics) {
        if (!isHudMaskAvailable()) return false;
        flushHud(graphics);
        captureWindow(targets.scene, GL11.GL_COLOR_BUFFER_BIT);
        return true;
    }

    /** 只还原窗口覆盖的像素，保住窗口外原有的 HUD 以及整个场景的深度。 */
    public static void restoreAfterHud(GuiGraphics graphics) {
        if (!isHudMaskAvailable()) return;
        flushHud(graphics);
        try (var state = new WindowDrawState()) {
            targets.main.bindWrite(true);
            RVP_GlStateSync.scissor(false);
            RVP_GlStateSync.colorMask(true, true, true, true);
            RVP_GlStateSync.depthMask(false);
            RVP_GlStateSync.depthTest(false);
            drawWindow(RESTORE_HUD_COLOR);
        }
    }

    private static boolean isHudMaskAvailable() {
        return windowDrawn() && targets != null
                && GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == targets.main.frameBufferId;
    }

    private static void flushHud(GuiGraphics graphics) {
        boolean depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        // 先提交字体等延迟批次，避免它们在颜色还原之后才落到窗口上。
        try {
            graphics.flush();
        } finally {
            RVP_GlStateSync.depthTest(depthTest);
        }
    }

    private static void drawWindow(int mode) {
        RVP_EodasViewport viewport = targets.viewport;
        windowShader.safeGetUniform("OutputSize").set((float) targets.width, (float) targets.height);
        windowShader.safeGetUniform("CaptureOrigin").set((float) targets.left, (float) targets.bottom);
        windowShader.safeGetUniform("CaptureSize").set((float) targets.captureWidth, (float) targets.captureHeight);
        windowShader.safeGetUniform("Aperture").set(viewport.halfWidth(), viewport.halfHeight(),
                viewport.radius(), viewport.feather());
        windowShader.safeGetUniform("Mode").set(mode);
        RVP_GlStateSync.cull(false);
        RVP_GlStateSync.blend(false);
        RenderSystem.setShader(() -> windowShader);
        boolean composite = mode == COMPOSITE;
        RenderSystem.setShaderTexture(0, composite || mode == RESTORE_HUD_COLOR
                ? targets.scene.getColorTextureId() : targets.scene.getDepthTextureId());
        RenderSystem.setShaderTexture(1, composite ? targets.terrain.getDepthTextureId() : 0);
        RenderSystem.setShaderTexture(2, composite ? targets.entities.getDepthTextureId() : 0);
        RenderSystem.setShaderTexture(3, composite ? targets.scene.getDepthTextureId() : 0);
        float x = viewport.halfWidth() * 2F / targets.width;
        float y = viewport.halfHeight() * 2F / targets.height;
        float u0 = (1F - x) * 0.5F;
        float u1 = (1F + x) * 0.5F;
        float v0 = (1F - y) * 0.5F;
        float v1 = (1F + y) * 0.5F;
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        builder.vertex(-x, -y, 0).uv(u0, v0).endVertex();
        builder.vertex(x, -y, 0).uv(u1, v0).endVertex();
        builder.vertex(x, y, 0).uv(u1, v1).endVertex();
        builder.vertex(-x, y, 0).uv(u0, v1).endVertex();
        BufferUploader.drawWithShader(builder.end());
    }

    public static void clear() {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(RVP_EodasRenderer::clear);
            return;
        }
        aircraft = null;
        windowDrawn = false;
        closeTargets();
    }

    private static void closeTargets() {
        if (targets != null) {
            int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            try {
                targets.close();
            } finally {
                targets = null;
                RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
                RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            }
        }
    }

    private static final class Targets implements AutoCloseable {
        final RenderTarget main;
        final int width;
        final int height;
        final int left;
        final int bottom;
        final int captureWidth;
        final int captureHeight;
        final RVP_EodasViewport viewport;
        private TextureTarget terrain;
        private TextureTarget entities;
        private TextureTarget scene;

        Targets(RenderTarget main) {
            this.main = main;
            width = main.width;
            height = main.height;
            viewport = RVP_EodasViewport.forSize(width, height);
            // 周围保留两个像素供羽化采样，只分配覆盖传感器窗口的附件。
            left = Math.max(0, Mth.floor(viewport.centerX() - viewport.halfWidth()) - 2);
            bottom = Math.max(0, Mth.floor(viewport.centerY() - viewport.halfHeight()) - 2);
            captureWidth = Math.min(width, Mth.ceil(viewport.centerX() + viewport.halfWidth()) + 2) - left;
            captureHeight = Math.min(height, Mth.ceil(viewport.centerY() + viewport.halfHeight()) + 2) - bottom;
            try {
                terrain = createTarget();
                entities = createTarget();
                scene = createTarget();
            } catch (RuntimeException error) {
                close();
                throw error;
            }
        }

        private TextureTarget createTarget() {
            TextureTarget target = new TextureTarget(captureWidth, captureHeight, true, Minecraft.ON_OSX);
            if (main.isStencilEnabled()) target.enableStencil();
            return target;
        }

        boolean matches(RenderTarget target) {
            return main == target && width == target.width && height == target.height
                    && scene.isStencilEnabled() == target.isStencilEnabled();
        }

        @Override
        public void close() {
            if (terrain != null) terrain.destroyBuffers();
            if (entities != null) entities.destroyBuffers();
            if (scene != null) scene.destroyBuffers();
        }
    }

    private static final class WindowDrawState implements AutoCloseable {
        private final RVP_BlendModeState blendMode = RVP_BlendModeState.capture();
        private final ShaderInstance shader = RenderSystem.getShader();
        private final int[] shaderTextures = {RenderSystem.getShaderTexture(0), RenderSystem.getShaderTexture(1),
                RenderSystem.getShaderTexture(2), RenderSystem.getShaderTexture(3)};
        private final int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        private final int vertexArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        private final int arrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        private final int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        private final int drawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        private final int readFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        private final boolean depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        private final boolean depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        private final int depthFunction = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        private final boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        private final boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        private final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        private final int sourceRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        private final int destinationRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        private final int sourceAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        private final int destinationAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        private final int equationRgb = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB);
        private final int equationAlpha = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA);
        private final int[] viewport = new int[4];
        private final boolean[] colorMask = new boolean[4];

        WindowDrawState() {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                var mask = stack.malloc(4);
                GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
                for (int i = 0; i < colorMask.length; i++) colorMask[i] = mask.get(i) != 0;
            }
        }

        @Override
        public void close() {
            RVP_GlStateSync.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            RVP_GlStateSync.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            RenderSystem.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            RenderSystem.setShader(() -> shader);
            for (int slot = 0; slot < shaderTextures.length; slot++) {
                RenderSystem.setShaderTexture(slot, shaderTextures[slot]);
            }
            RVP_GlStateSync.activeTexture(activeTexture);
            // AR 末尾层的回调与它的绘制共用上下文，归还其已经绑定的顶点数组。
            BufferUploader.invalidate();
            GlStateManager._glBindVertexArray(vertexArray);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, arrayBuffer);
            RVP_GlStateSync.useProgram(program);
            RVP_GlStateSync.depthTest(depthTest);
            RVP_GlStateSync.depthMask(depthMask);
            RVP_GlStateSync.depthFunction(depthFunction);
            RVP_GlStateSync.cull(cull);
            RVP_GlStateSync.scissor(scissor);
            RVP_GlStateSync.colorMask(colorMask[0], colorMask[1], colorMask[2], colorMask[3]);
            RVP_GlStateSync.restoreBlend(blend, sourceRgb, destinationRgb, sourceAlpha, destinationAlpha,
                    equationRgb, equationAlpha);
            blendMode.restore();
        }
    }
}
