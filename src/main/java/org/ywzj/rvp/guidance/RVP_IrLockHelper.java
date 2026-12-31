package org.ywzj.rvp.guidance;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.entity.PartEntity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.countermeasure.RVP_DecoyEntity;
import org.ywzj.rvp.guidance.runtime.RVP_AirSeekerPolicy;
import org.ywzj.rvp.weapon.data.RVP_GuidanceDataIR;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.data.RVP_Range;
import org.ywzj.vehicle.api.entity.SightObstruction;
import org.ywzj.vehicle.api.entity.TargetObstruction;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

public final class RVP_IrLockHelper {

    private RVP_IrLockHelper() {}

    public static float halfAngleFromFull(float fullAngleDeg) {
        return Math.max(0.5f, Math.max(0f, fullAngleDeg) * 0.5f);
    }

    /** 发射前可使用红外候选/驻留通道的武器；AIR 仍另有雷达硬锁授权，不改变纯 IR 的严格发射门。 */
    public static boolean supportsInfraredLaunchSearch(@Nullable RVP_WeaponData data) {
        return isIrLaunchWeapon(data) || data != null
                && data.getGuidanceData().getGuidanceType() == RVP_EnumGuidanceType.AIR;
    }

    public static boolean isIrLaunchWeapon(@Nullable RVP_WeaponData data) {
        // 这里只判断发射前主IR，SACLOS/GPS等携带末IR不能走驻留授权或HMD开机通道。
        return data != null && data.getGuidanceData().getGuidanceType() == RVP_EnumGuidanceType.IR;
    }

    /**
     * [RVP] 2026-11-01 轮廓伺服：搜索放宽余量。Infrared.findTarget 按中心点排序与截断，
     * 中心点出锥但轮廓在锥内的目标需要更宽的搜索锥才能进入轮廓过滤。
     */
    public static final float ACQUIRE_OUTLINE_SEARCH_MARGIN_DEG = 6.0f;

    public static boolean isTargetWithinAcquireLimits(WeaponUnit weaponUnit, Entity target, RVP_WeaponData data) {
        return isTargetWithinAcquireLimits(weaponUnit, target, data, 0f);
    }

    public static boolean isTargetWithinAcquireLimits(WeaponUnit weaponUnit, Entity target, RVP_WeaponData data, float extraAngleMargin) {
        if (!allowsLaunchTarget(weaponUnit, target, data)) return false;
        RVP_GuidanceLaunchConfig launch = RVP_GuidanceModelResolver.resolveLaunch(data);
        return isTargetWithinRangedLimits(
                weaponUnit, target, resolveIrAcquireDir(weaponUnit, data),
                launch.maxLockHalfAngle() + Math.max(0f, extraAngleMargin),
                launch.targetDistanceRange(), launch.altitudeRange(), true);
    }

    public static boolean isTargetWithinHoldLimits(WeaponUnit weaponUnit, Entity target, RVP_WeaponData data) {
        if (!allowsLaunchTarget(weaponUnit, target, data)) return false;
        RVP_GuidanceLaunchConfig launch = RVP_GuidanceModelResolver.resolveLaunch(data);
        return isTargetWithinRangedLimits(
                weaponUnit, target, resolveIrAcquireDir(weaponUnit, data),
                launch.maxOffAxisLockAngle(), launch.targetDistanceRange(), launch.altitudeRange(), false);
    }

    /**
     * Checks the persistent part of an IR lock without applying the off-axis gate.
     * HMD code applies its own grace period to the angular gate, but must never let
     * that grace period extend range, altitude, or line-of-sight validity.
     */
    public static boolean isTargetWithinHoldEnvelope(WeaponUnit weaponUnit, Entity target, RVP_WeaponData data) {
        if (!allowsLaunchTarget(weaponUnit, target, data)) return false;
        RVP_GuidanceLaunchConfig launch = RVP_GuidanceModelResolver.resolveLaunch(data);
        return isTargetWithinRangedLimits(
                weaponUnit, target, null, 180f,
                launch.targetDistanceRange(), launch.altitudeRange(), false);
    }

