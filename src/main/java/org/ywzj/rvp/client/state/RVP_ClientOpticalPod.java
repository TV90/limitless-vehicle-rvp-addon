package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.ywzj.rvp.config.RVP_VehicleExtendedConfigManager;
import org.ywzj.rvp.sight.RVP_ScopeOrigin;
import org.ywzj.rvp.vehicle.RVP_OpticalSightMath;
import org.ywzj.rvp.vehicle.RVP_OrdinaryOpticalSight;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 光电吊舱的本地会话；武器站仍提供挂点、机构角和角度同步。 */
public final class RVP_ClientOpticalPod {
    /** 当前本地开镜站；以对象身份隔离不同座位、载具与世界。 */
    private static WeaponUnit station;
    /** 本会话最近一次震屏前的显示姿态；不作为机构请求或实际角。 */
    private static View displayed;

    private RVP_ClientOpticalPod() {}

    /** 一条视线的世界原点（格）及单位方向。 */
    public record Ray(
            /** 世界原点，单位为格。 */ Vec3 origin,
            /** 世界单位方向。 */ Vec3 direction) {}

    private record View(
            /** 此帧实际相机位置，单位为格。 */ Vec3 origin,
            /** 此帧震屏前完整画面姿态；外部查询只取副本。 */ Quaterniondc rotation) {}

    /** 结束开镜会话，释放上一个座位的画面采样。 */
    static void clear() {
        station = null;
        displayed = null;
    }

    /** 投递完整画面，包括焦点覆盖和解锁回交，但不包括震屏。 */
    static void capture(WeaponUnit unit, Vec3 origin, float pitch, float yaw, float roll) {
        // 调用会话资格及完整姿态换算，只记本地试点站的有效画面。
        if (!active(unit) || !RVP_FocusLockAim.isFinite(origin)
                || !Float.isFinite(pitch) || !Float.isFinite(yaw) || !Float.isFinite(roll)) return;
        displayed = new View(origin, RVP_OpticalSightMath.rotation(pitch, yaw, roll));
    }

    /** 实际机构的光轴；即使焦点相机独立观察，也不改变测距和光电选取使用的机械视线。 */
    @Nullable
    public static Ray actualRay(WeaponUnit unit, float partialTick) {
        // 调用现有挂点与机构姿态采样，画面、测距与选取不再分别从本体欧拉角猜测方向。
        if (!active(unit)) return null;
        Vec3 origin = RVP_ScopeOrigin.position(unit, partialTick);
        Vec3 direction = RVP_OpticalSightMath.direction(RVP_ClientScopeTransition.actualRotation(unit, partialTick));
        // 调用坐标检查；失效采样不拦截原有读取路径。
        return RVP_FocusLockAim.isFinite(origin) && RVP_FocusLockAim.isFinite(direction) ? new Ray(origin, direction) : null;
    }

    /** 去除震屏的玩家观察射线；首帧还没有显示结果时使用实际机构。 */
    @Nullable
    static Ray displayRay(WeaponUnit unit, float partialTick) {
        if (!active(unit)) return null;
        // 调用实际光轴做首帧回退，不读取上一座位的本体相机缓存。
        return displayed == null ? actualRay(unit, partialTick)
                : new Ray(displayed.origin(), RVP_OpticalSightMath.direction(displayed.rotation()));
    }

    /** 焦点输入使用同一份震屏前画面横轴。 */
    @Nullable
    static Quaterniond displayRotation(WeaponUnit unit, float partialTick) {
        if (!active(unit)) return null;
        // 调用实际机构姿态供开镜首帧使用，已显示时复制会话姿态以隔离调用者修改。
        return displayed == null ? RVP_ClientScopeTransition.actualRotation(unit, partialTick)
                : new Quaterniond(displayed.rotation());
    }

    /** GPS 保留焦点语义：真实锁点保留视差补偿，方向锁不把兼容代理当成真实点。 */
    @Nullable
    static Ray gpsRay(WeaponUnit unit) {
        if (!active(unit)) return null;
        if (unit.getFocusLockPos() == null) return actualRay(unit, 1);
        // 调用显示位置及原有类型化焦点查询；回交和震屏不会改变 GPS 的锁点语义。
        var view = displayRay(unit, 1);
        if (view == null) return null;
        Vec3 direction = RVP_ClientFocusLock.lockDirection(unit, view.origin());
        return direction == null ? null : new Ray(view.origin(), direction);
    }

    /** 当前操作上下文是否已切到 RVP 试点；非试点调用者保持原有路径。 */
    public static boolean active(WeaponUnit unit) {
        var minecraft = Minecraft.getInstance();
        var local = LocalVehiclePlayer.instance;
        var player = minecraft.player;
        if (player == null || minecraft.level == null || local == null || local.viewType != LocalVehiclePlayer.ViewType.SCOPE
                || !minecraft.options.getCameraType().isFirstPerson() || minecraft.getCameraEntity() != player
                || RVP_ClientHitlState.isActive() || player.getVehicle() != local.vehicle) {
            clear();
            return false;
        }
        // 调用本体座位解析和现有能力门；其他站的查询不应清掉当前观瞄站。
        WeaponUnit controlled = local.getWeaponUnit();
        if (controlled != station) clear();
        if (unit == null || controlled != unit || unit.getVehicle() == null || unit.getVehicle() != local.vehicle
                || unit.getVehicle().level() != minecraft.level || unit.getOwner() != player
                || !RVP_OrdinaryOpticalSight.supports(unit)
                || unit.getId() == null || !RVP_VehicleExtendedConfigManager.getOpticalPodStations(unit.getVehicle().getVehicleId()).contains(unit.getId())) {
            if (unit == station) clear();
            return false;
        }
        station = unit;
        return true;
    }
}
