package org.ywzj.rvp.client.screen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/** 程序化展台。接触阴影、金属底座和定位刻线共用一次颜色批次。 */
final class RVP_WorkshopPlinth {
    // 单位圆在初始化时缓存，绘制时只按展台半径投影到屏幕。
    private static final int SEGMENTS = 64;
    private static final float[] X = new float[SEGMENTS + 1], Y = new float[SEGMENTS + 1];

    static {
        for (int i = 0; i <= SEGMENTS; i++) {
            double a = i * Math.PI * 2 / SEGMENTS;
            X[i] = (float) Math.cos(a);
            Y[i] = (float) Math.sin(a) * .225f;
        }
    }

    private RVP_WorkshopPlinth() {}

    static void draw(GuiGraphics gui, float x, float y, float radius, boolean dragging) {
        var pose = gui.pose();
        pose.pushPose();
        pose.translate(x, y, 310);
        pose.scale(radius, radius, 1);
        var matrix = pose.last().pose();
        var tess = Tesselator.getInstance();
        var buf = tess.getBuilder();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        try {
            buf.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
            band(buf, matrix, .13f, .05f, 1.62f, 0xd4080c15, 0x00080c15);
            band(buf, matrix, .114f, 0, 1, 0xff252a32, 0xff0d1117);
            band(buf, matrix, .054f, 0, 1, 0xff515962, 0xff656970);
            band(buf, matrix, 0, 0, 1, 0xff363d48, 0xff191e27);
            band(buf, matrix, 0, .856f, .942f, 0xff966934, dragging ? 0xffffefbb : 0xffefc17c);
            band(buf, matrix, 0, 0, .80f, 0xef06080d, 0x00080b11);
            for (int i = 0; i < SEGMENTS; i += 4) {
                int color = i % 16 == 0 ? 0xfff4dcad : 0x998da0aa;
                segment(buf, matrix, i, 0, i % 16 == 0 ? .66f : .746f, .835f, color, color);
            }
            tess.end();
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            pose.popPose();
        }
    }

    private static void band(BufferBuilder buf, Matrix4f matrix, float y, float inner, float outer, int from, int to) {
        for (int i = 0; i < SEGMENTS; i++) segment(buf, matrix, i, y, inner, outer, from, to);
    }

    private static void segment(BufferBuilder buf, Matrix4f m, int i, float y, float a, float b, int from, int to) {
        buf.vertex(m, X[i] * a, y + Y[i] * a, 0).color(from).endVertex();
        buf.vertex(m, X[i] * b, y + Y[i] * b, 0).color(to).endVertex();
        buf.vertex(m, X[i+1] * b, y + Y[i+1] * b, 0).color(to).endVertex();
        if (a == 0) return;
        buf.vertex(m, X[i] * a, y + Y[i] * a, 0).color(from).endVertex();
        buf.vertex(m, X[i+1] * b, y + Y[i+1] * b, 0).color(to).endVertex();
        buf.vertex(m, X[i+1] * a, y + Y[i+1] * a, 0).color(from).endVertex();
    }
}
