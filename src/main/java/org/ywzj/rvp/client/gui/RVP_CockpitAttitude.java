package org.ywzj.rvp.client.gui;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.ywzj.vehicle.client.gui.VehicleHudLayout;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;

/** 驾驶位圆表与独立座舱方屏共用姿态、刻度和批量顶点提交。 */
public final class RVP_CockpitAttitude {
    private RVP_CockpitAttitude() {}

    /** 观瞄模式不经过本体的 renderRollInfo，由独立的 HUD 入口补画，取机体姿态。 */
    static void renderScope(GuiGraphics graphics, float partialTick) {
        LocalVehiclePlayer local = LocalVehiclePlayer.instance;
        if (local == null || local.viewType != LocalVehiclePlayer.ViewType.SCOPE
                || Minecraft.getInstance().options.hideGui || !local.onVehicle()) return;
        AbstractVehicle vehicle = local.vehicle;
        if (!(vehicle instanceof FixedWingVehicle || vehicle instanceof RotaryWingVehicle)
                || local.getPlayer() == null || local.getPlayer() != vehicle.getDriver()) return;
        try (VehicleHudLayout ignored = VehicleHudLayout.begin(graphics)) {
            render(graphics, partialTick, vehicle);
        }
    }

    /** 方屏直接按离屏目标像素定位，与窗口尺寸和 GUI 比例无关。 */
    public static void renderScreen(GuiGraphics graphics, int width, int height, AbstractVehicle vehicle) {
        draw(graphics, -vehicle.getXRot(), -vehicle.getZRot(),
                width * .5f, height * .5f, Math.min(width, height), true);
    }

    public static void render(GuiGraphics graphics, float partialTick, AbstractVehicle vehicle) {
        if (graphics.guiHeight() <= 0 || graphics.guiWidth() <= 0) return;
        float width = graphics.guiWidth() * VehicleHudLayout.HEIGHT / graphics.guiHeight();
        // 用本体状态面板的虚拟坐标定位，座位数决定名单占用高度。
        var dial = RVP_AttitudeDial.layout(width, vehicle.seats.size());
        // 本体负俯仰为抬头，正滚转为右倾；经最短角插值后向反方向转地平线。
        float pitch = -Mth.rotLerp(partialTick, vehicle.xRotO, vehicle.getXRot());
        float bank = -Mth.rotLerp(partialTick, vehicle.zRotO, vehicle.getZRot());
        draw(graphics, pitch, bank, dial.x(), dial.y(), dial.diameter(), false);
    }

    private static void draw(GuiGraphics graphics, float pitch, float bank, float x, float y,
                             float size, boolean square) {
        graphics.flush();
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(x, y, 0);
            float scale = size / 160f;
            pose.scale(scale, scale, 1);
            Matrix4f matrix = pose.last().pose();
            VertexConsumer buf = graphics.bufferSource().getBuffer(RenderType.gui());
            // 复用原版 GUI 混合和深度状态。三角形以末点重复的四边形提交，整个表盘一次刷新。
            // 座舱画布可能翻转 Y 轴。同步反转三角形，保证在背面剔除开启时仍有画面。
            boolean flip = matrix.m00()*matrix.m11() < matrix.m01()*matrix.m10();
            RVP_AttitudeDial.draw(pitch, bank, square, (color, ax, ay, bx, by, cx, cy) -> {
                vertex(buf, matrix, ax, ay, color);
                vertex(buf, matrix, flip ? cx : bx, flip ? cy : by, color);
                vertex(buf, matrix, flip ? bx : cx, flip ? by : cy, color);
                vertex(buf, matrix, flip ? bx : cx, flip ? by : cy, color);
            });
            graphics.flush();
        } finally {
            pose.popPose();
        }
    }

    /** 逐顶点写入颜色，避免改变其它 HUD 的全局着色。 */
    private static void vertex(VertexConsumer buf, Matrix4f matrix, double x, double y, int color) {
        buf.vertex(matrix, (float) x, (float) y, 0).color(color).endVertex();
    }
}
