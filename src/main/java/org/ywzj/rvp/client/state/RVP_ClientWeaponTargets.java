package org.ywzj.rvp.client.state;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.entity.PartEntity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.client.compat.RVP_WorldMotion;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteVehicleVisualState;
import org.ywzj.rvp.guidance.RVP_IrLockHelper;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.util.RVP_AimPointResolver;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.seeker.ElectroOptical;
import org.ywzj.vehicle.vehicle.weapon.seeker.Infrared;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 客户端武器的统一候选与身份解析；显示代理仅作为服务器实体的本地表示。 */
public final class RVP_ClientWeaponTargets {
    private RVP_ClientWeaponTargets() {}

    /** 合并世界实体与远距代理；同 ID 优先真实实体，不能把同一辆车当成两个目标。 */
    public static List<Entity> entities(ClientLevel level) {
        Map<Integer, Entity> targets = new LinkedHashMap<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity.isAlive()) {
                targets.put(entity.getId(), entity);
            }
        }
        // 调用服务端授权的代理候选入口，与渲染器的绘制数量限制解耦。
        for (AbstractVehicle proxy : RVP_ClientRemoteVehicleVisualState.targetEntities(level)) {
            targets.putIfAbsent(proxy.getId(), proxy);
        }
        return List.copyOf(targets.values());
    }

    /** 搜索、驻留计时、保锁和 HUD 都按同一个服务端 ID 完成近远交接。 */
    @Nullable
    public static Entity resolve(ClientLevel level, int entityId) {
        Entity real = level.getEntity(entityId);
        if (real != null && real.isAlive()) {
            return real;
        }
        // 调用远距状态表；已撤权或过期的代理不能通过旧锁继续存活。
        return RVP_ClientRemoteVehicleVisualState.resolveTarget(level, entityId);
    }

    /** RVP 红外按武器自己的距离、角度、高度和遮挡门搜索，消除本体固定 512 格候选截断。 */
    @Nullable
    public static Entity findInfraredTarget(WeaponUnit unit, float searchHalfAngle) {
        // 调用包装解包入口，兼容多弹种与子武器站。
        var weapon = RVP_WeaponResolveHelper.currentPrimaryRvp(unit);
        if (weapon == null) {
            // 调用本体搜索，保留非 RVP 武器原有行为。
            return Infrared.findTarget(unit, searchHalfAngle);
        }
        return findInfraredTarget(unit, weapon.getData(), searchHalfAngle);
    }

    /** 驻留搜索传入已解包的弹种，避免从发射挂点的武器列表重新取到另一种弹。 */
    @Nullable
    static Entity findInfraredTarget(WeaponUnit unit, RVP_WeaponData data, float searchHalfAngle) {
        if (!(unit.getVehicle().level() instanceof ClientLevel level)) {
            return null;
        }
        Vec3 origin = unit.worldPivotPosition();
        // 调用共享搜索轴，以便候选初筛和服务器校验都能跟随参考站转动。
        Vec3 direction = RVP_IrLockHelper.resolveIrAcquireDir(unit, data);
        Entity best = null;
        double bestAngle = Double.POSITIVE_INFINITY;
        // 调用合并候选入口；逐个校验后再排序，避免最近的无效目标挡住有效目标。
        for (Entity entity : entities(level)) {
            if (data.getGuidanceData().getGuidanceType()
                    == org.ywzj.rvp.guidance.RVP_EnumGuidanceType.AIR
                    && !org.ywzj.rvp.guidance.runtime.RVP_AirSeekerPolicy.isAirInfraredCandidate(entity)) continue;
            // 调用弹体信号尺寸，保留原 InfraredSignatureMixin 对小型可探测弹药的放行规则。
            double infraredSize = entity instanceof RVP_BaseBullet bullet && bullet.getSignatureSize() > 0f
                    ? bullet.getSignatureSize() : entity.getBoundingBox().getSize();
            if (entity.getId() == unit.getVehicle().getId() || entity.getVehicle() != null
                    || entity instanceof PartEntity<?> || entity.isSpectator()
                    || entity instanceof AbstractVehicle vehicle && vehicle.isDestroyed()
                    || infraredSize < 1) {
                continue;
            }
            // 调用统一瞄准点与本体夹角算法，候选排序和锁定验证使用同一车体位置。
            Vec3 offset = RVP_AimPointResolver.resolveLargestObbCenter(entity).subtract(origin);
            double angle = Math.toDegrees(VectorUtil.angleBetween(offset, direction));
            if (angle <= searchHalfAngle && angle < bestAngle
                    && RVP_IrLockHelper.isTargetWithinAcquireLimits(unit, entity, data)) {
                best = entity;
                bestAngle = angle;
            }
        }
        return best;
    }

    /** 在已有火控 Tick 尾部刷新引用；同 ID 交接不重置红外驻留或重新授权。 */
    public static void refreshStationLock(WeaponUnit station) {
        // 调用根站归一入口；雷达锁仍由自身探测表维护，不能绕过雷达发现规则。
        WeaponUnit root = station.getRootParentWeaponUnit();
        if (root == null || root.getFireControlSensorType() == WeaponUnitData.FireControlSensorType.RF
                || !(root.getVehicle().level() instanceof ClientLevel level)
                || !(root.getLockedEntity() instanceof AbstractVehicle locked)) {
            return;
        }
        Entity current = resolve(level, locked.getId());
        if (current != locked && (current != null || locked.remote)) {
            // 调用本体锁定同步，只在表示对象改变或代理撤权时写入。
            root.setLockedEntity(current);
        }
    }

    /** 给既有 R 键入口补充远距光电命中；再次按键解锁仍交给本体。 */
    public static boolean tryManualRemoteLock(WeaponUnit station) {
        if (!(station.getVehicle().level() instanceof ClientLevel level) || station.getLockedEntity() != null
                || station.getMainRadarUnit() != null && station.getMainRadarUnit().getLockedEntity() != null) {
            return false;
        }
        // 调用飞机吊舱实际光轴，保持光电选取与本体机构视线同义，不读取焦点画面或震屏。
        var podRay = RVP_ClientOpticalPod.actualRay(station, 1);
        Vec3 start;
        Vec3 direction;
        if (podRay != null) {
            start = podRay.origin();
            direction = podRay.direction();
        } else {
            Vec3 lookAt;
            var view = LocalVehiclePlayer.instance.viewType;
            // 调用本体取点保留其他部件的原光电行为。
            if (view == LocalVehiclePlayer.ViewType.SCOPE) {
                lookAt = LocalVehiclePlayer.instance.scopeAimPos();
            } else if (view == LocalVehiclePlayer.ViewType.THIRD_PERSON || view == LocalVehiclePlayer.ViewType.OPERATOR) {
                lookAt = LocalVehiclePlayer.instance.freeAimPos();
            } else {
                return false;
            }
            // 调用本体光瞄挂点作为原光电分支的搜索原点。
            start = station.worldOpticalSightPosition(1f);
            direction = lookAt.subtract(start).normalize();
        }
        // 光电沿用现有 512 格最大范围；画面视距调为 2 区块不能截断实体选择射线。
        Vec3 end = start.add(direction.scale(RVP_ClientHmdState.EO_HMD_MAX_RANGE));
        EntityHitResult closest = VectorUtil.hitEntity(station.getVehicle(), start, end);
        double nearest = closest == null ? Double.POSITIVE_INFINITY : start.distanceToSqr(closest.getLocation());
        Vec3 hitPoint = closest == null ? null : closest.getLocation();
        AbstractVehicle target = null;
        for (AbstractVehicle proxy : RVP_ClientRemoteVehicleVisualState.targetEntities(level)) {
            if (proxy.getId() == station.getVehicle().getId() || level.getEntity(proxy.getId()) != null) {
                continue;
            }
            // 调用真实受击 OBB 射线，车体空洞不能因为代理的外包围盒而被误选。
            var boxes = org.ywzj.rvp.util.RVP_NamedVehicleObbs.collect(proxy);
            var hit = org.ywzj.rvp.util.RVP_NamedVehicleObbs.raycast(boxes, start, end);
            if (hit != null && hit.distanceSquared() < nearest) {
                nearest = hit.distanceSquared();
                hitPoint = hit.point();
                target = proxy;
            }
        }
        Vec3 terrain = hitPoint == null ? null : RVP_WorldMotion.terrainHit(start, hitPoint);
        if (terrain != null && terrain.distanceToSqr(hitPoint) > 0.35 * 0.35) {
            // 本体回退会重新选中山后的已配对实体。无本地候选时仍交给本体切换焦点。
            if (closest == null) return false;
            if (station.withFocusLocker() && LocalVehiclePlayer.instance.viewType == LocalVehiclePlayer.ViewType.SCOPE) {
                station.setFocusLockPos(station.getFocusLockPos() == null ? terrain : null);
                RVP_ClientFocusLock.onFocusLockChanged(station);
            }
            return true;
        }
        if (target == null) {
            return false;
        }
        // 调用本体光电视线检查，并限制在最近不透光地形之前，不绕过烟幕等视觉遮挡。
        var block = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, station.getVehicle()));
        if (block.getType() != HitResult.Type.MISS && start.distanceToSqr(block.getLocation()) < nearest
                || ElectroOptical.checkTarget(station, target) == null) {
            return false;
        }
        // 调用武器解析和开机入口；开机会清旧锁，因此必须先开机再写入新目标。
        if (RVP_WeaponResolveHelper.currentPrimaryRvp(station) != null && !station.isSeekerOn()) {
            station.toggleSeeker(true);
        }
        station.setFocusLockPos(null);
        station.setLockedEntity(target);
        return true;
    }
}
