package org.ywzj.rvp.guidance;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.radar.RVP_AspectRcs;
import org.ywzj.rvp.weapon.data.RVP_Range;

public final class RVP_GuidanceRuntimeGeometry {

    private static final double DEFAULT_SCAN_RADIUS = 512.0;

    private RVP_GuidanceRuntimeGeometry() {}

    /**
     * 红外与主动红外的距离区间按水平半径判定。视场、离轴角和地形遮挡仍使用三维向量。
     * 其他制导方式保持原来的空间直线距离。
     */
    public static double rangeDistance(Vec3 origin, Vec3 target, RVP_EnumGuidanceType type) {
        if (type == RVP_EnumGuidanceType.IR || type == RVP_EnumGuidanceType.AIR) {
            double dx = target.x - origin.x;
            double dz = target.z - origin.z;
            return Math.sqrt(dx * dx + dz * dz);
        }
        return origin.distanceTo(target);
    }

    public static boolean passesTrackLimits(
            RVP_BaseBullet projectile,
            Vec3 target,
            RVP_GuidanceActiveConfig config
    ) {
        if (projectile == null || target == null || config == null) {
            return false;
        }
        if (!passesTrackEnvelope(projectile, target, config)) {
            return false;
        }
        return withinAngle(
                resolveTrackAxis(projectile, config),
                target.subtract(projectile.position()),
                config.trackAngleAt(projectile.getFlightTickCount()));
    }

    public static boolean passesTrackEnvelope(
            RVP_BaseBullet projectile,
            Vec3 target,
            RVP_GuidanceActiveConfig config
    ) {
        // 调用共用包络判定；纯坐标目标没有可复用的实体地面高度。
        return passesTrackEnvelope(projectile, target, config, null);
    }

    /** 雷达导引头的隐身捕获和后续距离检查必须一致。纯坐标和非雷达制导沿用原判定。 */
    private static double seekerDistance(Vec3 origin, Vec3 point, RVP_EnumGuidanceType type,
                                         @org.jetbrains.annotations.Nullable Entity entity) {
        if (type == RVP_EnumGuidanceType.ARH || type == RVP_EnumGuidanceType.SARH) {
            return Math.sqrt(RVP_AspectRcs.radarDistanceSqr(entity, origin, point));
        }
        return rangeDistance(origin, point, type);
    }

    /** 实体与坐标共用距离门；虚拟实体额外提供不强制加载区块的地面高度。 */
    static boolean passesTrackEnvelope(RVP_BaseBullet projectile, Vec3 target,
                                       RVP_GuidanceActiveConfig config,
                                       @org.jetbrains.annotations.Nullable Entity targetEntity) {
        if (projectile == null || target == null || config == null) {
            return false;
        }
        double distance = seekerDistance(projectile.position(), target, config.guidanceType(), targetEntity);
        if (!contains(config.targetDistanceRange(), distance)) {
            return false;
        }
        // 未配置高度门时不查询地形，保证普通 GPS 实体计算可在未加载区块上无副作用复用。
        // 调用虚拟目标开关，关闭地形查询时只跳过虚拟记录的离地高度约束。
        if (config.altitudeRange() != null
                && !org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.ignoresTerrainHeight(targetEntity)
                && !contains(config.altitudeRange(), altitudeAgl(projectile, target, targetEntity))) {
            return false;
        }
        return true;
    }

    public static boolean passesTrackLimits(
            RVP_BaseBullet projectile,
            Entity target,
            RVP_GuidanceActiveConfig config
    ) {
        // [RVP] §46：门限判定点与瞄准点同源（最大 OBB 中心）
        if (!passesTrackEnvelope(projectile, target, config)) return false;
        // 调用同一瞄准点与角度规则，目标为虚拟记录时只替换地面高度来源。
        Vec3 center = org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(target);
        return withinAngle(resolveTrackAxis(projectile, config), center.subtract(projectile.position()), config.trackAngleAt(projectile.getFlightTickCount()));
    }

    public static boolean passesTrackEnvelope(
            RVP_BaseBullet projectile,
            Entity target,
            RVP_GuidanceActiveConfig config
    ) {
        // [RVP] §46：同上
        return target != null && target.isAlive()
                && passesTrackEnvelope(projectile,
                        org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(target), config, target);
    }

    public static boolean passesAcquireLimits(
            RVP_BaseBullet projectile,
            Entity target,
            RVP_GuidanceActiveConfig config
    ) {
        if (projectile == null || target == null || !target.isAlive() || config == null) {
            return false;
        }
        // [RVP] §46：截获门限与瞄准点同源（最大 OBB 中心）
        Vec3 center = org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(target);
        double distance = seekerDistance(projectile.position(), center, config.guidanceType(), target);
        if (!contains(resolveAcquireDistanceRange(projectile, config), distance)) {
            return false;
        }
        // 调用同一地形开关，使导引头截获与持续跟踪对虚拟目标采用一致规则。
        if (config.altitudeRange() != null
                && !org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.ignoresTerrainHeight(target)
                && !contains(config.altitudeRange(), altitudeAgl(projectile, center, target))) {
            return false;
        }
        // 候选捕获可指定独立的搜索半角；持续跟踪由另一套包线判定。
        return withinAngle(projectile.getLookAngle(), center.subtract(projectile.position()),
                config.resolveSeekerSearchHalfAngle());
    }

