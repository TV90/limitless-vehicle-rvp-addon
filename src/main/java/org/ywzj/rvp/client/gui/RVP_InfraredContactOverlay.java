package org.ywzj.rvp.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import org.joml.Matrix4f;
import org.ywzj.rvp.client.state.RVP_ClientHitlState;
import org.ywzj.rvp.client.state.RVP_ClientInfraredSearch;
import org.ywzj.rvp.client.state.RVP_ClientProjectileRenderInterpolator;
import org.ywzj.vehicle.util.VectorUtil;

/** 以逐帧位置投影被动红外接触，线框始终保持绿色。 */
public final class RVP_InfraredContactOverlay implements IGuiOverlay {
    /** 绿色标记颜色。 */
    private static final int GREEN = 0xFF76FF69;

    @Override
    public void render(ForgeGui gui, GuiGraphics graphics, float partialTick, int width, int height) {
        var mc = Minecraft.getInstance();
        if (mc.options.hideGui || RVP_ClientHitlState.isActive()) return;
        var contacts = RVP_ClientInfraredSearch.contacts().iterator();
        if (!contacts.hasNext()) return;

        graphics.flush();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        var builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        Matrix4f pose = graphics.pose().last().pose();
        float radius = Math.max(2.4F, height * 0.0088F);
        while (contacts.hasNext()) {
            var contact = contacts.next();
            if (!contact.entity().isAlive()) continue;
            // 复用弹体和载具的逐帧插值与本体 HUD 投影，排除相机背面。
            var center = RVP_ClientProjectileRenderInterpolator.resolveRenderCenter(contact.entity(), partialTick);
            var screen = VectorUtil.worldToScreen(center);
            if (!(screen.z > 0 && screen.x >= 0 && screen.x <= width && screen.y >= 0 && screen.y <= height)) continue;
            float x = (float) screen.x;
            float y = (float) screen.y;
            switch (contact.kind()) {
                case FRIENDLY_VEHICLE -> polygon(builder, pose, x, y, radius, 16);
                case OTHER_VEHICLE -> polygon(builder, pose, x, y, radius, 4);
                case MISSILE -> {
                    float half = radius * 0.72F;
                    line(builder, pose, x - half, y - half, x + half, y + half);
                    line(builder, pose, x - half, y + half, x + half, y - half);
                }
            }
        }
        var mesh = builder.endOrDiscardIfEmpty();
        if (mesh != null) BufferUploader.drawWithShader(mesh);
    }

    private static void polygon(BufferBuilder builder, Matrix4f pose, float x, float y, float radius, int sides) {
        float lastX = x + radius;
        float lastY = y;
        for (int i = 1; i <= sides; i++) {
            double angle = 2.0 * Math.PI * i / sides;
            float nextX = x + (float) Math.cos(angle) * radius;
            float nextY = y + (float) Math.sin(angle) * radius;
            line(builder, pose, lastX, lastY, nextX, nextY);
            lastX = nextX;
            lastY = nextY;
        }
    }

    private static void line(BufferBuilder builder, Matrix4f pose, float x1, float y1, float x2, float y2) {
        builder.vertex(pose, x1, y1, 0).color(GREEN).endVertex();
        builder.vertex(pose, x2, y2, 0).color(GREEN).endVertex();
    }
}
