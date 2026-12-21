package org.ywzj.rvp.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.shader.RVP_EodasRenderer;

/** EODAS 使用独立飞行读数，雷达和告警照常绘制。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_EodasHudMask {
    /** 本体固定翼的速度、高度、油门和姿态等读数。 */
    private static final ResourceLocation FLIGHT_OVERLAY = new ResourceLocation("ywzj_vehicle", "vehicle_fixed_wing");
    /** 同一侧栏上的干扰物、维修和快捷键提示。 */
    private static final ResourceLocation COUNTERMEASURES = RVP_MOD.modLocation("rvp_countermeasure_hud");
    private RVP_EodasHudMask() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void beforeOverlay(RenderGuiOverlayEvent.Pre event) {
        var id = event.getOverlay().id();
        if ((FLIGHT_OVERLAY.equals(id) || COUNTERMEASURES.equals(id)) && RVP_EodasRenderer.windowDrawn()) {
            event.setCanceled(true);
        }
    }

    static void drawRadarLabel(GuiGraphics graphics, Font font, String text, int centerX, int y, int color) {
        int textWidth = font.width(text);
        int x = centerX - textWidth / 2;
        graphics.drawString(font, text, x, y, color, true);
    }
}
