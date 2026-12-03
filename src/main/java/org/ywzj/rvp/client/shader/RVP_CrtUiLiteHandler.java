package org.ywzj.rvp.client.shader;

import org.ywzj.rvp.client.performance.RVP_RenderMetric;
import org.ywzj.rvp.client.performance.RVP_RenderStage;
import org.ywzj.rvp.client.performance.RVP_RenderPerformance;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.PostPass;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.client.render.util.PostPassesGetter;
import org.ywzj.vehicle.client.shader.ThermalHandler;

@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class RVP_CrtUiLiteHandler implements ResourceManagerReloadListener {
    private static final ResourceLocation CRT_UI_LITE_EFFECT =
            RVP_MOD.resourceLocation("ywzj_rvp:shaders/post/crt_ui_lite.json");

    private static PostChain postChain;
    private static int lastWidth;
    private static int lastHeight;
    private static boolean active;

    public static void setActive(boolean active) {
        if (RVP_CrtUiLiteHandler.active != active) {
            RVP_CrtUiLiteHandler.active = active;
            if (!active) {
                cleanup();
            }
        }
    }

    public static boolean isActive() {
        return active;
    }

    @Override
    public void onResourceManagerReload(ResourceManager resourceManager) {
        cleanup();
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onThermalRenderLevel(RenderLevelStageEvent event) {
        // 本体在 NORMAL 阶段合成热像，按已畸变的场景坐标读取热缓冲。
        // 先输出 CRT 场景，让热源与地形经历同样的一次畸变。
        if (active && ThermalHandler.isActive()) {
            renderCrt(event);
        }
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (active && !ThermalHandler.isActive()) {
            renderCrt(event);
        }
    }

    private static void renderCrt(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (!ensureChain(minecraft)) {
            return;
        }
        // 调用通用后处理计时，原处理链和步骤顺序保持不变。
        RVP_RenderPerformance.post(RVP_RenderStage.CRT, postChain, event.getPartialTick(), lastWidth, lastHeight);
        if (postChain instanceof PostPassesGetter getter) {
            for (PostPass pass : getter.getPasses()) {
                pass.getEffect().safeGetUniform("Resolution")
                        .set((float) minecraft.getWindow().getWidth(), (float) minecraft.getWindow().getHeight());
            }
        }
        minecraft.getMainRenderTarget().bindWrite(true);
    }

    private static boolean ensureChain(Minecraft mc) {
        if (postChain == null) {
            try {
                postChain = new PostChain(mc.getTextureManager(), mc.getResourceManager(),
                        mc.getMainRenderTarget(), CRT_UI_LITE_EFFECT);
                postChain.resize(mc.getWindow().getWidth(), mc.getWindow().getHeight());
                lastWidth = mc.getWindow().getWidth();
                lastHeight = mc.getWindow().getHeight();
            } catch (Exception e) {
                e.printStackTrace();
                active = false;
                return false;
            }
        }
        if (lastWidth != mc.getWindow().getWidth() || lastHeight != mc.getWindow().getHeight()) {
            lastWidth = mc.getWindow().getWidth();
            lastHeight = mc.getWindow().getHeight();
            postChain.resize(lastWidth, lastHeight);
        }
        return true;
    }

    private static void cleanup() {
        if (postChain != null) {
            postChain.close();
            postChain = null;
        }
    }
}