    public static boolean isTargetWithinLimits(
            WeaponUnit weaponUnit,
            Entity target,
            float maxAngleDeg,
            float maxRange,
            float lockMinHeight
    ) {
        return isTargetWithinLimits(weaponUnit, target, null, maxAngleDeg, maxRange, lockMinHeight);
    }

    public static boolean isTargetWithinLimits(
            WeaponUnit weaponUnit,
            Entity target,
            @Nullable Vec3 referenceDir,
            float maxAngleDeg,
            float maxRange,
            float lockMinHeight
    ) {
        if (weaponUnit == null || target == null || !target.isAlive()) {
            return false;
        }
        if (!RVP_GuidanceMath.isTargetPassAltFilter(target, lockMinHeight)) {
            return false;
        }

        Vec3 checkStart = weaponUnit.worldPivotPosition();
        // [RVP] §46：IR 锁定距离/角度/LOS 判定点与瞄准点同源（最大 OBB 中心）
        Vec3 checkEnd = org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(target);
        Vec3 toTarget = checkEnd.subtract(checkStart);
        if (toTarget.lengthSqr() <= 1.0E-6) {
            return true;
        }

        if (maxRange > 0f && toTarget.horizontalDistanceSqr() > maxRange * maxRange) {
            return false;
        }

        Vec3 aim = referenceDir != null ? referenceDir : weaponUnit.worldVec();
        if (aim.lengthSqr() > 1.0E-6) {
            double dot = Mth.clamp(aim.normalize().dot(toTarget.normalize()), -1.0, 1.0);
            double degree = Math.toDegrees(Math.acos(dot));
            if (degree > maxAngleDeg) {
                return false;
            }
        }

        return hasClearLineOfSight(weaponUnit, target, checkStart, checkEnd);
    }

    public static boolean isTargetWithinAcquireLimits(
            WeaponUnit weaponUnit,
            Entity target,
            RVP_WeaponData data,
            @Nullable Vec3 referenceDir
    ) {
        RVP_GuidanceLaunchConfig launch = RVP_GuidanceModelResolver.resolveLaunch(data);
        return isTargetWithinRangedLimits(
                weaponUnit, target, referenceDir == null ? resolveIrAcquireDir(weaponUnit, data) : referenceDir,
                launch.maxLockHalfAngle(),
                launch.targetDistanceRange(), launch.altitudeRange(), true);
    }

    public static boolean isTargetWithinLaunchAltitudeRange(RVP_WeaponData data, Entity target) {
        if (data == null || target == null || !target.isAlive()) {
            return false;
        }
        return containsAltitude(RVP_GuidanceModelResolver.resolveLaunch(data).altitudeRange(), target);
    }

    public static RVP_Range<Float> getLaunchAltitudeRange(RVP_WeaponData data) {
        return data == null ? null : RVP_GuidanceModelResolver.resolveLaunch(data).altitudeRange();
    }

