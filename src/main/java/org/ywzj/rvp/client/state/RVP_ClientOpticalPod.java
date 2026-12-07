package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.ywzj.rvp.sight.RVP_ScopeOrigin;
import org.ywzj.rvp.vehicle.RVP_OpticalSightMath;
import org.ywzj.rvp.vehicle.RVP_OrdinaryOpticalSight;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 普通飞机吊舱的本地会话；本体仍提供挂点、实际机构角和目标角同步。 */
public final class RVP_ClientOpticalPod {
    /** 当前本地开镜会话，按武器站对象身份隔离座位、载具和世界。 */
    @Nullable private static Session session;

    private RVP_ClientOpticalPod() {}

    /** 一条视线的世界原点（格）及单位方向。 */
    public record Ray(
            /** 世界原点，单位为格。 */ Vec3 origin,
            /** 世界单位方向。 */ Vec3 direction) {}

    private record View(
            /** 此帧实际相机位置，单位为格。 */ Vec3 origin,
            /** 此帧震屏前完整画面姿态；可变四元数不会暴露给查询方。 */ Quaterniondc rotation) {}

    private static final class Session {
        /** 该会话所属武器站；其他站不能复用其请求或上一帧画面。 */
        private final WeaponUnit station;
        /** 手动请求的局部目标俯仰和偏航（度），提交时镜像到本体供原同步读取。 */
        @Nullable private Vec2 request;
        /** 最近一次震屏前的显示姿态，不作为实际机械角。 */
        @Nullable private View displayed;

        private Session(WeaponUnit station) { this.station = station; }
    }

    /** 结束开镜会话，释放上一个座位的请求与画面采样。 */
    static void clear() { session = null; }

    /** 使用已验收的过极点条件；普通炮塔、旋翼及不具备观瞄的武器站不进入本会话。 */
    private static boolean supports(WeaponUnit unit) {
        // 调用普通站能力门，俯仰范围内或无焦点能力的飞机继续走原路径。
        return unit != null && unit.getVehicle() instanceof FixedWingVehicle
                && RVP_OrdinaryOpticalSight.supports(unit) && unit.getOpticalSightType() != null
                && unit.getOpticalSightType() != WeaponUnitData.OpticalSightType.NONE;
    }

    /** 在逻辑刻检查宿主上下文，即使不渲染也会释放离座、切镜、卸载或弹上接管的会话。 */
    static void refresh() {
        // 调用当前会话检查，未开镜时不创建任何状态。
        current();
    }

    /** 由 RVP 会话续写手动请求；自动火控或机械补偿改写的宿主目标仍是合法外部输入。 */
    @Nullable
    static Vec2 turn(WeaponUnit unit, Quaterniondc view, double yawInput, double pitchInput) {
        // 调用同站会话校验，非接管站由原输入路线处理。
        Session active = forStation(unit);
        if (active == null) return null;
        var previous = active.request;
        float pitch = unit.getXAimRot();
        float yaw = unit.getYAimRot();
        if (previous == null || previous.x != pitch || previous.y != yaw) {
            // 只在宿主目标改变时接收新基准，保留首次取实际角、焦点交还和稳定器修正。
            previous = new Vec2(pitch, yaw);
        }
        // 调用既有连续鼠标解角；返回值由原武器站入口写入目标角，不直接推进机构。
        active.request = RVP_OrdinaryOpticalSight.turn(unit, view, previous, yawInput, pitchInput);
        return active.request;
    }

    /** 投递完整画面，包括焦点覆盖和解锁回交，但不包括震屏。 */
    static void capture(WeaponUnit unit, Vec3 origin, float pitch, float yaw, float roll) {
        // 调用会话资格及完整姿态换算，只记本地操作者的有效画面。
        Session active = forStation(unit);
        if (active == null || !RVP_FocusLockAim.isFinite(origin)
                || !Float.isFinite(pitch) || !Float.isFinite(yaw) || !Float.isFinite(roll)) return;
        active.displayed = new View(origin, RVP_OpticalSightMath.rotation(pitch, yaw, roll));
    }

