package org.ywzj.rvp.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.ecm.RVP_UavJamManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/**
 * 部署式车载无人机被主动 ECM 干扰期间的客户端表现：
 * <ul>
 *   <li>本地递减干扰剩余 Tick，保证不同世界刻下也能按时结束；</li>
 *   <li>乘坐被干扰的无人载具时，在最上层画面叠加轻微雪花滤镜（稀疏白色噪点 + 极淡白雾），
 *       只轻微影响视线，不像 TV 失图那样整屏重度遮挡。</li>
 * </ul>
 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_UavJamOverlay {

    /** 动态噪点纹理 ID；重建时按 GUI 尺寸重新生成像素，不写任何资源文件。 */
    private static final ResourceLocation NOISE_TEXTURE = RVP_MOD.resourceLocation("uav_jam_static");
    /** 噪点刷新间隔（客户端 Tick）：每 4 刻换一张噪点，模拟雪花闪动。 */
    private static final int NOISE_REGEN_INTERVAL_TICKS = 4;

    private static DynamicTexture noiseTexture;
    private static int noiseWidth = -1;
    private static int noiseHeight = -1;
    private static int lastRegenTick = -1000;
    private static int clientTicks;
    /** 独立随机源：只用于视觉噪点，不消耗世界随机数。 */
    private static final RandomSource RANDOM = RandomSource.create();

    private RVP_UavJamOverlay() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        clientTicks++;
        // 调用干扰管理器客户端递减：按客户端本地 Tick 到期，不比较世界 gameTime。
        RVP_UavJamManager.tickClient();
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            RVP_UavJamManager.clearClientState();
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        RVP_UavJamManager.clearClientState();
    }

    /** 与其他全屏滤镜共用 CHAT_PANEL 之后的一次锚点，覆盖在最上层画面上。 */
    @SubscribeEvent
    public static void onRenderOverlay(RenderGuiOverlayEvent.Post event) {
        if (!event.getOverlay().id().equals(VanillaGuiOverlay.CHAT_PANEL.id())) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null || mc.level == null) {
            return;
        }
        // 只有正乘坐被干扰无人载具的玩家画面套雪花滤镜。
        if (!(mc.player.getVehicle() instanceof AbstractVehicle vehicle)) {
            return;
        }
        if (!RVP_UavJamManager.isClientJammed(vehicle.getId())) {
            return;
        }
        drawLightSnow(event.getGuiGraphics(), RVP_UavJamManager.getRemainingTicks(vehicle));
    }

    private static void drawLightSnow(GuiGraphics graphics, int remainingTicks) {
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        // 结束前 6 tick 轻微淡出，避免画面硬切；平时保持低强度不影响瞄准与 HUD 辨识。
        float alpha = Math.min(1f, Math.max(0.15f, remainingTicks / 6f));
        // 调用 TV 失图雪花同款程序化着色器（uav_snow 轻量档）：连续细粒/粗粒/行噪点、
        // 滚动暗带与扫描线，不用稀疏 CPU 噪点纹理，保持雪花屏质感但不过度遮挡。
        if (RVP_HitlVideoLossRenderer.drawUavSnow(graphics, alpha)) {
            return;
        }
        // 着色器缺失时回退旧的稀疏噪点纹理方案。
        // 半分辨率噪声纹理拉伸绘制：每个噪点约 2 个 GUI 像素，视觉上更接近雪花屏颗粒。
        int texW = Math.max(1, (width + 1) / 2);
        int texH = Math.max(1, (height + 1) / 2);
        boolean rebuilt = false;
        if (noiseTexture == null || noiseWidth != texW || noiseHeight != texH) {
            if (noiseTexture != null) {
                noiseTexture.close();
            }
            noiseTexture = new DynamicTexture(new NativeImage(texW, texH, false));
            Minecraft.getInstance().getTextureManager().register(NOISE_TEXTURE, noiseTexture);
            noiseWidth = texW;
            noiseHeight = texH;
            lastRegenTick = -1000;
            rebuilt = true;
        }
        if (rebuilt || clientTicks - lastRegenTick >= NOISE_REGEN_INTERVAL_TICKS) {
            regenNoise();
            lastRegenTick = clientTicks;
        }
        graphics.setColor(1f, 1f, 1f, alpha);
        try {
            graphics.blit(NOISE_TEXTURE, 0, 0, width, height, 0, 0, texW, texH, texW, texH);
        } finally {
            graphics.setColor(1f, 1f, 1f, 1f);
        }
        // 极淡白雾让画面有雪花屏整体感，透明度约 2.4%，不会严重遮挡视线。
        graphics.fill(0, 0, width, height, 0x06FFFFFF);
    }

    /** 稀疏噪点：少量高亮白点 + 更多极淡灰白点，其余像素透明。 */
    private static void regenNoise() {
        if (noiseTexture == null) {
            return;
        }
        NativeImage image = noiseTexture.getPixels();
        if (image == null) {
            return;
        }
        for (int y = 0; y < noiseHeight; y++) {
            for (int x = 0; x < noiseWidth; x++) {
                int roll = RANDOM.nextInt(1000);
                int argb = 0;
                if (roll < 16) {
                    int gray = 200 + RANDOM.nextInt(56);
                    int a = 70 + RANDOM.nextInt(80);
                    argb = (a << 24) | (gray << 16) | (gray << 8) | gray;
                } else if (roll < 130) {
                    int gray = 150 + RANDOM.nextInt(106);
                    int a = 10 + RANDOM.nextInt(20);
                    argb = (a << 24) | (gray << 16) | (gray << 8) | gray;
                }
                image.setPixelRGBA(x, y, argb);
            }
        }
        noiseTexture.upload();
    }
}