    /**
     * [RVP] 2026-11-01 轮廓伺服：{@code outlineAssist} 为 true 时角度门不再比对目标最大 OBB 中心点，
     * 而是用 {@link RVP_HmdTargetingMath#effectiveAngularMissDeg} 按包围盒外接球角半径修正——
     * 准线落在机体轮廓（外接球）内即按 0 度计，伺服获取通道与头瞄通道共用同一轮廓口径。
     * hold / 发射离轴门保持中心点口径不变（语义为"保持/发射"，不随轮廓放宽）。
     */
    private static boolean isTargetWithinRangedLimits(
            WeaponUnit weaponUnit,
            Entity target,
            @Nullable Vec3 referenceDir,
            float maxAngleDeg,
            @Nullable RVP_Range<Float> distanceRange,
            @Nullable RVP_Range<Float> altitudeRange,
            boolean outlineAssist
    ) {
        if (weaponUnit == null || target == null || !target.isAlive()) {
            return false;
        }
        Vec3 checkStart = weaponUnit.worldPivotPosition();
        // [RVP] §46：同上（最大 OBB 中心）
        Vec3 checkEnd = org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(target);
        Vec3 toTarget = checkEnd.subtract(checkStart);
        if (toTarget.lengthSqr() <= 1.0E-6) {
            return containsAltitude(altitudeRange, target);
        }
        // 距离按水平半径检查，近零向量、离轴角和遮挡保留实际高度。
        double distance = toTarget.horizontalDistance();
        if (distanceRange != null && !distanceRange.contains((float) distance)) {
            return false;
        }
        if (!containsAltitude(altitudeRange, target)) {
            return false;
        }
        Vec3 aim = referenceDir != null ? referenceDir : weaponUnit.worldVec();
        if (aim.lengthSqr() > 1.0E-6) {
            if (outlineAssist) {
                double missDeg = RVP_HmdTargetingMath.effectiveAngularMissDeg(
                        checkStart, aim, target.getBoundingBox());
                if (missDeg > Math.max(maxAngleDeg, 0f)) {
                    return false;
                }
            } else {
                double dot = Mth.clamp(aim.normalize().dot(toTarget.normalize()), -1.0, 1.0);
                if (Math.toDegrees(Math.acos(dot)) > Math.max(maxAngleDeg, 0f)) {
                    return false;
                }
            }
        }
        if (hasClearLineOfSight(weaponUnit, target, checkStart, checkEnd)) return true;
        // 对地红外锁定允许只露出炮塔。优先检查上部实际受击盒，沿用原有遮挡、视场和距离限制。
        if (altitudeRange == null || !altitudeRange.contains(0f)
                || !(target instanceof org.ywzj.vehicle.entity.vehicle.AbstractVehicle vehicle)) return false;
        var boxes = org.ywzj.rvp.util.RVP_NamedVehicleObbs.collect(vehicle);
        if (boxes.isEmpty()) return false;
        var upper = boxes.stream().filter(box -> box.volume() > 0.025 && box.center().y > checkEnd.y)
                .sorted(java.util.Comparator.comparingDouble(
                        org.ywzj.rvp.util.RVP_NamedVehicleObbs.Box::volume).reversed()).limit(8).toList();
        for (var box : upper) {
            Vec3 point = box.center();
            Vec3 ray = point.subtract(checkStart);
            if (distanceRange != null && !distanceRange.contains((float) ray.horizontalDistance())) continue;
            if (aim.lengthSqr() > 1.0E-6 && aim.normalize().dot(ray.normalize())
                    < Math.cos(Math.toRadians(Math.max(0f, maxAngleDeg)))) continue;
            if (hasClearLineOfSight(weaponUnit, target, checkStart, point)) return true;
        }
        return false;
    }

    /** 调用统一归属过滤，搜索、HMD候选、授权复核与保锁不得套上己方弹药。 */
    private static boolean allowsLaunchTarget(WeaponUnit unit, Entity target, RVP_WeaponData data) {
        return unit != null && RVP_SeekerTargetFilter.allows(unit.getOwner(), unit.getVehicle(), target)
                && (data.getGuidanceData().getGuidanceType() != RVP_EnumGuidanceType.AIR
                || RVP_AirSeekerPolicy.isAirInfraredCandidate(target));
    }

    private static boolean containsAltitude(@Nullable RVP_Range<Float> altitudeRange, Entity target) {
        // 调用虚拟目标地形开关，兼容红外锁定入口也跳过虚拟记录的离地高度门。
        if (org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.ignoresTerrainHeight(target)) return true;
        if (altitudeRange == null) {
            return true;
        }
        if (target.level().isClientSide()) {
            // 调用双端安全桥读取服务器离地高度，客户端 2 区块外的空高度图不能当成地面。
            double height = org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.remoteVehicleTargetHeight(target);
            if (Double.isFinite(height)) {
                return altitudeRange.contains((float) height);
            }
        }
        int groundY = target.level().getHeight(
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                Mth.floor(target.getX()), Mth.floor(target.getZ()));
        return altitudeRange.contains((float) (target.getY() - groundY));
    }

