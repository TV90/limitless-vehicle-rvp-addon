package org.ywzj.rvp.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import org.joml.Vector3f;
import org.ywzj.rvp.client.shader.RVP_EodasRenderer;
import org.ywzj.rvp.client.shader.RVP_EodasViewport;
import org.ywzj.rvp.client.state.RVP_EodasState;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;

import java.util.Locale;

/** 以传感器窗口为坐标系绘制 EODAS 飞行仪表。 */
public final class RVP_EodasOverlay implements IGuiOverlay {
    private static final int WHITE = 0xFFF3FFF3;
    private static final float HEADING_SCALE = 4.6F;

    @Override
    public void render(ForgeGui gui, GuiGraphics graphics, float partialTick, int width, int height) {
        FixedWingVehicle aircraft = RVP_EodasState.activeAircraft();
        Minecraft mc = Minecraft.getInstance();
        if (aircraft == null || !RVP_EodasRenderer.windowDrawn() || mc.options.hideGui) return;

        var target = mc.getMainRenderTarget();
        var viewport = RVP_EodasViewport.forSize(target.width, target.height);
        float xScale = width / (float) target.width;
        float yScale = height / (float) target.height;
        // 文字按屏幕高度缩放，扩大窗口时文字和线宽不会跟着变粗。
        float scale = Math.max(1F, target.height / 1080F) * Math.min(xScale, yScale);
        int readingX = Math.round(viewport.halfWidth() * xScale * 0.48F / scale);
        int readingY = Math.round(viewport.halfHeight() * yScale * 0.22F / scale);
        int headingY = -Math.round(viewport.halfHeight() * yScale * 0.27F / scale);
        float heading = Mth.positiveModulo(mc.gameRenderer.getMainCamera().getYRot() + 180F, 360F);
        Vec3 velocity = aircraft.getDeltaMovement();
        double speed = velocity.length();
        Vector3f up = aircraft.rotYXZ(partialTick).transform(new Vector3f(0F, 1F, 0F));
        double alpha = speed < 1.0E-4 ? 0.0
                : Math.toDegrees(Math.asin(Mth.clamp(-velocity.dot(new Vec3(up)) / speed, -1, 1)));
        if (Math.abs(alpha) < 0.05) alpha = 0.0;

        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(viewport.centerX() * xScale, viewport.centerY() * yScale, 0F);
            pose.scale(scale, scale, 1F);
            drawHeading(graphics, mc.font, heading, headingY);
            graphics.fill(-4, 0, 5, 1, WHITE);
            graphics.fill(0, -4, 1, 5, WHITE);
            drawValue(graphics, mc.font, Long.toString((long) (speed * 72)), -readingX, readingY, false);
            graphics.drawString(mc.font, String.format(Locale.ROOT, "G %.1f", LocalVehiclePlayer.instance.displayG),
                    -readingX, readingY + 12, WHITE, true);
            graphics.drawString(mc.font, String.format(Locale.ROOT, "α %.1f", alpha),
                    -readingX, readingY + 23, WHITE, true);
            drawValue(graphics, mc.font, altitude(aircraft, partialTick), readingX, readingY, true);
        } finally {
            pose.popPose();
        }
    }

    private static void drawValue(GuiGraphics graphics, Font font, String value, int x, int y, boolean centered) {
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(x, y, 0);
            pose.scale(1.2F, 1.2F, 1F);
            graphics.drawString(font, value, centered ? -font.width(value) / 2 : 0, 0, WHITE, true);
        } finally {
            pose.popPose();
        }
    }

    private static void drawHeading(GuiGraphics graphics, Font font, float heading, int y) {
        int nearest = Math.round(heading / 10F) * 10;
        for (int bearing = nearest - 10; bearing <= nearest + 10; bearing += 10) {
            int x = Math.round((bearing - heading) * HEADING_SCALE);
            String label = String.format(Locale.ROOT, "%02d", Math.floorMod(bearing, 360) / 10);
            graphics.drawCenteredString(font, label, x, y, WHITE);
            graphics.fill(x, y + 11, x + 1, y + 15, WHITE);
        }
        graphics.fill(0, y + 18, 1, y + 19, WHITE);
        graphics.fill(-1, y + 19, 0, y + 21, WHITE);
        graphics.fill(1, y + 19, 2, y + 21, WHITE);
    }

    private static String altitude(FixedWingVehicle aircraft, float partialTick) {
        int x = aircraft.getBlockX();
        int z = aircraft.getBlockZ();
        var level = aircraft.level();
        if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)) return "—";
        int groundY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        double y = Mth.lerp(partialTick, aircraft.yo, aircraft.getY());
        return Long.toString(Math.max(0L, Math.round(y - groundY)));
    }
}
