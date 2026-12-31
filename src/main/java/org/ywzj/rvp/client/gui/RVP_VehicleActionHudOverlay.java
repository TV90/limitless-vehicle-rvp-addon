package org.ywzj.rvp.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import org.ywzj.rvp.client.RVP_Keys;
import org.ywzj.rvp.client.firecontrol.RVP_LaserRangefinderClient;
import org.ywzj.rvp.client.lead.RVP_MachinegunLeadSolver;
import org.ywzj.rvp.client.state.RVP_ClientApsPowerState;
import org.ywzj.rvp.client.state.RVP_ClientBoneModuleState;
import org.ywzj.rvp.vehicle.BoneModuleType;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.rvp.client.state.RVP_ClientHitlState;
import org.ywzj.rvp.client.state.RVP_ClientOpticalState;
import org.ywzj.rvp.client.state.RVP_ClientAtv;
import org.ywzj.rvp.client.state.RVP_ClientAuxiliaryHudState;
import org.ywzj.rvp.client.state.RVP_ClientGPSState;
import org.ywzj.rvp.client.state.RVP_ClientGPSUtil;
import org.ywzj.rvp.client.state.RVP_ClientHmdState;
import org.ywzj.rvp.client.state.RVP_ClientLoiterState;
import org.ywzj.rvp.client.state.RVP_ClientLoiterSupport;
import org.ywzj.rvp.client.state.RVP_ClientRotaryFlightModeState;
import org.ywzj.rvp.client.state.RVP_FireControlStabilizerState;
import org.ywzj.rvp.client.state.RVP_NvgState;
import org.ywzj.rvp.client.state.RVP_EodasState;
import org.ywzj.rvp.client.state.RVP_ClientInfraredSearch;
import org.ywzj.rvp.client.state.RVP_ClientRadarFriendlyFilter;
import org.ywzj.rvp.config.RVP_VehicleExtendedConfigManager;
import org.ywzj.rvp.event.RVP_RotaryFlightMode;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.rvp.client.util.RVP_LangHelper;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.core.RVP_FocusLockSnapState;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.rvp.weapon.fuse.RVP_AirburstRangeStore;
import org.ywzj.rvp.weapon.util.RVP_WeaponLeafResolver;
import org.ywzj.rvp.vehicle.RVP_ApsRuntimeManager;
import org.ywzj.vehicle.all.AllKeys;
import org.ywzj.vehicle.custom.weapon.data.VehicleMissileWeaponData;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.weapon.VehicleMissile;
import java.util.ArrayList;
import java.util.List;
import static org.ywzj.rvp.client.gui.RVP_VehicleActionHudModel.*;