    private static boolean hasClearLineOfSight(
            WeaponUnit weaponUnit,
            Entity target,
            Vec3 checkStart,
            Vec3 checkEnd
    ) {
        Level level = target.level();
        BlockHitResult result = level.clip(new ClipContext(
                checkStart,
                checkEnd,
                ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,
                weaponUnit.getVehicle()
        ));
        if (result.getType() != HitResult.Type.MISS) {
            BlockPos pos = result.getBlockPos();
            BlockState state = level.getBlockState(pos);
            if (!state.getCollisionShape(level, pos).isEmpty() && state.canOcclude()) {
                return false;
            }
        }

        var vehicle = weaponUnit.getVehicle();
        EntityHitResult entityHit = VectorUtil.hitEntity(vehicle, checkStart, checkEnd);
        if (entityHit == null) {
            return true;
        }
        Entity obstruction = entityHit.getEntity();
        if (obstruction instanceof RVP_DecoyEntity decoy && decoy.isFriendlyTo(weaponUnit.getOwner(), vehicle)) {
            // 本体射线只返回最近实体，越过友方诱饵后继续检查沿途烟雾或敌方诱饵。
            AABB rayBox = new AABB(checkStart, checkEnd).inflate(1.0);
            return level.getEntities(vehicle, rayBox, candidate -> !candidate.isSpectator()
                            && isInfraredObstruction(candidate, target)
                            && (!(candidate instanceof RVP_DecoyEntity other) || !other.isFriendlyTo(weaponUnit.getOwner(), vehicle)))
                    .stream().map(candidate -> candidate.getBoundingBox().inflate(0.3))
                    .noneMatch(box -> box.contains(checkStart) || box.clip(checkStart, checkEnd).isPresent());
        }
        return !isInfraredObstruction(obstruction, target);
    }

    /** 烟雾遮挡视线，非当前目标的干扰物同样遮挡红外锁定。 */
    private static boolean isInfraredObstruction(Entity entity, Entity target) {
        return entity instanceof SightObstruction
                || entity instanceof TargetObstruction && entity != target && !(entity instanceof PartEntity<?>);
    }

    @Nullable
    public static Entity resolveUsableIrTarget(WeaponUnit weaponUnit, @Nullable Entity primary, @Nullable Entity fallback, RVP_WeaponData data) {
        if (primary != null && isTargetWithinAcquireLimits(weaponUnit, primary, data)) {
            return primary;
        }
        if (fallback != null && isTargetWithinAcquireLimits(weaponUnit, fallback, data)) {
            return fallback;
        }
        return null;
    }

    @Nullable
    public static Entity resolveUsableIrLaunchTarget(WeaponUnit weaponUnit, @Nullable Entity primary, @Nullable Entity fallback, RVP_WeaponData data) {
        if (primary != null && isTargetWithinHoldLimits(weaponUnit, primary, data)) {
            return primary;
        }
        if (fallback != null && isTargetWithinAcquireLimits(weaponUnit, fallback, data)) {
            return fallback;
        }
        return null;
    }

    /**
     * 发射授权离轴终检（2026-09-20 离轴角 bug 修复）：以离轴基准方向（按
     * {@code off_axis_stacks_with_station_rotation} 配置二选一）校验目标是否仍在
     * 离轴角 + 容差内。锁定建立的任何来源（HMD/EO 捕获/RF 雷达落锁/外置雷达/切武器
     * 恢复）最终都收口到这里——"锁存在"不等于"目标在离轴角内"（20t 保活、传感器
     * 直锁都会造成超锥锁残留，实机表现为超离轴角仍可发射）。
     *
     * <p>非 IR 发射武器恒 true（ARM/GPS 等无离轴概念）；目标缺失/死亡 false。</p>
     *
     * @param angleToleranceDeg 容差（度）：一般 0；HMD 路径可给 1° 抵消显示取整抖动
     */
    public static boolean isLaunchTargetWithinOffAxis(WeaponUnit weaponUnit, @Nullable Entity target,
                                                      RVP_WeaponData data, float angleToleranceDeg) {
        if (target == null || !target.isAlive()) {
            return false;
        }
        if (!isIrLaunchWeapon(data)) {
            return true;
        }
        RVP_GuidanceLaunchConfig launch = RVP_GuidanceModelResolver.resolveLaunch(data);
        // 调用共享方向解析，发射前校验与搜索、HUD 使用同一个参考武器站。
        Vec3 boresight = resolveIrBoresightDir(weaponUnit, data);
        return isTargetWithinRangedLimits(
                weaponUnit, target, boresight,
                launch.maxOffAxisLockAngle() + Math.max(0f, angleToleranceDeg),
                launch.targetDistanceRange(), launch.altitudeRange(), false);
    }

