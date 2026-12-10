package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.firecontrol.RVP_ManualSightInput;
import org.ywzj.rvp.vehicle.RVP_OpticalSightMath;
import org.ywzj.rvp.vehicle.RVP_OrdinaryOpticalSight;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.control.InputHandler;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 普通观瞄的预瞄、相机和鼠标交接。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_ClientScopeTransition {
    /** 同一帧的第三人称相机位置与姿态，切镜时使用一次。 */
    private static ThirdPersonFrame thirdPersonFrame;
    /** 首次手动接管前的有符号两轴输入。 */
    private static final MouseAccumulator MOUSE = new MouseAccumulator();
    /** 累计输入所属武器站，换座时不继承旧站的鼠标位移。 */
    private static WeaponUnit mouseStation;
    /** 累计位移交给本体时跳过鼠标桥的再次分流。 */
    private static boolean forwardingMouse;
    /** 普通站两帧实际相机，输入和显示共用同一连续横轴。 */
    private static final RVP_OrdinarySightView VIEW = new RVP_OrdinarySightView();

    private RVP_ClientScopeTransition() {}

    /** 在相机角度调完后记录画面，避免拿逻辑刻角度和渲染位置拼射线。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalVehiclePlayer local = LocalVehiclePlayer.instance;
        if (local.viewType != LocalVehiclePlayer.ViewType.THIRD_PERSON
                || event.getCamera() != minecraft.gameRenderer.getMainCamera()) {
            return;
        }
        // 调用普通站资格校验，避免用刚离开的座位或其他相机的画面取点。
        WeaponUnit station = ordinaryStation(minecraft, local);
        thirdPersonFrame = station == null ? null : new ThirdPersonFrame(station, event.getCamera().getPosition(),
                event.getPitch(), event.getYaw(), event.getRoll());
    }

    /** 本体写入观瞄模式之前，交接第三人称目标并初始化观瞄首帧。 */
    public static void beforeViewChange(boolean toScope) {
        ThirdPersonFrame frame = thirdPersonFrame;
        thirdPersonFrame = null;
        clearMouse();
        VIEW.clear();
        // 调用飞机吊舱会话清理；切镜或断线后不能继续读上一帧光轴。
        RVP_ClientOpticalPod.clear();
        if (!toScope) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        LocalVehiclePlayer local = LocalVehiclePlayer.instance;
        // 调用普通站资格校验，尚未渲染第三人称画面时也能初始化首帧相机。
        WeaponUnit station = ordinaryStation(minecraft, local);
        if (station == null) {
            return;
        }
        // 调用单次预瞄交接更新目标，再用实际机械角初始化相机。
        applyThirdPersonAim(minecraft, local, station, frame);
        initializeCamera(local, station);
    }

    /** 使用同站的最后一帧第三人称预瞄，保留本体自由视角和回正期间的控制规则。 */
    private static void applyThirdPersonAim(Minecraft minecraft, LocalVehiclePlayer local, WeaponUnit station,
                                            @Nullable ThirdPersonFrame frame) {
        if (local.viewType != LocalVehiclePlayer.ViewType.THIRD_PERSON || frame == null || frame.station() != station
                || ((InputHandler.freeCamera || local.playerLerpSteps > 0) && !(local.vehicle instanceof RotaryWingVehicle))) {
            return;
        }
        // 调用同一帧的准星方向解算，保留第三人称主准星相对屏幕中心的偏角。
        Vec3 direction = thirdPersonAimDirection(frame.pitch(), frame.yaw(), frame.roll());
        // 调用本体视距与命中查询，沿用第三人称预瞄的实体、方块和视距终点规则。
        Vec3 end = frame.origin().add(direction.scale(LocalVehiclePlayer.renderDistance()));
        Vec3 target = VectorUtil.hitPosition(minecraft.player, frame.origin(), end);
        // 调用本体单次瞄准，将位置换成目标角，机械转速和同步仍由武器站处理。
        station.aim(target);
    }

    /** 让切镜首帧与后续刻使用相同的实际武器站朝向。 */
    static void initializeCamera(LocalVehiclePlayer local, WeaponUnit station) {
        // 调用本体观瞄刻更新使用的相机方法，沿实际机械姿态初始化三轴。
        local.cameraAimWith(station);
        // 调用普通站完整相机交接，首帧也不能接受本体极点处翻转的横滚。
        if (RVP_OrdinaryOpticalSight.supports(station)) VIEW.update(local, station);
        local.cameraAimRotXO = local.cameraAimRotX;
        local.cameraAimRotYO = local.cameraAimRotY;
        local.cameraAimRotZO = local.cameraAimRotZ;
    }

    /** 累积开镜后的首次有效输入，达到门槛时一次交给本体完成手动接管。 */
    public static boolean tryHandleTurn(double yawInput, double pitchInput) {
        LocalVehiclePlayer local = LocalVehiclePlayer.instance;
        if (local.viewType != LocalVehiclePlayer.ViewType.SCOPE) {
            clearMouse();
            return false;
        }
        if (yawInput == 0.0 && pitchInput == 0.0) {
            return false;
        }
        // 调用普通站资格和自动火控检查，只累计可交给玩家手动控制的输入。
        WeaponUnit station = ordinaryStation(Minecraft.getInstance(), local);
        if (station == null || RVP_ManualSightInput.suppressed(station)) {
            clearMouse();
            return false;
        }
        if (local.mouseTurnedAfterScope) {
            clearMouse();
            // 调用普通过极点输入；其余站继续交还本体原有鼠标路径。
            return turnOrdinary(local, station, yawInput, pitchInput, Minecraft.getInstance().getFrameTime());
        }
        if (mouseStation != station) {
            MOUSE.clear();
            mouseStation = station;
        }
        MouseDelta turn = MOUSE.add(yawInput, pitchInput);
        if (turn == null) {
            return true;
        }
        clearMouse();
        // 调用同一画面轴入口处理首次累计输入，保留 0.5 接管门槛。
        if (turnOrdinary(local, station, turn.yaw(), turn.pitch(), Minecraft.getInstance().getFrameTime())) return true;
        forwardingMouse = true;
        try {
            // 调用本体接管，目标从实际角起步，沿用原有灵敏度、限位与半自动微调。
            return local.handlePlayerTurn(turn.yaw(), turn.pitch());
        } finally {
            forwardingMouse = false;
        }
    }

    /** 普通过极点站只改机械目标；焦点锁定仍由焦点输入入口处理。 */
    static boolean turnOrdinary(LocalVehiclePlayer local, WeaponUnit station, double yaw, double pitch, float partial) {
        // 调用共享资格判断，范围内普通站保持本体控制方式。
        if (!RVP_OrdinaryOpticalSight.supports(station)) return false;
        if (!Double.isFinite(yaw) || !Double.isFinite(pitch) || yaw == 0 && pitch == 0) return true;
        if (!local.mouseTurnedAfterScope) {
            station.setXAimRot(station.getXRot());
            station.setYAimRot(station.getYRot());
        }
        // 调用显示共用的实际插值姿态，首次开镜也不读取本体已翻转的三轴。
        var view = VIEW.rotation(station, partial);
        // 调用飞机会话续写手动请求；其他普通过极点站继续用原路径。
        var target = RVP_ClientOpticalPod.turn(station, view, yaw, pitch);
        if (target == null) target = RVP_OrdinaryOpticalSight.turn(station, view, yaw, pitch);
        // 调用既有微调记录后再写入，半自动模式仍保存同一机械偏置。
        RVP_ManualSightInput.recordPitch(station, target.x, true);
        RVP_ManualSightInput.recordYaw(station, target.y, true);
        station.setXAimRot(target.x);
        station.setYAimRot(target.y);
        station.updateWorldAimVec();
        // 调用双精度请求锁存，保留鼠标输入后、下一机构刻前发生的机体转向补偿精度。
        RVP_OrdinaryOpticalSight.rememberRequest(station);
        local.mouseTurnedAfterScope = true;
        local.playerLerpSteps = 0;
        return true;
    }

    /** 累计位移的转发调用直接交给本体，避免再次消费或重复记录。 */
    public static boolean isForwardingMouse() {
        return forwardingMouse;
    }

    /** 离开普通手动观瞄时，丢弃还未达到接管门槛的位移。 */
    public static void clearMouse() {
        mouseStation = null;
        MOUSE.clear();
    }

    /** 断开连接时释放上一世界的武器站与渲染记录。 */
    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        thirdPersonFrame = null;
        clearMouse();
        VIEW.clear();
        // 调用飞机吊舱会话清理；切镜或断线后不能继续读上一帧光轴。
        RVP_ClientOpticalPod.clear();
    }

    /** 在本体逻辑相机及方向机约束更新之后同步普通站；焦点请求和原机械字段不变。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        // 调用会话刷新，未渲染时也释放换座、退镜或弹上接管前的请求和画面。
        RVP_ClientOpticalPod.refresh();
        var minecraft = Minecraft.getInstance();
        var local = LocalVehiclePlayer.instance;
        WeaponUnit station = sightStation(minecraft, local);
        if (local.viewType != LocalVehiclePlayer.ViewType.SCOPE || !RVP_OrdinaryOpticalSight.supports(station)) {
            VIEW.clear();
            return;
        }
        // 调用相机修正，原有焦点相机仍在渲染事件中随后覆盖基础画面。
        VIEW.update(local, station);
    }

    /** 先修正本地普通观瞄基础画面；菜单不关闭相机，焦点与震屏仍随后覆盖。 */
    static void applyOrdinaryCamera(ViewportEvent.ComputeCameraAngles event) {
        var minecraft = Minecraft.getInstance();
        var local = LocalVehiclePlayer.instance;
        // 调用不含菜单门的座位检查，仍拒绝其他操作员、世界、载具和事件相机。
        WeaponUnit station = sightStation(minecraft, local);
        if (minecraft.level == null || local.viewType != LocalVehiclePlayer.ViewType.SCOPE
                || !RVP_OrdinaryOpticalSight.supports(station) || station.getVehicle() != local.vehicle
                || station.getVehicle().level() != minecraft.level || station.getOwner() != minecraft.player
                || event.getCamera().getEntity() != minecraft.player) return;
        VIEW.apply(station, event);
    }

    /** 以同一固定基座参考采样实际光轴，供鼠标、渲染和飞机吊舱会话共用。 */
    static org.joml.Quaterniond actualRotation(WeaponUnit station, float partialTick) {
        // 调用普通相机的姿态采样，保留已验收的动态基座补偿。
        return VIEW.rotation(station, partialTick);
    }

    /** 在渲染相机的竖直平面内扣除本体观察偏角，得到鼠标主准星射线。 */
    static Vec3 thirdPersonAimDirection(float pitch, float yaw, float roll) {
        // 调用现有相机姿态换算，将准星的向上偏角施加在画面坐标中。
        var rotation = RVP_OpticalSightMath.rotation(pitch, yaw, roll)
                .rotateX(Math.toRadians(-LocalVehiclePlayer.CAMERA_UPWARD_ANGLE));
        // 调用现有前向计算，返回用于本体射线的世界方向。
        return RVP_OpticalSightMath.direction(rotation);
    }

    /** 当前本地普通武器站；焦点锁定和弹上镜头有自己的控制入口。 */
    @Nullable
    private static WeaponUnit ordinaryStation(Minecraft minecraft, LocalVehiclePlayer local) {
        // 调用共用座位检查，输入和预瞄仍排除已经锁定的焦点。
        WeaponUnit station = sightStation(minecraft, local);
        return minecraft.screen != null || station == null || station.getFocusLockPos() != null ? null : station;
    }

    @Nullable
    private static WeaponUnit sightStation(Minecraft minecraft, LocalVehiclePlayer local) {
        // 调用弹上画面状态，母车相机停用期间不读取预瞄或更改武器站。
        if (minecraft.player == null || minecraft.getCameraEntity() != minecraft.player
                || local.vehicle == null || minecraft.player.getVehicle() != local.vehicle
                || !minecraft.options.getCameraType().isFirstPerson() || RVP_ClientHitlState.isActive()) {
            return null;
        }
        // 调用本体操作者解析，确认是本地玩家实际控制的座位。
        WeaponUnit station = local.getWeaponUnit();
        // 调用本体观瞄类型查询；焦点仅由输入入口排除，基础相机仍沿实际机构更新。
        return station == null || station.getOpticalSightType() == WeaponUnitData.OpticalSightType.NONE
                ? null : station;
    }

    private record ThirdPersonFrame(
            /** 拍摄时的武器站，用对象身份隔离换座和换车。 */ WeaponUnit station,
            /** 相机实际世界位置，含第三人称后移和碰撞修正。 */ Vec3 origin,
            /** 相机俯仰角，单位度。 */ float pitch,
            /** 相机偏航角，单位度。 */ float yaw,
            /** 相机横滚角，单位度。 */ float roll) {}

    record MouseDelta(
            /** 累计横移，单位为本体接收的鼠标输入量。 */ double yaw,
            /** 累计纵移，单位为本体接收的鼠标输入量。 */ double pitch) {}

    static final class MouseAccumulator {
        /** 沿用本体的单轴接管门槛，单位为本体接收的鼠标输入量。 */
        private static final double TAKEOVER_THRESHOLD = 0.5;
        /** 沿偏航轴累计的带符号鼠标位移。 */
        private double yaw;
        /** 沿俯仰轴累计的带符号鼠标位移。 */
        private double pitch;

        /** 小位移相加，反向位移抵消，任一轴达到门槛就返回两轴累计值。 */
        @Nullable
        MouseDelta add(double yawInput, double pitchInput) {
            if (!Double.isFinite(yawInput) || !Double.isFinite(pitchInput)) {
                return null;
            }
            yaw += yawInput;
            pitch += pitchInput;
            return Math.max(Math.abs(yaw), Math.abs(pitch)) >= TAKEOVER_THRESHOLD ? new MouseDelta(yaw, pitch) : null;
        }

        /** 清除旧视角、旧座位或已经完成接管的累计值。 */
        void clear() {
            yaw = 0.0;
            pitch = 0.0;
        }
    }
}
