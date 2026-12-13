package org.ywzj.rvp.client.screen;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.util.function.Consumer;

/** 图鉴只保存一张整页颜色纹理。卡片和名称在换页时合成，悬停和选中反馈另画。 */
final class RVP_AtvPage implements AutoCloseable {
    /** 无深度附件，所有写入按绘制顺序叠加。 */
    private TextureTarget canvas;

    /** 调用方已提交 AUI 批次。补图时保留之前的颜色，严禁在回调里嵌套实体渲染。 */
    void paint(RVP_AtvGrid grid, boolean clear, Consumer<GuiGraphics> painter) {
        var mc = Minecraft.getInstance();
        int w = grid.pixelWidth(), h = grid.pixelHeight();
        var projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting = RenderSystem.getVertexSorting();
        var stack = RenderSystem.getModelViewStack();
        stack.pushPose();
        try {
            if (canvas == null || canvas.width != w || canvas.height != h) {
                close();
                canvas = new TextureTarget(w, h, false, Minecraft.ON_OSX);
                canvas.setClearColor(32 / 255f, 36 / 255f, 40 / 255f, 1);
                canvas.setFilterMode(GL11.GL_NEAREST);
                clear = true;
            }
            if (clear) canvas.clear(Minecraft.ON_OSX);
            canvas.bindWrite(true);
            stack.setIdentity();
            stack.translate(0, 0, -11000);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, grid.width(), grid.height(), 0,
                    1000, 21000), VertexSorting.ORTHOGRAPHIC_Z);
            RenderSystem.setShaderColor(1, 1, 1, 1);
            var gui = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
            // 复用点击检测的绝对坐标，画布原点位于网格左上角。
            gui.pose().translate(-grid.left(), -grid.top(), 0);
            painter.accept(gui);
            gui.flush();
        } finally {
            mc.getMainRenderTarget().bindWrite(true);
            RenderSystem.setProjectionMatrix(projection, sorting);
            stack.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.enableDepthTest();
            RenderSystem.setShaderColor(1, 1, 1, 1);
        }
    }

    void draw(GuiGraphics gui, RVP_AtvGrid grid) {
        // 复用缩略图的离屏坐标转换，每帧整个网格只提交一个四边形。
        RVP_AtvThumbnails.blit(gui, canvas, grid.left(), grid.top(),
                grid.left() + grid.width(), grid.top() + grid.height(), false);
    }

    @Override public void close() {
        if (canvas != null) canvas.destroyBuffers();
        canvas = null;
    }
}