    /** 实际机构的光轴；即使焦点相机独立观察，也不改变测距和光电选取使用的机械视线。 */
    @Nullable
    public static Ray actualRay(WeaponUnit unit, float partialTick) {
        // 调用同站会话检查与真实机构采样，不从本体欧拉角推测光轴。
        return forStation(unit) == null ? null : sampleActualRay(unit, partialTick);
    }

    @Nullable
    private static Ray sampleActualRay(WeaponUnit unit, float partialTick) {
        // 调用共用挂点和机构姿态采样，保留原服务端测距挂点语义。
        Vec3 origin = RVP_ScopeOrigin.position(unit, partialTick);
        Vec3 direction = RVP_OpticalSightMath.direction(RVP_ClientScopeTransition.actualRotation(unit, partialTick));
        // 调用坐标检查；失效采样不拦截原有读取路径。
        return RVP_FocusLockAim.isFinite(origin) && RVP_FocusLockAim.isFinite(direction) ? new Ray(origin, direction) : null;
    }

    /** 去除震屏的玩家观察射线；首帧还没有显示结果时使用实际机构。 */
    @Nullable
    static Ray displayRay(WeaponUnit unit, float partialTick) {
        // 调用同站会话检查，首帧不读取上一座位的相机缓存。
        Session active = forStation(unit);
        if (active == null) return null;
        return active.displayed == null ? sampleActualRay(unit, partialTick)
                : new Ray(active.displayed.origin(), RVP_OpticalSightMath.direction(active.displayed.rotation()));
    }

    /** 焦点输入使用同一份震屏前画面横轴。 */
    @Nullable
    static Quaterniond displayRotation(WeaponUnit unit, float partialTick) {
        // 调用同站会话检查与首帧机构姿态回退，已显示时复制姿态以隔离调用者修改。
        Session active = forStation(unit);
        if (active == null) return null;
        return active.displayed == null ? RVP_ClientScopeTransition.actualRotation(unit, partialTick)
                : new Quaterniond(active.displayed.rotation());
    }

    /** GPS 保留焦点语义：真实锁点保留视差补偿，方向锁不把兼容代理当成真实点。 */
    @Nullable
    static Ray gpsRay(WeaponUnit unit) {
        // 调用同站会话和焦点服务；回交和震屏不会改变 GPS 的锁点语义。
        if (forStation(unit) == null) return null;
        if (RVP_ClientFocusLock.focusTarget(unit) == null) return sampleActualRay(unit, 1);
        var view = displayRay(unit, 1);
        if (view == null) return null;
        Vec3 direction = RVP_ClientFocusLock.lockDirection(unit, view.origin());
        return direction == null ? null : new Ray(view.origin(), direction);
    }

    @Nullable
    private static Session forStation(WeaponUnit unit) {
        // 调用当前宿主检查；查询其他站不会接管或覆盖当前站的状态。
        Session active = current();
        return active != null && active.station == unit ? active : null;
    }

    @Nullable
    private static Session current() {
        var minecraft = Minecraft.getInstance();
        var local = LocalVehiclePlayer.instance;
        if (minecraft == null || minecraft.player == null || minecraft.level == null || local == null
                || local.viewType != LocalVehiclePlayer.ViewType.SCOPE
                || !minecraft.options.getCameraType().isFirstPerson() || minecraft.getCameraEntity() != minecraft.player
                || RVP_ClientHitlState.isActive() || minecraft.player.getVehicle() != local.vehicle) {
            clear();
            return null;
        }
        // 调用本体座位解析和已验收能力门，去掉任何机型或部件 ID 名单。
        WeaponUnit controlled = local.getWeaponUnit();
        if (!supports(controlled) || controlled.getVehicle() != local.vehicle
                || controlled.getVehicle().level() != minecraft.level || controlled.getOwner() != minecraft.player) {
            clear();
            return null;
        }
        if (session == null || session.station != controlled) session = new Session(controlled);
        return session;
    }
}