/** 随分辨率适配的载具动作条，按辅助载具状态和当前武器能力显示。 */
public final class RVP_VehicleActionHudOverlay implements IGuiOverlay {
    private static final ResourceLocation[] TEXTURES = {
            texture("deploy_auxiliary"), texture("switch_auxiliary"), texture("tactical_map"), texture("vehicle_status"),
            texture("seeker"), texture("fire_control_stable"), texture("fire_control_semi_auto"), texture("fire_control_off"),
            texture("quick_lock"), texture("loiter"),
            texture("rotary_normal"), texture("rotary_auto_collective"), texture("rotary_hover"),
            texture("gps_mark"), texture("gps_single"), texture("gps_multi"), texture("gps_fast"), texture("gps_radar"),
            texture("airburst"),
            texture("vision_white"), texture("vision_night"), texture("vision_thermal"),
            texture("fire_support_bind"), texture("artillery_map"), texture("focus_lock"),
            // HITL 复用已有锁点、切换和空爆图标，不覆盖美术资源。
            texture("focus_lock"), texture("switch_auxiliary"), texture("airburst"), texture("switch_auxiliary"),
            texture("switch_auxiliary"), texture("focus_lock"), texture("laser_rangefinder"), texture("vision_thermal"),
            texture("radar_friendly_filter"), texture("focus_lock"), texture("aps_toggle"),
            texture("coincidence_rangefinder"), texture("radar_toggle")};
    private static final ResourceLocation DEPLOYED_TEXTURE = texture("deployed_auxiliary");
    private static final String[] LABELS = {"deploy_auxiliary", "switch_auxiliary", "tactical_map", "vehicle_status",
            "seeker", "fire_control_stable", "fire_control_semi_auto", "fire_control_off", "quick_lock",
            "loiter", "rotary_normal", "rotary_auto_collective", "rotary_hover",
            "gps_mark", "gps_single", "gps_multi", "gps_fast", "gps_radar", "airburst",
            "vision_white", "vision_night", "vision_thermal", "fire_support_bind", "artillery_map", "focus_lock",
            "hitl_redesignate", "hitl_exit", "hitl_detonate", "hitl_view", "optical_exit", "optical_lock",
            "laser_rangefinder", "vision_eodas", "radar_friendly_filter", "atv_models", "aps_toggle",
            "coincidence_rangefinder", "radar_toggle"};
    private static final KeyMapping[] BINDINGS = {RVP_Keys.DEPLOY_DEPLOYABLE_UAV, RVP_Keys.SWITCH_DEPLOYABLE_UAV,
            RVP_Keys.OPEN_GPS_PANEL, RVP_Keys.OPEN_EQUIP_PANEL, AllKeys.TOGGLE_SEEKER,
            RVP_Keys.FIRE_CONTROL_STABILIZER, RVP_Keys.FIRE_CONTROL_STABILIZER, RVP_Keys.FIRE_CONTROL_STABILIZER,
            RVP_Keys.HMD_TOGGLE, RVP_Keys.TOGGLE_UAV_LOITER,
            AllKeys.TOGGLE_CONTROL_ASSIST, AllKeys.TOGGLE_CONTROL_ASSIST, AllKeys.TOGGLE_CONTROL_ASSIST,
            // GPS 标点与定距装订都走本体锁定键（R），GPS 模式切换沿用火控稳定器键（6）
            AllKeys.FIRE_CONTROL_LOCK, RVP_Keys.FIRE_CONTROL_STABILIZER, RVP_Keys.FIRE_CONTROL_STABILIZER,
            RVP_Keys.FIRE_CONTROL_STABILIZER, RVP_Keys.FIRE_CONTROL_STABILIZER, AllKeys.FIRE_CONTROL_LOCK,
            // 白光/夜视/热成像三态共用本体热成像键
            AllKeys.TOGGLE_THERMAL_IMAGING, AllKeys.TOGGLE_THERMAL_IMAGING, AllKeys.TOGGLE_THERMAL_IMAGING,
            // 火力装订/炮兵地图与战术地图共用 K 键
            RVP_Keys.OPEN_GPS_PANEL, RVP_Keys.OPEN_GPS_PANEL,
            // 焦点锁定沿用本体锁定键（R）
            AllKeys.FIRE_CONTROL_LOCK,
            RVP_Keys.HITL_REDESIGNATE, RVP_Keys.HITL_EXIT, RVP_Keys.HITL_EXIT, RVP_Keys.OPTICAL_MISSILE_VIEW,
            // TV 发射前锁定显示导引头键，弹上重新指定仍显示原人在回路键位。
            RVP_Keys.OPTICAL_MISSILE_VIEW, AllKeys.TOGGLE_SEEKER, AllKeys.TOGGLE_SEEKER,
            AllKeys.TOGGLE_THERMAL_IMAGING, RVP_Keys.RADAR_FRIENDLY_FILTER, AllKeys.TOGGLE_SEEKER,
            // APS 总开关沿用本体雷达开关键（默认 3）。
            AllKeys.TOGGLE_RADAR, AllKeys.TOGGLE_SEEKER, AllKeys.TOGGLE_RADAR};
    private static ResourceLocation texture(String name) {
        return new ResourceLocation("ywzj_rvp", "textures/gui/actions/" + name + ".png");
    }

