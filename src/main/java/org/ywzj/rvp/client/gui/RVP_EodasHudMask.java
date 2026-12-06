package org.ywzj.rvp.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.NamedGuiOverlay;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.shader.RVP_EodasRenderer;
import org.ywzj.rvp.client.shader.RVP_EodasViewport;
import org.ywzj.rvp.client.state.RVP_ClientEcmVictimState;

/** 裁剪与传感器窗口相交的雷达和 RWR，并收起跨越窗口边缘的侧栏。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_EodasHudMask {
    /** 本体固定翼的速度、高度、油门和姿态等读数。 */
    private static final ResourceLocation FLIGHT_OVERLAY = new ResourceLocation("ywzj_vehicle", "vehicle_fixed_wing");
    /** 同一侧栏上的干扰物、维修和快捷键提示。 */
    private static final ResourceLocation COUNTERMEASURES = RVP_MOD.modLocation("rvp_countermeasure_hud");
    /** 当前保留了绘制前颜色的图层，原层取消绘制时由下一层的 Pre 事件清理。 */
    private static NamedGuiOverlay capturedOverlay;

    private RVP_EodasHudMask() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void beforeOverlay(RenderGuiOverlayEvent.Pre event) {
        capturedOverlay = null;
        NamedGuiOverlay overlay = event.getOverlay();
        if (FLIGHT_OVERLAY.equals(overlay.id()) || COUNTERMEASURES.equals(overlay.id())) {
            // 数值和提示属于同一侧栏，整栏收起可避免留下被切开的字。
            if (RVP_EodasRenderer.windowDrawn()) event.setCanceled(true);
            return;
        }
        // 调用窗口颜色快照，保留雷达和 RWR 图层下已有的画面。
        if (needsMask(overlay.id()) && RVP_EodasRenderer.captureBeforeHud(event.getGuiGraphics())) {
            capturedOverlay = overlay;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void afterOverlay(RenderGuiOverlayEvent.Post event) {
        if (capturedOverlay != event.getOverlay()) return;
        capturedOverlay = null;
        // 调用窗口颜色还原，EODAS 专用仪表和其他图层按各自的顺序正常绘制。
        RVP_EodasRenderer.restoreAfterHud(event.getGuiGraphics());
    }

    private static boolean needsMask(ResourceLocation id) {
        if (!RVP_MOD.MOD_ID.equals(id.getNamespace())) return false;
        return switch (id.getPath()) {
            case "rvp_radar" -> true;
            // 调用假 RWR 状态，有目标锁定标记的帧才需要裁剪该层。
            case "rvp_ecm_fake_rwr" -> RVP_ClientEcmVictimState.isLocked();
            default -> false;
        };
    }

    /** 雷达标签碰到窗口边缘时整条隐藏，避免量程读数只剩后几位。 */
    static void drawRadarLabel(GuiGraphics graphics, Font font, String text, int centerX, int y, int color) {
        int textWidth = font.width(text);
        int x = centerX - textWidth / 2;
        if (RVP_EodasRenderer.windowDrawn()) {
            var target = Minecraft.getInstance().getMainRenderTarget();
            var viewport = RVP_EodasViewport.forSize(target.width, target.height);
            var pose = graphics.pose().last().pose();
            // 雷达文字只做平移和缩放，将包括阴影的文字边界映射到滤镜的像素坐标。
            float scaleX = target.width / (float) graphics.guiWidth();
            float scaleY = target.height / (float) graphics.guiHeight();
            float left = (pose.m30() + pose.m00() * x) * scaleX;
            float top = (pose.m31() + pose.m11() * y) * scaleY;
            if (viewport.intersects(left, top, left + pose.m00() * (textWidth + 1) * scaleX,
                    top + pose.m11() * (font.lineHeight + 1) * scaleY)) {
                return;
            }
        }
        graphics.drawString(font, text, x, y, color, true);
    }
}
