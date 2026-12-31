package org.ywzj.rvp.weapon.laser;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.rvp.physics.RVP_PhysicsOnlyCollisionHelper;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

import java.util.List;

public final class RVP_LaserRangefinder {
    public record Measurement(Vec3 point, @Nullable AbstractVehicle targetVehicle) {}

    private RVP_LaserRangefinder() {}

    /** 两个开关同时存在时优先使用无源测距。服务端也按武器站判定。 */
    public static boolean isCoincidence(@Nullable WeaponUnit station) {
        return station != null && station.getData() instanceof WeaponUnitDataExt ext
                && ext.ywzj_rvp$usesCoincidenceRangefinder();
    }

    @Nullable
    public static AbstractVehicleWeapon<?> selectedWeapon(@Nullable WeaponUnit station) {
        if (station == null || !(station.getData() instanceof WeaponUnitDataExt ext)
                || !(ext.ywzj_rvp$usesLaserRangefinder() || ext.ywzj_rvp$usesCoincidenceRangefinder())) {
            return null;
        }
        AbstractVehicleWeapon<?> weapon = RVP_WeaponResolveHelper.currentPrimary(station);
        return weapon != null && weapon.getData() instanceof RVP_WeaponData data
                && data.getWeaponKind() == RVP_EnumWeaponKind.MACHINEGUN ? weapon : null;
    }

    /** 同一激光观瞄下，子炮明确启用激光、继承主炮瞄准且结构挂在主炮俯仰组时，才按相对角装表。 */
    public static boolean isRangedSecondary(WeaponUnit child) {
        if (!child.isParentWeaponUnitAim() || !(child.getData() instanceof WeaponUnitDataExt ext)
                || !ext.ywzj_rvp$usesLaserRangefinder()) return false;
        WeaponUnit parent = child.getParentWeaponUnit();
        return parent != null && parent.getData() instanceof WeaponUnitDataExt root
                && root.ywzj_rvp$usesLaserRangefinder() && child.getData().getRawStructureGroup() != null
                && parent.getData().getRawXTurnGroup() != null
                && child.getData().getRawStructureGroup().parent == parent.getData().getRawXTurnGroup();
    }

    @Nullable
    public static Measurement measure(Level level, AbstractVehicle vehicle, LivingEntity operator,
                                      Vec3 origin, Vec3 direction, double maxRange) {
        if (!Double.isFinite(maxRange) || maxRange <= 0 || !level.hasChunkAt(BlockPos.containing(origin))) {
            return null;
        }
        Vec3 end = origin.add(direction.scale(maxRange));
        // 裁在第一个未加载区块前，既不把未知地形当成无遮挡，也不为测距加载区块。
        BlockPos unloaded = BlockGetter.traverseBlocks(origin, end, level,
                (world, pos) -> world.hasChunkAt(pos) ? null : pos.immutable(), world -> null);
        if (unloaded != null) {
            Vec3 border = new AABB(unloaded).clip(origin, end).orElse(origin);
            maxRange = Math.max(0, origin.distanceTo(border) - 1.0E-3);
        }
        return trace(vehicle, operator, origin, direction, maxRange, null, List.of());
    }

    /** 仅在客户端有当前地图的远景时调用。地形补测不会产生实体命中或激光告警。 */
    @Nullable
    public static Measurement measureWithTerrain(AbstractVehicle vehicle, LivingEntity operator,
                                                  Vec3 origin, Vec3 direction, double range, @Nullable Vec3 terrain) {
        return measureWithTerrain(vehicle, operator, origin, direction, range, terrain, List.of());
    }

    @Nullable
    public static Measurement measureWithTerrain(AbstractVehicle vehicle, LivingEntity operator,
                                                  Vec3 origin, Vec3 direction, double range, @Nullable Vec3 terrain,
                                                  List<AbstractVehicle> remoteTargets) {
        // 继续走原生光束的碰撞过滤，让更近的真实墙体、载具及烟幕优先。
        return trace(vehicle, operator, origin, direction,
                terrain == null ? range : Math.min(range, origin.distanceTo(terrain)), terrain, remoteTargets);
    }

    @Nullable
    private static Measurement trace(AbstractVehicle vehicle, LivingEntity operator, Vec3 origin, Vec3 direction,
                                     double maxRange, @Nullable Vec3 terrain, List<AbstractVehicle> remoteTargets) {
        RVP_LaserBeam beam = RVP_LaserRaycast.computeBeam(vehicle.level(), vehicle, operator,
                origin, direction, (float) maxRange, 0, remoteTargets);
        if (beam.smokeBlocked()) return null;
        if (!beam.hitSomething()) return terrain == null ? null : new Measurement(terrain, null);
        if (beam.hitEntity() instanceof AbstractVehicle target) {
            if (beam.vehicleHit() != null) {
                return new Measurement(beam.vehicleHit().box().center(), target);
            }
            // 普通 LV 载具沿用原射线筛过纯物理盒的查询，取得同一个 OBB 的中心。
            var hit = RVP_PhysicsOnlyCollisionHelper.closestNonPhysicsOnlyHit(
                    target, origin, beam.impactPoint().add(direction.scale(0.01)));
            return new Measurement(hit == null ? beam.impactPoint() : new Vec3(hit.obb().center()), target);
        }
        return new Measurement(beam.impactPoint(), null);
    }
}