    /** 按同车部件 ID 读取参考武器站，未绑定时由调用者沿用自身原有轴。 */
    @Nullable
    public static WeaponUnit resolveLaunchSeekerDirectionStation(@Nullable WeaponUnit weaponUnit,
                                                                  @Nullable RVP_WeaponData data) {
        if (weaponUnit == null || data == null || weaponUnit.getVehicle() == null
                || !(data.getGuidanceData() instanceof RVP_GuidanceDataIR ir)) {
            return null;
        }
        String partId = ir.getLaunchSeekerDirectionPart();
        // 调用本体部件查找，只允许引用本车的武器站。
        return partId != null && weaponUnit.getVehicle().getPartUnit(partId).orElse(null) instanceof WeaponUnit station
                ? station : null;
    }

    /** 发射前搜索和普通保锁使用参考站当前朝向，缺省使用发射站的当前朝向。 */
    public static Vec3 resolveIrAcquireDir(@Nullable WeaponUnit weaponUnit, RVP_WeaponData data) {
        // 调用共享方向解析，参考站仅提供朝向，几何原点保留原站枢轴。
        WeaponUnit station = resolveLaunchSeekerDirectionStation(weaponUnit, data);
        if (station != null) {
            return resolveIrBoresightDir(station, true);
        }
        return weaponUnit == null ? Vec3.ZERO : weaponUnit.worldVec();
    }

    /** 绑定的参考站使用实时朝向，其余导引头遵循原有离轴叠加开关。 */
    public static Vec3 resolveIrBoresightDir(WeaponUnit weaponUnit, RVP_WeaponData data) {
        WeaponUnit station = resolveLaunchSeekerDirectionStation(weaponUnit, data);
        return station == null
                ? resolveIrBoresightDir(weaponUnit, data.resolveLaunchOffAxisStacksWithStationRotation())
                : resolveIrBoresightDir(station, true);
    }

    /**
     * IR 导引头离轴基准方向，默认以武器站<b>中立安装轴</b>为基准（不含武器站旋转）。
     */
    public static Vec3 resolveIrBoresightDir(WeaponUnit weaponUnit) {
        return resolveIrBoresightDir(weaponUnit, false);
    }

    /**
     * IR 导引头离轴基准方向。
     *
     * <p>底层 {@code RotatableUnit.worldVec(xRot, yRot)} = {@code baseRot().transform(rotToVec(xRot, yRot))}，
     * 故 {@code worldVec(0,0)} 会把武器站自身的 xRot/yRot（跟随目标的伺服旋转）归零，只剩中立安装轴。</p>
     *
     * @param stackWithStationRotation {@code true} = 以武器站<b>当前朝向</b> {@code worldVec()}（含 xRot/yRot）
     *                                 为基准，离轴范围与武器站已转过的角度<b>叠加</b>；
     *                                 {@code false} = 以<b>中立安装轴</b> {@code worldVec(0,0)} 为基准，忽略武器站旋转。
     */
    public static Vec3 resolveIrBoresightDir(WeaponUnit weaponUnit, boolean stackWithStationRotation) {
        if (weaponUnit == null) {
            return Vec3.ZERO;
        }
        // 首选基准按开关二选一，另一者作为退化兜底（首选为零向量时）。
        Vec3 boresight = stackWithStationRotation ? weaponUnit.worldVec() : weaponUnit.worldVec(0f, 0f);
        if (boresight.lengthSqr() <= 1.0E-6) {
            boresight = stackWithStationRotation ? weaponUnit.worldVec(0f, 0f) : weaponUnit.worldVec();
        }
        return boresight.lengthSqr() <= 1.0E-6 ? Vec3.ZERO : boresight.normalize();
    }

    public static boolean usesIrAcquireOnEo(WeaponUnitData.FireControlSensorType sensorType, RVP_WeaponData data) {
        return sensorType == WeaponUnitData.FireControlSensorType.EO
                && isIrLaunchWeapon(data)
                && !data.isEnableIrHmd();
    }
}