    /** 截获距离单独配置；持续跟踪仍直接读取 active.targetDistanceRange，不受搜索缩窄影响。 */
    public static RVP_Range<Float> resolveAcquireDistanceRange(
            RVP_BaseBullet projectile, RVP_GuidanceActiveConfig config) {
        if (projectile.getRvpData() != null) {
            var guidance = projectile.getRvpData().getGuidanceData();
            if (config.phase() == RVP_GuidancePhase.TERMINAL) {
                var terminal = guidance.getTerminalGuidance();
                if (terminal != null && terminal.getSeekerSearchDistanceRange() != null) {
                    return terminal.getSeekerSearchDistanceRange();
                }
            } else if (config.guidanceType() == RVP_EnumGuidanceType.AIR
                    && guidance.getSeekerSearchDistanceRange() != null) {
                // 指定目标也必须通过弹载红外捕获距离，不能把发射前授权直接当成弹上锁定。
                return guidance.getSeekerSearchDistanceRange();
            }
        }
        return config.targetDistanceRange();
    }

    public static double resolveScanRadius(RVP_Range<Float> range) {
        if (range == null) {
            return DEFAULT_SCAN_RADIUS;
        }
        double maximum = 0.0;
        for (RVP_Range.Interval<Float> interval : range.intervals()) {
            if (interval.upper() == null) {
                return Math.max(DEFAULT_SCAN_RADIUS, maximum);
            }
            maximum = Math.max(maximum, interval.upper());
        }
        return Math.max(maximum, 1.0);
    }

    public static boolean withinAngle(Vec3 axis, Vec3 toTarget, double maxAngle) {
        if (axis == null || toTarget == null || axis.lengthSqr() <= 1.0E-8 || toTarget.lengthSqr() <= 1.0E-8) {
            return true;
        }
        double dot = Mth.clamp(axis.normalize().dot(toTarget.normalize()), -1.0, 1.0);
        return Math.toDegrees(Math.acos(dot)) <= Math.max(maxAngle, 0.0) + 1.0E-6;
    }

    /**
     * 把期望方向钳制到与轴向量夹角不超过 {@code maxAngle} 的锥面边缘。
     *
     * <p>未超角时原样返回归一化方向；超出时返回"贴边"方向——在轴与期望方向所成平面内、
     * 与轴恰好成 {@code maxAngle}。供 HITL 人手直控转向使用：指令超角不拒绝、贴边尽量转，
     * 避免绕大圈攻击时因夹角恒超限导致导弹整 tick 拒转直飞（2026-09-10）。</p>
     */
    public static Vec3 clampToAngle(Vec3 axis, Vec3 toTarget, double maxAngle) {
        if (axis == null || toTarget == null || axis.lengthSqr() <= 1.0E-8 || toTarget.lengthSqr() <= 1.0E-8) {
            return toTarget == null ? Vec3.ZERO : toTarget;
        }
        Vec3 axisNorm = axis.normalize();
        Vec3 dirNorm = toTarget.normalize();
        if (withinAngle(axisNorm, dirNorm, maxAngle)) {
            return dirNorm;
        }
        double limitRad = Math.toRadians(Math.max(maxAngle, 0.0));
        // 正交分解：期望方向 = 沿轴分量 + 垂直分量；超角时把沿轴分量替换为 cos(limit)、垂直分量归一并缩放为 sin(limit)
        double along = dirNorm.dot(axisNorm);
        Vec3 perp = dirNorm.subtract(axisNorm.scale(along));
        if (perp.lengthSqr() <= 1.0E-8) {
            // 期望方向与轴共线且超角（≈反向 180°）：任取与轴垂直的方向作为贴边平面
            perp = Math.abs(axisNorm.x) <= 0.9D
                    ? new Vec3(0.0D, -axisNorm.z, axisNorm.y)
                    : new Vec3(-axisNorm.y, axisNorm.x, 0.0D);
        }
        perp = perp.normalize();
        return axisNorm.scale(Math.cos(limitRad)).add(perp.scale(Math.sin(limitRad)));
    }

    /** 寻的导引头围绕弹轴跟踪；坐标及人工操控仍围绕速度轴判断指令角。 */
    static Vec3 resolveTrackAxis(RVP_BaseBullet projectile, RVP_GuidanceActiveConfig config) {
        if (projectile == null) {
            return Vec3.ZERO;
        }
        if (config != null && switch (config.guidanceType()) {
            case IR, AIR, ARH, SARH -> true;
            default -> false;
        }) {
            return projectile.getLookAngle();
        }
        Vec3 motion = projectile.getDeltaMovement();
        if (motion != null && motion.lengthSqr() > 1.0E-8) {
            return motion;
        }
        return projectile.getLookAngle();
    }

    private static boolean contains(RVP_Range<Float> range, double value) {
        return Double.isFinite(value) && (range == null || range.contains((float) value));
    }

    private static double altitudeAgl(RVP_BaseBullet projectile, Vec3 target,
                                      @org.jetbrains.annotations.Nullable Entity targetEntity) {
        if (targetEntity instanceof RVP_BaseBullet bullet && bullet.isVirtualMidcourseTarget()) {
            // 调用虚拟目标高度来源，导引头截获/跟踪也不得为地形查询申请区块。
            return target.y - org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.groundHeight(
                    targetEntity, Heightmap.Types.MOTION_BLOCKING);
        }
        int x = Mth.floor(target.x);
        int z = Mth.floor(target.z);
        // 新准入的虚拟导引头也不能因目标高度门加载远方地形；未知高度按本刻不可确认处理。
        if (projectile.isVirtualMidcourseTarget()
                && !projectile.level().hasChunkAt(net.minecraft.core.BlockPos.containing(target))) return Double.NaN;
        int groundY = projectile.level().getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        return target.y - groundY;
    }
}