    @Override public void render(ForgeGui gui, GuiGraphics graphics, float partialTick, int width, int height) {
        var mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null || mc.player == null || mc.level == null
                || !(mc.player.getVehicle() instanceof org.ywzj.vehicle.entity.vehicle.AbstractVehicle vehicle)
                || RVP_ClientHitlState.isActive() || RVP_ClientHitlState.isNoImage(mc.level)) return;
        var state = RVP_ClientAuxiliaryHudState.get(vehicle.getUUID(), mc.level.getGameTime());
        var operator = LocalVehiclePlayer.instance;
        WeaponUnit unit = operator != null && operator.onVehicle() && operator.vehicle == vehicle ? operator.getWeaponUnit() : null;
        boolean fcsDamaged = unit != null && org.ywzj.rvp.client.state.RVP_ClientFcsState.isDestroyed(unit);
        Action seekerKeyAction = null;
        boolean seekerKeyActive = false;
        if (unit != null) {
            if (RVP_ClientAtv.selected(unit)) {
                seekerKeyAction = Action.ATV_MODELS;
                seekerKeyActive = !RVP_ClientAtv.keys().isEmpty();
            } else if (unit.rotByAim && mc.options.getCameraType().isFirstPerson()
                    && RVP_LaserRangefinderClient.usesMode(unit)) {
                seekerKeyAction = org.ywzj.rvp.weapon.laser.RVP_LaserRangefinder.isCoincidence(unit)
                        ? Action.COINCIDENCE_RANGEFINDER : Action.LASER_RANGEFINDER;
                seekerKeyActive = RVP_LaserRangefinderClient.hasMeasurement(unit);
            } else if (supportsSeeker(unit)) {
                seekerKeyAction = Action.SEEKER;
                seekerKeyActive = unit.isSeekerOn();
            }
        }
        // 火控三态只占一张卡：图标/文案按当前模式切换，稳定/半自动视为火控开启（常亮），关闭不亮
        Action fireControlAction = null;
        boolean fireControlActive = false;
        if (unit != null && RVP_MachinegunLeadSolver.isCurrentRvpMachinegun(unit)
                && RVP_FireControlStabilizerState.hasMultipleFireControlModes(unit)
                && !RVP_ClientGPSUtil.isGPSBombSelected()) {
            if (fcsDamaged) {
                fireControlAction = Action.FIRE_CONTROL_OFF;
                fireControlActive = false;
            } else {
                RVP_FireControlStabilizerState.Mode mode = RVP_FireControlStabilizerState.getMode(unit);
                fireControlAction = switch (mode) {
                    case STABLE -> Action.FIRE_CONTROL_STABLE;
                    case SEMI_AUTO -> Action.FIRE_CONTROL_SEMI_AUTO;
                    case OFF -> Action.FIRE_CONTROL_OFF;
                };
                fireControlActive = mode != RVP_FireControlStabilizerState.Mode.OFF;
            }
        }
        boolean optical = RVP_ClientOpticalState.isOpticalWeapon(unit);
        boolean manualTv = optical && seekerKeyAction != Action.ATV_MODELS;
        boolean quickLock = !manualTv && unit != null && RVP_ClientHmdState.supportsQuickLock(unit);
        RVP_ClientHmdState quickLockHmd = RVP_ClientHmdState.getInstance();
        // 只有 EO 快速搜索受 FCS 影响；雷达头瞄仍走雷达自身状态。
        boolean eoQuickLock = quickLock && quickLockHmd.getRadarHmdUnit(unit) == null;
        // 快速锁定图标只代表雷达/光电头瞄；IR 头瞄开启不能点亮它。
        boolean quickLockActive = quickLock && (!fcsDamaged || !eoQuickLock)
                && (quickLockHmd.isRadarHmd() || quickLockHmd.isEoHmd());
        // GPS 标点在 FAST 模式下由开火键直接取点，R 键被禁用，因此不显示标点卡
        boolean gpsSelected = unit != null && RVP_ClientGPSUtil.isGPSBombSelected();
        RVP_ClientGPSState.Mode gpsMode = RVP_ClientGPSState.getMode();
        boolean gpsMark = gpsSelected && gpsMode != RVP_ClientGPSState.Mode.FAST;
        boolean gpsMarkActive = gpsMark && RVP_ClientGPSState.isActive();
        Action gpsModeAction = !gpsSelected ? null : switch (gpsMode) {
            case SINGLE -> Action.GPS_SINGLE;
            case MULTI -> Action.GPS_MULTI;
            case FAST -> Action.GPS_FAST;
            case RADAR -> Action.GPS_RADAR;
        };
        // 定距空爆卡：按引信数据通用判定（3OF82/3OF26EDKV/XM914 等），AHEAD 自动装订不显示
        boolean airburst = false;
        boolean airburstActive = false;
        if (unit != null) {
            AbstractVehicleWeapon<?> leaf = RVP_WeaponLeafResolver.resolveLeaf(unit).orElse(null);
            if (leaf instanceof RVP_WeaponBase rvpWeapon
                    && rvpWeapon.getData().getFuseData().isProgrammableAirburst()
                    && !rvpWeapon.getData().getFuseData().isAheadEnabled()) {
                airburst = true;
                airburstActive = RVP_AirburstRangeStore.get(vehicle, unit, rvpWeapon.getIndex()) > 0;
            }
        }
        // 通道三态卡：同一按键循环白光/夜视/热成像，状态判定与 RVP_ClientEvents 的按键语义一致。
        Action visionAction = null;
        boolean visionActive = false;
        if (RVP_EodasState.isCockpitMode(LocalVehiclePlayer.instance)) {
            visionAction = Action.VISION_EODAS;
            visionActive = RVP_EodasState.activeAircraft() != null;
        } else if (unit != null) {
            boolean hasThermal = unit.withThermalImager();
            boolean hasNightVision = unit.getData() instanceof WeaponUnitDataExt ext
                    && ext.ywzj_rvp$withNightVision();
            if (hasThermal || hasNightVision) {
                boolean scope = LocalVehiclePlayer.instance.viewType == LocalVehiclePlayer.ViewType.SCOPE;
                if (fcsDamaged) {
                    visionAction = hasThermal ? Action.VISION_THERMAL : Action.VISION_NIGHT;
                    visionActive = false;
                } else if (scope && hasThermal) {
                    // 观瞄态有热成像：开关归本体 thermalImaging，夜视让位。
                    boolean thermal = LocalVehiclePlayer.instance.thermalImaging;
                    visionAction = thermal ? Action.VISION_THERMAL : Action.VISION_WHITE;
                    visionActive = thermal;
                } else if (scope && hasNightVision) {
                    boolean nvg = RVP_NvgState.isScopeEnabled();
                    visionAction = nvg ? Action.VISION_NIGHT : Action.VISION_WHITE;
                    visionActive = nvg;
                } else {
                    // 第三人称热成像不存在，该键控制的是夜视位。
                    boolean nvg = RVP_NvgState.isThirdPersonEnabled() && (hasNightVision || hasThermal);
                    visionAction = nvg ? Action.VISION_NIGHT : Action.VISION_WHITE;
                    visionActive = nvg;
                }
            }
        }
        // 盘旋卡片只在当前载具自身可盘旋时出现；直升机三态卡片只给配置了自动总距的 RVP 旋翼机
        boolean loiterApplicable = RVP_ClientLoiterSupport.applicable(vehicle);
        boolean loitering = RVP_ClientLoiterState.isVehicleLoitering(vehicle.getId());
        RVP_RotaryFlightMode rotaryMode = vehicle instanceof RotaryWingVehicle
                && RVP_VehicleExtendedConfigManager.hasAutoCollectiveConfig(vehicle.getVehicleId())
                ? RVP_ClientRotaryFlightModeState.get(vehicle.getId()) : null;
        // K 键地图卡跟随当前武器：可呼叫火力时显示装订，炮兵地图弹种显示炮兵地图，否则战术地图。
        RVP_WeaponBase currentRvpWeapon = RVP_WeaponResolveHelper.currentPrimaryRvp(unit);
        boolean fireSupportBind = false;
        boolean artilleryMap = false;
        if (currentRvpWeapon != null) {
            var podData = currentRvpWeapon.getData().getTargetingPodData();
            fireSupportBind = podData != null && !podData.getFireSupportEntries().isEmpty();
            artilleryMap = currentRvpWeapon.getData().getMiscData().isArtilleryMap();
        }
        Action mapAction = RVP_VehicleActionHudModel.mapAction(fireSupportBind, artilleryMap);
        // 焦点锁定卡只在观瞄站带焦点锁定器且处于观瞄视角时出现；焦点锁住或已吸附载具时常亮
        boolean scopeView = operator != null && operator.viewType == LocalVehiclePlayer.ViewType.SCOPE;
        boolean focusLock = !manualTv && unit != null && unit.withFocusLocker() && scopeView;
        boolean focusLockActive = focusLock && !fcsDamaged && (unit.getFocusLockPos() != null
                || RVP_FocusLockSnapState.isSnapped(unit));
        List<Card> cards = RVP_VehicleActionHudModel.markFcsDamaged(
                RVP_VehicleActionHudModel.sortForDisplay(cards(state,
                        new WeaponPrompts(seekerKeyAction, seekerKeyActive, fireControlAction, fireControlActive,
                                quickLock, quickLockActive, gpsMark, gpsMarkActive, gpsModeAction, airburst, airburstActive,
                                visionAction, visionActive),
                        new FlightPrompts(loiterApplicable, loitering, rotaryMode), mapAction, focusLock, focusLockActive)),
                fcsDamaged, fcsDamaged && eoQuickLock);
        if (visionAction == Action.VISION_EODAS && !RVP_ClientInfraredSearch.hasActiveEodas(vehicle)) {
            cards = cards.stream().map(card -> card.action() == Action.VISION_EODAS
                    ? new Card(card.action(), Phase.DAMAGED, false, 0) : card).toList();
        }
        boolean opticalLock = RVP_ClientOpticalState.canDesignate();
        boolean opticalViewReady = RVP_ClientOpticalState.canOpenView(mc);
        boolean opticalView = opticalViewReady || optical && currentRvpWeapon.getData().getGuidanceData().allowsMissileView();
        if (opticalLock || opticalView) {
            cards = new ArrayList<>(cards);
            if (opticalLock) cards.add(new Card(Action.OPTICAL_LOCK,
                    RVP_ClientOpticalState.hasLock() ? Phase.ACTIVE : Phase.READY, true, 0));
            if (opticalView) cards.add(new Card(Action.HITL_VIEW,
                    opticalViewReady ? Phase.READY : Phase.DISABLED, opticalViewReady, 0));
        }
        // 和 RVP 雷达总开关使用同一整车部件列表。只枚举本机雷达，外部共享航迹不占开关位。
        List<Card> row = new ArrayList<>(cards);
        int radarNumber = 0;
        for (var part : vehicle.getPartUnits()) {
            if (part instanceof RadarUnit radar) {
                // 本体零耐久或 RVP 雷达模块失效都要显示损坏，关机状态不能覆盖损坏提示。
                boolean damaged = radar.isDestroyed() || !RVP_ClientBoneModuleState.isModuleActive(
                        vehicle.getId(), radar.getId(), BoneModuleType.RADAR);
                row.add(radarCard(++radarNumber, radar.isOn(), damaged));
            }
        }
        // 保留滤友军和 APS 的独立提示，所有追加卡片只需一次稳定排序。
        if (RVP_ClientRadarFriendlyFilter.isAvailable(vehicle)) {
            row.add(new Card(Action.RADAR_FRIENDLY_FILTER, RVP_ClientRadarFriendlyFilter.isEnabled()
                    ? Phase.ACTIVE : Phase.READY, true, 0));
        }
        if (RVP_ApsRuntimeManager.hasApsDevices(vehicle)) {
            row.add(new Card(Action.APS_TOGGLE, RVP_ClientApsPowerState.isEnabled(vehicle)
                    ? Phase.ACTIVE : Phase.READY, true, 0));
        }
        if (row.size() != cards.size()) cards = sortForDisplay(row);
        drawBoundRow(graphics, cards);
    }

    /** 两个镜头共用动作条的位置与键位换算。 */
    public static void drawOpticalObserverRow(GuiGraphics graphics) {
        drawBoundRow(graphics, List.of(new Card(Action.OPTICAL_EXIT, Phase.READY, true, 0)));
    }

    private static void drawBoundRow(GuiGraphics graphics, List<Card> cards) {
        String[] keys = new String[BINDINGS.length];
        boolean[] pressed = new boolean[BINDINGS.length];
        for (Card card : cards) {
            int index = card.action().ordinal();
            keys[index] = keyHint(BINDINGS[index]);
            pressed[index] = BINDINGS[index].isDown();
        }
        drawRow(graphics, cards, keys, pressed);
    }

    private static boolean supportsSeeker(WeaponUnit unit) {
        var weapon = RVP_WeaponResolveHelper.currentPrimary(unit);
        if (weapon instanceof RVP_WeaponBase rvp) {
            return rvp.withSeeker();
        }
        if (!(weapon instanceof VehicleMissile missile)
                || missile.getData().getGuidance() != VehicleMissileWeaponData.Guidance.HOMING) {
            return false;
        }
        return switch (missile.getData().getHomingMode()) {
            case INFRARED, SEMI_ACTIVE_RADAR, ACTIVE_RADAR -> true;
            default -> false;
        };
    }

    /** 组合键保留实际修饰键；鼠标绑定用 M1/M2 等短写，未绑定用 --。 */
    public static String keyHint(KeyMapping key) {
        if (key.isUnbound()) return "--";
        var bound = key.getKey();
        String name = bound.getType() == com.mojang.blaze3d.platform.InputConstants.Type.MOUSE
                ? "M" + (bound.getValue() + 1)
                : bound.getType() == com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM
                        && bound.getValue() == org.lwjgl.glfw.GLFW.GLFW_KEY_UP ? "↑" : bound.getDisplayName().getString();
        String modifier = switch (key.getKeyModifier().name()) {
            case "CONTROL" -> "Ctrl+"; case "SHIFT" -> "Shift+"; case "ALT" -> "Alt+"; default -> "";
        };
        return modifier + name;
    }

    /** 绘制完整动作行，参考单位先统一缩放，再绘制所有卡片和文字；不随 GUI scale 膨胀。 */
    public static void drawRow(GuiGraphics graphics, List<Card> cards, String[] keys, boolean[] pressed) {
        Layout layout = layout(graphics.guiWidth(), graphics.guiHeight(), cards.size());
        if (layout.scale() <= 0) return;
        var pose = graphics.pose(); pose.pushPose();
        pose.translate(layout.left(), layout.top(), 0); pose.scale(layout.scale(), layout.scale(), 1F);
        for (int i = 0; i < cards.size(); i++) {
            Card card = cards.get(i); pose.pushPose(); pose.translate(i * (CARD_WIDTH + GAP), 0, 0);
            drawCard(graphics, card, keys[card.action().ordinal()], pressed[card.action().ordinal()]);
            pose.popPose();
        }
        pose.popPose();
    }

    /** 人在回路与普通武器使用同一动作条、实际键位和分辨率换算。 */
    public static void drawHitlRow(GuiGraphics graphics, boolean designate, boolean airburst,
                                   boolean urgentDesignate, boolean nearby) {
        List<Card> cards = hitlCards(designate, RVP_ClientHitlState.canRedesignate(), airburst, nearby);
        String[] keys = new String[BINDINGS.length];
        boolean[] pressed = new boolean[BINDINGS.length];
        for (Card card : cards) {
            int i = card.action().ordinal();
            keys[i] = keyHint(BINDINGS[i]);
            pressed[i] = BINDINGS[i].isDown() || card.action() == Action.HITL_REDESIGNATE
                    && urgentDesignate && Minecraft.getInstance().level != null
                    && Minecraft.getInstance().level.getGameTime() / 5L % 2L == 0;
        }
        // 复用同一绘制入口，保证下沿、字号、按键区和图标尺寸完全一致。
        drawRow(graphics, cards, keys, pressed);
    }

    /** 参考画布上的单卡：部署完成换成无箭头/确认勾图标，冷却时压暗并显示红色秒数。 */
    private static void drawCard(GuiGraphics graphics, Card card, String key, boolean pressed) {
        boolean deployed = card.phase() == Phase.DEPLOYED;
        boolean active = card.phase() == Phase.ACTIVE;
        boolean damaged = card.phase() == Phase.DAMAGED || card.phase() == Phase.ALERT;
        boolean bright = card.enabled() || deployed || active;
        int border = damaged ? 0xC4FF4040
                : pressed && card.enabled() ? 0xFFE2C774
                : deployed ? 0xC477A68A : active ? 0xC400E5FF : 0xA0526068;
        graphics.fill(0, 0, CARD_WIDTH, CARD_HEIGHT,
                damaged ? 0xB33A1518 : active ? 0xB3122A30 : 0xB3172127);
        graphics.renderOutline(0, 0, CARD_WIDTH, CARD_HEIGHT, border);
        graphics.fill(1, 1, CARD_WIDTH - 1, 22, pressed && card.enabled() ? 0xDC5C563C : 0xD734424B);
        text(graphics, key, CARD_WIDTH / 2F, 3, 1.9F,
                damaged ? 0xFFFF6060 : card.enabled() ? 0xFFE0C66D : 0xFF727A80, CARD_WIDTH - 6);
        RenderSystem.enableBlend(); RenderSystem.defaultBlendFunc();
        graphics.setColor(damaged ? 1F : bright ? 1F : .38F,
                damaged ? .28F : bright ? 1F : .41F,
                damaged ? .28F : bright ? 1F : .43F, 1F);
        // 图标统一 62px；键名与标签所有卡片同一字号，不再对通道卡单独放大。
        float iconSize = 62F;
        var pose = graphics.pose(); pose.pushPose();
        pose.translate((CARD_WIDTH - iconSize) / 2F, 22F, 0);
        pose.scale(iconSize / 32F, iconSize / 32F, 1);
        if (card.action() == Action.ATV_MODELS) {
            graphics.renderOutline(3, 8, 22, 17, 0xFF8DAAAF);
            graphics.fill(6, 5, 29, 22, 0xFF1B3039);
            graphics.renderOutline(6, 5, 23, 17, 0xFFE6F7FB);
            graphics.fill(10, 9, 13, 12, 0xFFFFCD69);
            for (int i = 0; i < 16; i++)
                graphics.fill(10 + i, 13 + Math.min(Math.abs(i - 10), Math.abs(i - 4) + 2), 11 + i, 19, 0xFFBFE6EB);
            text(graphics, RVP_ClientAtv.synced() ? RVP_ClientAtv.keys().size() + "/" + RVP_ClientAtv.capacity() : "...",
                    16, 24, .82F, 0xFFFFFFFF, 31);
        } else graphics.blit(deployed ? DEPLOYED_TEXTURE : TEXTURES[card.action().ordinal()], 0, 0, 0, 0, 32, 32, 32, 32);
        pose.popPose(); graphics.setColor(1F, 1F, 1F, 1F);
        if (card.phase() == Phase.COOLING)
            text(graphics, card.cooldownSeconds() + "s", CARD_WIDTH / 2F, 49, 2F, 0xFFFF6060, CARD_WIDTH - 6);
        // 编号和状态均在同一张卡内，顶端按键沿用 keyHint 对改键及鼠标键的处理。
        String label = card.action() == Action.RADAR_TOGGLE
                ? Component.translatable("hud.ywzj_rvp.action.radar_toggle."
                        + (damaged ? "damaged" : active ? "on" : "off"), card.radarNumber()).getString()
                : actionLabel(deployed ? "deployed_auxiliary"
                : active && card.action() == Action.LOITER ? "loiter_active"
                : LABELS[card.action().ordinal()]);
        text(graphics, label, CARD_WIDTH / 2F, 84F, 2.1F,
                damaged ? 0xFFFF5050 : deployed ? 0xFFA2D5AF : active ? 0xFF7FF2FF
                        : bright ? 0xFFE4E8E8 : 0xFF7A8080, CARD_WIDTH - 4);
    }

    /** 语言包仍可提供译文，只有缺少本次新增动作键的译文时才显示内置短标签。 */
    private static String actionLabel(String id) {
        String key = "hud.ywzj_rvp.action." + id;
        boolean chinese = RVP_LangHelper.isChineseUi();
        String fallback = switch (id) {
            case "hitl_redesignate" -> chinese ? "重新锁定" : "Redesignate";
            case "hitl_exit" -> chinese ? "退出" : "Exit";
            case "hitl_detonate" -> chinese ? "空爆" : "Airburst";
            case "hitl_view" -> chinese ? "弹头视角" : "Missile view";
            case "optical_exit" -> chinese ? "退出视角" : "Exit view";
            case "atv_models" -> chinese ? "图像装订" : "Models";
            case "aps_toggle" -> "APS";
            case "optical_lock" -> chinese ? "锁定目标" : "Lock target";
            default -> null;
        };
        return Component.translatableWithFallback(key, fallback).getString();
    }

    /** 长按键名和标签在卡内缩放，保留完整文字。 */
    private static void text(GuiGraphics graphics, String value, float center, float y, float scale, int color, int maxWidth) {
        var font = Minecraft.getInstance().font;
        int textWidth = font.width(value);
        float fittedScale = Math.min(scale, (float) maxWidth / Math.max(1, textWidth));
        var pose = graphics.pose(); pose.pushPose(); pose.translate(center, y, 0); pose.scale(fittedScale, fittedScale, 1F);
        graphics.drawString(font, value, -textWidth / 2, 0, color, true); pose.popPose();
    }
}
