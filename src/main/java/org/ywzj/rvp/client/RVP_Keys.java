package org.ywzj.rvp.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import org.ywzj.rvp.RVP_MOD;

import java.util.List;

@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public class RVP_Keys {

    private static KeyMapping key(String name, InputConstants.Type type, int key) {
        return new KeyMapping(
                "key.ywzj_rvp." + name + ".desc",
                KeyConflictContext.IN_GAME,
                KeyModifier.NONE,
                type,
                key,
                "key.category.ywzj_rvp"
        );
    }

    /** 打开快捷键面板，步行和乘车时均可用。 */
    public static final KeyMapping OPEN_BINDINGS = key("open_bindings", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F6);

    /** 打开战术地图或当前火力支援工具。 */
    public static final KeyMapping OPEN_GPS_PANEL = key("open_gps_panel", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K);

    /** 仅在战术地图上对选中目标请求快捷发射，默认空格，不占用驾驶按键。 */
    public static final KeyMapping MAP_QUICK_FIRE = new KeyMapping("key.ywzj_rvp.map_quick_fire.desc",
            KeyConflictContext.GUI, KeyModifier.NONE, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_SPACE,
            "key.category.ywzj_rvp");

    /** 辅助设备面板（AUI）：俯视图 + 设备状态栏目 + 快修顺序设置，默认 O。 */
    public static final KeyMapping OPEN_EQUIP_PANEL = key("open_equip_panel", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O);

    /** 通用本地调参工具，默认 F8；不要求乘坐载具，可在控制设置中改键。 */
    public static final KeyMapping OPEN_TUNING = key("open_tuning", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F8);

    /** 显示或隐藏命中调试信息。 */
    public static final KeyMapping DEBUG_OVERLAY = key("debug_overlay", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F10);

    /** 选择上一个反辐射或雷达目标。 */
    public static final KeyMapping ARM_SELECT_PREV = key("arm_select_prev", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_BRACKET);

    /** 选择下一个反辐射或雷达目标。 */
    public static final KeyMapping ARM_SELECT_NEXT = key("arm_select_next", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_BRACKET);

    /** 部署辅助载具。 */
    public static final KeyMapping DEPLOY_DEPLOYABLE_UAV = key("deploy_deployable_uav", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N);
    /** 个人地点标记与取消，默认 Ctrl+F，限定在飞行器内。 */
    public static final KeyMapping AIRCRAFT_MARK = new KeyMapping("key.ywzj_rvp.aircraft_mark.desc",
            org.ywzj.rvp.client.state.RVP_AircraftMark.INSTANCE, KeyModifier.CONTROL,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F, "key.category.ywzj_rvp");
    /** 切换辅助载具与母车。 */
    public static final KeyMapping SWITCH_DEPLOYABLE_UAV = key("switch_deployable_uav", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M);
    /** 切换无人机自动盘旋。 */
    public static final KeyMapping TOGGLE_UAV_LOITER = key("toggle_uav_loiter", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F);

    /** [RVP] 直升机舰船着舰 P 键（接近/着舰/起飞三态切换，2026-10-07）。 */
    public static final KeyMapping TOGGLE_HELI_DOCK = key("toggle_heli_dock", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_P);

    /** 切换头盔瞄准具或格斗模式。 */
    public static final KeyMapping HMD_TOGGLE = key("hmd_toggle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_5);
    /** 切换雷达是否隐藏友军航迹，默认 ↑。 */
    public static final KeyMapping RADAR_FRIENDLY_FILTER = key("radar_friendly_filter", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UP);
    /** 切换火控稳定器或 GPS 模式。 */
    public static final KeyMapping FIRE_CONTROL_STABILIZER = key("fire_control_stabilizer", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_6);
    /** 按住暂时关闭激光照射，松开恢复；沿用原键位 ID，保留用户已有绑定。 */
    public static final KeyMapping TOGGLE_LASER_DESIGNATION = key("toggle_laser_designation", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_GRAVE_ACCENT);
    /** 弹上重新指定目标。 */
    public static final KeyMapping HITL_REDESIGNATE = key("hitl_redesignate", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_R);
    /** 切换弹头视频通道。 */
    public static final KeyMapping HITL_SWITCH_VIDEO_MODE = key("hitl_switch_video_mode", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_4);
    /** 图像制导弹头镜头切换，独立于人在回路退出键。 */
    public static final KeyMapping OPTICAL_MISSILE_VIEW = key("optical_missile_view", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_U);
    /** 退出人在回路或按弹药配置提前引爆。 */
    public static final KeyMapping HITL_EXIT = key("hitl_exit", InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_RIGHT);

    /** 发射热焰弹（干扰 IR/AIR）。 */
    public static final KeyMapping FIRE_FLARE = key("fire_flare", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H);

    /** 发射箔条（干扰 SARH/ARH 与雷达锁定），对齐本体干扰弹键位（LEFT_ALT）。 */
    public static final KeyMapping FIRE_CHAFF = key("fire_chaff", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_ALT);

    /** 主动ECM 释放（与箔条同键位 LEFT_ALT，独立键，触发持续干扰状态）。 */
    public static final KeyMapping FIRE_ECM = key("fire_ecm", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_ALT);

    /**
     * 发射烟雾弹（地面载具干扰物，遮蔽光学制导）。默认 H，与热焰弹/本体 SMOKE_GRENADE_LAUNCH
     * 同键位：地面载具不配热焰弹，飞行器不配烟雾，服务端按各自 countermeasure 配置过滤。
     */
    public static final KeyMapping FIRE_SMOKE = key("fire_smoke", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H);

    /** 快速维修（载具内一键回血 + 渐进恢复骨骼模块）。默认 ;（2026-09-25 由 G 改键，用户定版）。 */
    public static final KeyMapping USE_MAINTENANCE = key("use_maintenance", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_SEMICOLON);

    /** 注册与面板共用分组，动作的触发条件仍由各功能模块负责。 */
    public enum Group {
        /** 面板和维修。 */
        GENERAL(OPEN_BINDINGS, OPEN_GPS_PANEL, OPEN_EQUIP_PANEL, USE_MAINTENANCE),
        /** 火控与传感器。 */
        SENSORS(MAP_QUICK_FIRE, HMD_TOGGLE, FIRE_CONTROL_STABILIZER, RADAR_FRIENDLY_FILTER, TOGGLE_LASER_DESIGNATION,
                ARM_SELECT_PREV, ARM_SELECT_NEXT),
        /** 制导与弹头视角。 */
        GUIDANCE(HITL_REDESIGNATE, HITL_SWITCH_VIDEO_MODE, OPTICAL_MISSILE_VIEW, HITL_EXIT),
        /** 防御与反制。 */
        DEFENSE(FIRE_FLARE, FIRE_SMOKE, FIRE_CHAFF, FIRE_ECM),
        /** 辅助载具与飞行。 */
        FLIGHT(AIRCRAFT_MARK, DEPLOY_DEPLOYABLE_UAV, SWITCH_DEPLOYABLE_UAV, TOGGLE_UAV_LOITER, TOGGLE_HELI_DOCK),
        /** 开发工具。 */
        DEBUG(OPEN_TUNING, DEBUG_OVERLAY);

        /** 保留 Forge 注册对象，避免复制玩家的键位状态。 */
        public final List<KeyMapping> keys;

        Group(KeyMapping... keys) {
            this.keys = List.of(keys);
        }
    }

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        for (Group group : Group.values()) group.keys.forEach(event::register);
    }
}
