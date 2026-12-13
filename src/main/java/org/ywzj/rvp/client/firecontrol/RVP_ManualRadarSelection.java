package org.ywzj.rvp.client.firecontrol;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.client.state.RVP_ClientFcsState;
import org.ywzj.rvp.client.state.RVP_ClientProjectileRenderInterpolator;
import org.ywzj.rvp.client.state.RVP_FireControlStabilizerState;
import org.ywzj.rvp.client.state.RVP_IrSeekerTracker;
import org.ywzj.rvp.radar.RVP_ExternalRadarLinkHelper;
import org.ywzj.rvp.radar.RVP_RadarRoleHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import org.ywzj.rvp.weapon.core.RVP_WeaponSensorHelper;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 本地手动点选与正式锁定之间的过渡。只更新游戏模型方向，不写锁定状态。 */
public final class RVP_ManualRadarSelection {
    private RVP_ManualRadarSelection() {}

    static boolean pending(WeaponUnit unit) {
        return unit != null && RVP_WeaponLockStateTable.getPendingRadarLockEntityId(unit) != Integer.MIN_VALUE
                && RVP_RadarRoleHelper.isGroundRfStation(unit);
    }

    private static boolean enabled(WeaponUnit unit) {
        LocalVehiclePlayer local = LocalVehiclePlayer.instance;
        // 只接受本地当前座位，切换武器、关闭或损坏时交还手动控制。
        return local != null && local.vehicle == unit.getVehicle() && local.getWeaponUnit() == unit
                && RVP_WeaponSensorHelper.effectiveSensorType(unit) == WeaponUnitData.FireControlSensorType.RF
                && !RVP_ClientFcsState.isDestroyed(unit) && !RVP_IrSeekerTracker.isIrLockActive(unit)
                && RVP_FireControlStabilizerState.getMode(unit) != RVP_FireControlStabilizerState.Mode.OFF;
    }

    /** 测距提示仍可显示，但不能用原测距会话覆盖点选或正式锁定。 */
    static boolean takesPriority(WeaponUnit unit) {
        return RVP_RadarRoleHelper.isGroundRfStation(unit) && enabled(unit)
                && (pending(unit) || RVP_RadarMissileTrackHelper.resolveHardLockedTarget(unit) != null);
    }

    /** 本体第三人称在玩家刻末尾调用自由瞄准，正式锁定的更新推迟到该调用之后。 */
    @Nullable
    static Entity deferredTarget(WeaponUnit unit) {
        var local = LocalVehiclePlayer.instance;
        if (local == null || local.viewType == LocalVehiclePlayer.ViewType.SCOPE
                || !RVP_RadarRoleHelper.isGroundRfStation(unit)) {
            return null;
        }
        // 仅接续本车已确认的手动目标，不把站级自动标记升级为锁定。
        var radar = RVP_RadarRoleHelper.getLockedRadar(unit);
        if (radar == null || !radar.isOn() || !RVP_RadarRoleHelper.canLock(radar)) return null;
        var target = radar.getLockedEntity();
        return target != null && target.isAlive() && enabled(unit) ? target : null;
    }

    /** 只对本地操作者执行，在界面事件提前返回之前调用。 */
    public static void endTick() {
        var local = LocalVehiclePlayer.instance;
        if (local == null || local.vehicle == null) return;
        // 以当前操作站为准，不能用上台车或其他乘员的待定标记。
        WeaponUnit unit = local.getWeaponUnit();
        if (!pending(unit)) {
            var target = deferredTarget(unit);
            if (target != null) {
                // 复用既有客户端执行器和显示插值，不在这里重复计算或写入锁定。
                Vec3 pos = RVP_ClientProjectileRenderInterpolator.resolveRenderCenter(
                        target, 1.0F, target.getBoundingBox().getCenter());
                RVP_BallisticLeadFireControlExecutor.applyNow(unit, pos);
            }
            return;
        }
        if (!enabled(unit) || RVP_RadarRoleHelper.getPreferredLockRadar(unit) == null) {
            return;
        }
        int id = RVP_WeaponLockStateTable.getPendingRadarLockEntityId(unit);
        // 广播标记可先于本地实体更新，用当前同 ID 的新位置替换旧引用。
        for (var radar : unit.getRadarUnits()) {
            if (!radar.isOn()) continue;
            var contact = radar.getDetectedEntities().get(id);
            if (contact != null && RVP_RadarRoleHelper.entityMatches(contact.entity, id) && contact.entity.isAlive()) {
                unit.aim(contact.entity.getBoundingBox().getCenter());
                return;
            }
        }
        var entity = unit.getLockedEntity();
        if (RVP_RadarRoleHelper.entityMatches(entity, id) && entity.isAlive()) {
            // 正常加载的实体由本体更新，自动产生的其他目标不得代替点选。
            unit.aim(entity.getBoundingBox().getCenter());
            return;
        }
        var vehicle = unit.getVehicle();
        var grace = RVP_WeaponLockStateTable.getPendingRadarLockGrace(unit);
        if (grace == null || vehicle.level().getGameTime() >= grace.expireTick()) {
            return;
        }
        // 本体可能已清除站级实体。只读取同一标记的显示位置，不从位置构造锁定实体。
        var entry = RVP_ExternalRadarLinkHelper.getClientEntry(vehicle, vehicle.level().dimension().location(), id);
        Vec3 position = entry != null ? entry.position() : grace.lastPos();
        if (position != null) {
            unit.aim(position);
        }
    }
}
