package org.ywzj.rvp.client.gui;

import com.mojang.logging.LogUtils;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.debug.RVP_DebugFlags;

/**
 * 注册 RVP 自定义 overlay。仅在 mod 事件总线上处理注册。
 * <p>
 * 取消原版 overlay 由 {@link RVP_OverlayCancelHandler} 在 Forge 总线上处理。
 * </p>
 * <p>
 * 全部与本体的载具 HUD 一样注册到 {@link VanillaGuiOverlay#CHAT_PANEL} 之下（即渲染于聊天框之前），
 * 与本体燃油/速度等文字处于同一渲染层：被聊天框半透明背景覆盖时能正常透过 alpha 混合显示，
 * 不会像 registerAboveAll 那样因渲染层/深度差异被聊天背景彻底遮死。相对层序仍按注册顺序保持。
 * </p>
 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public class RVP_OverlayRegistry {

    private static final Logger LOGGER = LogUtils.getLogger();

    @SubscribeEvent
    public static void onRegisterHud(RegisterGuiOverlaysEvent event) {
        // HUD overlay 注册探针（开关：/rvpdebug flags hud）
        if (RVP_DebugFlags.HUD.isEnabled()) {
            LOGGER.info("[RVP-Hud] onRegisterHud fired");
        }
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_vehicle_actions", new RVP_VehicleActionHudOverlay());
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_eodas", new RVP_EodasOverlay());
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_radar", new RVP_RadarOverlay());
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_scope", new RVP_ScopeOverlay());
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_scope_attitude",
                (gui, graphics, partial, width, height) -> RVP_CockpitAttitude.renderScope(graphics, partial));
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_infrared_contacts", new RVP_InfraredContactOverlay());
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_missile", new RVP_MissileOverlay());
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_machinegun_lead", new RVP_MachinegunLeadOverlay());
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_charge_bar", new RVP_ChargeBarOverlay());
        // 弹药栏上方的右侧信息栈（过热 → AHEAD 装订 → 定距空爆装订）：
        // 必须排在 rvp_machinegun_lead 之后 —— AHEAD 解算结果由该 overlay 每帧上报，本层紧随其后读取。
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_heat_hud", RVP_RightInfoStackOverlay.create());
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_countermeasure_hud", new RVP_CountermeasureHudOverlay());
        // 主动ECM 伪造锁定 blip：注册在 CHAT_PANEL 之下、与其他 RVP overlay 同层。
        // Forge 禁止对其他 mod 的 overlay 排序，这里靠注册顺序（RVP 在本体之后注册）
        // 让本覆盖层在本体 vehicle_radar 之后绘制，落在 RWR 表盘之上。
        // 放在命中展板之前，避免 blip 盖住命中提示栏。
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_ecm_fake_rwr", new RVP_EcmFakeRwrOverlay());
        // 轻量化炮兵地图：选中炮兵武器时在左上角显示。
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_mini_artillery_map", new RVP_MiniArtilleryMapOverlay());
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_lock_warning", new RVP_LockWarningOverlay());
        // 生物头顶伤害飘字放在雷达层之后。
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_damage_number", new RVP_DamageNumberOverlay());
        // 以下原为 RenderGuiOverlayEvent.Post(CHAT_PANEL) 绘制：统一迁到本体 HUD 同款
        // 「CHAT_PANEL 之下」图层，半透明聊天框叠上时和本体字体一起透出并被正常压暗。
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_gps", new IGuiOverlay() {
            @Override
            public void render(net.minecraftforge.client.gui.overlay.ForgeGui gui, net.minecraft.client.gui.GuiGraphics graphics,
                               float partialTick, int screenWidth, int screenHeight) {
                RVP_GPSOverlay.render(graphics);
            }
        });
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_gunner", new IGuiOverlay() {
            @Override
            public void render(net.minecraftforge.client.gui.overlay.ForgeGui gui, net.minecraft.client.gui.GuiGraphics graphics,
                               float partialTick, int screenWidth, int screenHeight) {
                RVP_GunnerOverlay.render(graphics);
            }
        });
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_msl", new IGuiOverlay() {
            @Override
            public void render(net.minecraftforge.client.gui.overlay.ForgeGui gui, net.minecraft.client.gui.GuiGraphics graphics,
                               float partialTick, int screenWidth, int screenHeight) {
                RVP_MslOverlay.render(graphics, partialTick);
            }
        });
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_rocket_ccip", new IGuiOverlay() {
            @Override
            public void render(net.minecraftforge.client.gui.overlay.ForgeGui gui, net.minecraft.client.gui.GuiGraphics graphics,
                               float partialTick, int screenWidth, int screenHeight) {
                RVP_RocketCcipOverlay.render(graphics);
            }
        });
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_arm", new IGuiOverlay() {
            @Override
            public void render(net.minecraftforge.client.gui.overlay.ForgeGui gui, net.minecraft.client.gui.GuiGraphics graphics,
                               float partialTick, int screenWidth, int screenHeight) {
                RVP_ArmOverlay.render(graphics, partialTick);
            }
        });
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_targeting_pod_marker", new IGuiOverlay() {
            @Override
            public void render(net.minecraftforge.client.gui.overlay.ForgeGui gui, net.minecraft.client.gui.GuiGraphics graphics,
                               float partialTick, int screenWidth, int screenHeight) {
                org.ywzj.rvp.client.render.RVP_TargetingPodMarkerRenderer.renderOverlay(graphics);
            }
        });
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_hmd", new IGuiOverlay() {
            @Override
            public void render(net.minecraftforge.client.gui.overlay.ForgeGui gui, net.minecraft.client.gui.GuiGraphics graphics,
                               float partialTick, int screenWidth, int screenHeight) {
                if (org.ywzj.rvp.client.state.RVP_ClientHmdState.getInstance().isHmdMode()) {
                    RVP_HmdOverlay.render(graphics);
                }
            }
        });
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_saclos_hint", new IGuiOverlay() {
            @Override
            public void render(net.minecraftforge.client.gui.overlay.ForgeGui gui, net.minecraft.client.gui.GuiGraphics graphics,
                               float partialTick, int screenWidth, int screenHeight) {
                RVP_SaclosOverlay.render(graphics);
            }
        });
        // 图像制导的识别框、十字和锁定截图位于雪花之下。
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_optical_targeting",
                (gui, graphics, partialTick, width, height) ->
                        org.ywzj.rvp.client.state.RVP_ClientOpticalState.render(graphics));
        // 失图必须晚于载具瞄具黑色遮罩绘制，否则状态已触发但实际画面仍被盖成黑屏。
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_hitl_video_background", new RVP_HitlVideoBackgroundOverlay());
        // 命中展板和 TV 状态文字位于雪花之上，仍由聊天层覆盖。
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_hit_indicator", new RVP_HitIndicatorOverlay());
        // 人在回路电视 HUD：走本体同款 CHAT_PANEL 之下图层；注册在最后保持 HITL 画面在最上层。
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "rvp_tv_missile", new RVP_TVMissileOverlay());
    }
}
