package org.ywzj.rvp.artillery;

import com.mojang.math.Axis;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.ywzj.rvp.config.LauncherDeployPoseHelper;
import org.ywzj.rvp.config.LauncherDeployRuntimeManager;
import org.ywzj.rvp.config.RVP_LauncherDeployConfigCache;
import org.ywzj.rvp.util.RVP_CcipUtil;
import org.ywzj.rvp.weapon.RVP_RocketBallistics;
import org.ywzj.rvp.weapon.core.RVP_AimContexts;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.util.RVP_WeaponLeafResolver;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.network.Channel;
import org.ywzj.vehicle.network.message.ClientVehicleAction;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.pojo.AimContext;
import org.ywzj.vehicle.vehicle.pojo.Bolt;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 本地炮兵地图与远程母车共用的弹道逆解和调炮逻辑，不持有玩家或界面状态。 */
public final class RVP_ArtillerySolver {
    /** 本地地图和母车地图共用的单次手动开火等待规则。 */
    public static final class PendingFire {
        /** 本次请求失效的载具刻。 */
        private int deadline = Integer.MIN_VALUE;
        /** 连续满足实际炮口容差的刻数。 */
        private int alignedTicks;

        public boolean active() { return deadline != Integer.MIN_VALUE; }

        public void request(int tick) {
            deadline = tick + 120;
            alignedTicks = 0;
        }

        public void cancel() { deadline = Integer.MIN_VALUE; }

        /** 本车或遥控服务端在真实炮口连续对准四刻后消费。 */
        public boolean consume(int tick, boolean aligned) {
            return consume(tick, aligned, 4);
        }

        /** 遥控客户端只确认一次最新预测，真实轴角的连续检查留给服务端。 */
        public boolean forward(int tick, boolean aligned) {
            return consume(tick, aligned, 1);
        }

        private boolean consume(int tick, boolean aligned, int requiredTicks) {
            if (!active()) return false;
            if (tick >= deadline) {
                cancel();
                return false;
            }
            alignedTicks = aligned ? alignedTicks + 1 : 0;
            if (alignedTicks < requiredTicks) return false;
            // 先消费再调用发射，避免事件取消或弹药不足后自动重试。
            cancel();
            return true;
        }
    }
    private RVP_ArtillerySolver() {}

    /** 仰角粗采样步长，单位度。 */
    private static final double COARSE_ELEVATION_STEP_DEG = 1.0D;
    /** 射程残差变号时执行的最大二分次数。 */
    private static final int ROOT_REFINE_ITERATIONS = 12;
    /** 高低弹道分界仰角，单位度。 */
    private static final double HIGH_ANGLE_THRESHOLD_DEG = 45.0D;

    /** 标明载具、操作站、两轴、叶子武器及地形来源。deployed 仅在无需收放或已完全展开时为真。 */
    public record Context(AbstractVehicle vehicle, WeaponUnit operatorUnit, WeaponUnit yawUnit, WeaponUnit launchUnit,
                           RVP_WeaponBase weapon, RVP_WeaponData data, RVP_EnumWeaponKind kind,
                           ResourceLocation weaponId, @Nullable RVP_RocketBallistics.TerrainHeightResolver terrain,
                           boolean deployed, Bolt bolt) {
        /** 轮换发射口时保留同一辆预览车、两轴和地形查询。 */
        public Context withBolt(Bolt next) {
            return new Context(vehicle, operatorUnit, yawUnit, launchUnit, weapon, data, kind, weaponId,
                    terrain, deployed, next);
        }

        /** 按当前选装与余弹选择实际出口，不能直接套用武器站默认炮闩。 */
        public AimContext currentAim() {
            return launchUnit.aimContext(bolt);
        }
    }

    /** 候选仰角、方向、预测落点、沿射向的射程残差及水平偏差（格）。 */
    public record Sample(double elevationDeg, Vec3 direction, @Nullable Vec3 impact,
                  double rangeResidual, double missDistance) {}

    /**
     * 一次炮兵逆解结果。
     *
     * @param aimPoint 指向解算弹道的世界坐标瞄准点
     * @param predictedImpact 预测落点；未形成有效落点时为 {@code null}
     * @param elevationDeg 解算俯仰角，单位为度
     * @param missDistance 预测落点与地图目标的水平误差，单位为格
     * @param exact 是否已达到命中误差阈值
     * @param yawReachable 目标方位是否落在实际转台的机械射界内
     * @param localYaw 操作站可达的局部偏航角，单位度
     * @param vehicleId 解算时使用的载具实体 ID
     * @param weaponId 解算时使用的武器 ID
     * @param targetRevision 解算对应的地图目标/弹道模式版本
     */
    public record Solution(Vec3 aimPoint, @Nullable Vec3 predictedImpact, double elevationDeg,
                            double missDistance, boolean exact, boolean yawReachable, float localYaw, int vehicleId,
                            ResourceLocation weaponId, long targetRevision) {}

    /** 服务端只读取已加载地形，不依赖客户端地图缓存。 */
    @Nullable
    public static Context resolveContext(AbstractVehicle vehicle, WeaponUnit operatorUnit) {
        return resolveContext(vehicle, operatorUnit, null);
    }

    /** 使用调用方提供的地形高度查询，区分操作站与实际发射站。 */
    @Nullable
    public static Context resolveContext(AbstractVehicle vehicle, WeaponUnit operatorUnit,
                                         @Nullable RVP_RocketBallistics.TerrainHeightResolver terrain) {
        Context mount = inspectMount(vehicle, operatorUnit, terrain);
        return mount != null && mount.deployed() ? mount : null;
    }

    /** 地图在收放期间也能读取射界，实际调炮和发射仍需通过展开门控。 */
    @Nullable
    public static Context inspectMount(AbstractVehicle vehicle, WeaponUnit operatorUnit,
                                       @Nullable RVP_RocketBallistics.TerrainHeightResolver terrain) {
        if (operatorUnit == null) {
            return null;
        }
        // 调用本体的当前武器代理和多弹种叶子解析器，保留实际发射站。
        AbstractVehicleWeapon<?> currentWeapon = RVP_WeaponLeafResolver.resolveLeaf(operatorUnit).orElse(null);
        if (!(currentWeapon instanceof RVP_WeaponBase weapon)) {
            return null;
        }
        RVP_WeaponData data = weapon.getData();
        RVP_EnumWeaponKind kind = data.getWeaponKind();
        if (!RVP_RocketBallistics.supportsArtilleryMap(data)) {
            return null;
        }
        WeaponUnit launchUnit = currentWeapon.getWeaponUnit();
        ResourceLocation weaponId = data.getWeaponId();
        // 空炮闩观瞄站没有实际炮口，不能调用本体 aimContext 取当前炮闩。
        if (launchUnit == null || launchUnit.getBolts().isEmpty() || weaponId == null) {
            return null;
        }
        Bolt bolt = RVP_AimContexts.launchBolt(weapon, launchUnit, 0);
        if (bolt == null) return null;
        // 普通炮车仍由操作站控制水平角。固定座位带独立转台时，解算和实际瞄准共用转台的轴心和射界。
        WeaponUnit yawUnit = operatorUnit;
        boolean deployed = true;
        for (var rule : RVP_LauncherDeployConfigCache.get(vehicle.getVehicleId())) {
            if (rule.freeAimYawPartUnitId().isEmpty() || !rule.pitchPartUnitId().equals(launchUnit.getId())) continue;
            // 收放中不接受地图目标角或待发请求，防止下一刻覆盖收放姿态。
            var pose = LauncherDeployRuntimeManager.get(vehicle.getId(), rule.id(), vehicle.level().isClientSide());
            deployed = pose != null && pose.state() == LauncherDeployRuntimeManager.State.OPEN;
            var part = vehicle.getPartUnit(rule.freeAimYawPartUnitId()).orElse(null);
            if (!(part instanceof WeaponUnit turn) || !LauncherDeployPoseHelper.supportsFreeAim(turn, launchUnit)) {
                return null;
            }
            yawUnit = turn;
            break;
        }
        return new Context(vehicle, operatorUnit, yawUnit, launchUnit, weapon, data, kind, weaponId, terrain, deployed, bolt);
    }

    /** GPS 可人工确认最近预测落点。普通地图维持精确命中门槛。 */
    public static boolean aligned(Context context, @Nullable Solution solution, Vec3 target,
                                  @Nullable Vec3 impact, boolean gps) {
        if (solution == null || impact == null) return false;
        if (!solution.exact()) {
            if (!gps || solution.predictedImpact() == null) return false;
            target = solution.predictedImpact();
        }
        return Math.hypot(impact.x - target.x, impact.z - target.z)
                <= solutionTolerance(target.distanceTo(context.vehicle().position()));
    }

    /** 只设置最终轴角。调用本体递归 aim 会先向子站发送一次中间角。 */
    public static void applyAngles(Context context, float yaw, float pitch) {
        WeaponUnit turn = context.yawUnit();
        WeaponUnit launcher = context.launchUnit();
        if (turn == launcher) {
            applyUnitAim(launcher, pitch, yaw);
        } else {
            // 共用骨骼的代理站也要保持同一俯仰，独立摇架不改变转台自身的俯仰。
            applyUnitAim(turn, turn.xTurnGroup == launcher.xTurnGroup ? pitch : turn.getXAimRot(), yaw);
            applyUnitAim(launcher, pitch, launcher.getYAimRot());
        }
    }

    public static void applyUnitAim(WeaponUnit unit, float pitch, float yaw) {
        // 稳定器的浮点回写不应触发相同目标角的重复同步。
        if (Math.abs(unit.getXAimRot() - pitch) < 0.001F && Math.abs(unit.getYAimRot() - yaw) < 0.001F) {
            return;
        }
        // 调用本体旋转 setter，只改瞄准目标角，实际部件仍按 JSON 配置速度平滑转动。
        unit.setXAimRot(pitch);
        unit.setYAimRot(yaw);
        // 调用本体更新世界瞄准向量，保持火控、射击方向和客户端显示使用同一目标角。
        unit.updateWorldAimVec();

        // 服务端直接控制空座母车，只有本地玩家操作时才需要向服务端传递角度。
        if (!unit.getVehicle().level().isClientSide()) return;
        ClientVehicleAction control = new ClientVehicleAction();
        control.vehicleEntityId = unit.getVehicle().getId();
        control.partUnitIndex = unit.getIndex();
        control.xAimRot = pitch;
        control.yAimRot = yaw;
        // 复用本体既有武器站控制包，把偏航优先阶段的分轴目标同步到服务端。
        Channel.CHANNEL.sendToServer(control);
    }

    /** 实际武器站的局部射界和仰角，单位度。已计入安装偏置，与本体转动限位一致。 */
    public record Limits(float left, float right, double minimum, double maximum) {}

    public static Limits limits(Context context) {
        WeaponUnit yaw = context.yawUnit();
        WeaponUnit pitch = context.launchUnit();
        double a = pitch.xSelfRot - pitch.getXRotMax();
        double b = pitch.xSelfRot - pitch.getXRotMin();
        // 本体用正负 Float.MAX_VALUE 表示全向。先归一化，否则扇形顶点会因浮点精度重合。
        float left = yaw.getYRotMin() - yaw.ySelfRot, right = yaw.getYRotMax() - yaw.ySelfRot;
        if (left <= -180 && right >= 180) {
            left = -180;
            right = 180;
        }
        return new Limits(left, right,
                Mth.clamp(Math.min(a, b), -89.0D, 89.0D), Mth.clamp(Math.max(a, b), -89.0D, 89.0D));
    }

    /** 静止、水平车身，以车底为地面，使用当前炮闩位置求最远落点。无落点时不显示虚构半径。 */
    public static double flatRange(Context context, Limits limits) {
        Vec3 base = context.vehicle().position();
        double speed = context.data().resolveMuzzleSpeed(context.kind());
        double best = 0;
        // 与选点解算共用采样间隔，非整数限位也采到上端点。无需做地图地形查询。
        int steps = Mth.ceil((limits.maximum() - limits.minimum()) / COARSE_ELEVATION_STEP_DEG);
        for (int step = 0; step <= steps; step++) {
            double angle = Math.min(limits.minimum() + step * COARSE_ELEVATION_STEP_DEG, limits.maximum());
            AimContext shot = launchPose(context, angle, 0, new Quaternionf());
            Vec3 dir = VectorUtil.rotToVec(shot.direction.x, shot.direction.y).normalize();
            Vec3 velocity = dir.scale(speed);
            Vec3 hit = context.kind() == RVP_EnumWeaponKind.BOMB
                    ? RVP_CcipUtil.flatBombImpact(shot.from, velocity, context.data(), Mth.floor(base.y))
                    : RVP_RocketBallistics.flatImpact(shot.from, velocity, dir, context.data(), base.y);
            if (hit != null) best = Math.max(best, Math.hypot(hit.x - base.x, hit.z - base.z));
        }
        return best;
    }

    /** 按指定弹道偏好反算可达射角，转换基准为当前发射站的实际炮口。 */
    public static Solution solve(Context context, Vec3 target, long revision, boolean high) {
        // 调用真实发射站与炮口修正，保持逆解和实弹的起算位置一致。
        Vec3 muzzle = RVP_AimContexts.muzzle(context.currentAim());
        Vec3 horizontalTarget = new Vec3(target.x - muzzle.x, 0.0D, target.z - muzzle.z);
        double targetDistance = horizontalTarget.length();
        if (targetDistance <= 1.0E-6D) {
            Vec3 aimPoint = muzzle.add(0.0D, 2048.0D, 0.0D);
            return new Solution(aimPoint, null, 90.0D, targetDistance, false, true,
                    context.yawUnit().getYRot(), context.vehicle().getId(), context.weaponId(), revision);
        }

        Vec3 targetDirection = horizontalTarget.scale(1.0D / targetDistance);
        // 调用本体世界坐标转局部角度，并按武器站射界判定偏航可达性。
        Vec2 rootAimRot = context.yawUnit().aimRot(target);
        Limits limits = limits(context);
        float desiredLocalYaw = Mth.wrapDegrees(rootAimRot.y - context.yawUnit().yBarrelSelfRot);
        float reachableLocalYaw = Mth.clamp(desiredLocalYaw, limits.left(), limits.right());
        boolean yawReachable = Math.abs(Mth.wrapDegrees(desiredLocalYaw - reachableLocalYaw)) <= 0.5F;
        double minElevation = limits.minimum();
        double maxElevation = limits.maximum();

        List<Sample> candidates = new ArrayList<>();
        Sample previous = null;
        for (double elevation = minElevation; elevation <= maxElevation + 1.0E-6D;
             elevation += COARSE_ELEVATION_STEP_DEG) {
            Sample sample = evaluate(context, target, muzzle, targetDirection, targetDistance, reachableLocalYaw, elevation);
            if (sample == null) {
                previous = null;
                continue;
            }
            candidates.add(sample);
            if (previous != null && signsDiffer(previous.rangeResidual(), sample.rangeResidual())) {
                Sample root = refineRoot(context, target, muzzle, targetDirection, targetDistance,
                        reachableLocalYaw, previous, sample);
                if (root != null) {
                    candidates.add(root);
                }
            }
            previous = sample;
        }

        Sample selected = selectPreferred(candidates, targetDistance, yawReachable, high);
        // 粗采样未命中时只细化最佳仰角附近，避免在整个射界做二维搜索。
        if (selected != null && selected.missDistance() > solutionTolerance(targetDistance)) {
            for (double step = COARSE_ELEVATION_STEP_DEG / 2; step >= 0.0625D; step /= 2) {
                double center = selected.elevationDeg();
                for (int sign = -1; sign <= 1; sign += 2) {
                    double angle = center + sign * step;
                    if (angle < minElevation || angle > maxElevation) continue;
                    Sample nearby = evaluate(context, target, muzzle, targetDirection, targetDistance, reachableLocalYaw, angle);
                    if (nearby != null && nearby.missDistance() < selected.missDistance()) selected = nearby;
                }
            }
        }
        if (selected == null) {
            double directElevation = Math.toDegrees(Math.atan2(target.y - muzzle.y, targetDistance));
            double clampedElevation = Mth.clamp(directElevation, minElevation, maxElevation);
            AimContext pose = launchPose(context, clampedElevation, reachableLocalYaw);
            Vec3 direction = VectorUtil.rotToVec(pose.direction.x, pose.direction.y);
            return new Solution(pose.from.add(direction.scale(2048.0D)), null, clampedElevation,
                    Double.POSITIVE_INFINITY, false, yawReachable, reachableLocalYaw, context.vehicle().getId(), context.weaponId(), revision);
        }
        double tolerance = solutionTolerance(targetDistance);
        boolean exact = yawReachable && selected.missDistance() <= tolerance;
        Vec3 solvedMuzzle = launchPose(context, selected.elevationDeg(), reachableLocalYaw).from;
        return new Solution(solvedMuzzle.add(selected.direction().scale(2048.0D)), selected.impact(),
                selected.elevationDeg(), selected.missDistance(), exact, yawReachable, reachableLocalYaw,
                context.vehicle().getId(), context.weaponId(), revision);
    }

    @Nullable
    private static Sample refineRoot(Context context, Vec3 target, Vec3 muzzle, Vec3 targetDirection,
                                     double targetDistance, float worldYaw, Sample low, Sample high) {
        Sample left = low;
        Sample right = high;
        Sample best = left.missDistance() <= right.missDistance() ? left : right;
        for (int i = 0; i < ROOT_REFINE_ITERATIONS; i++) {
            double elevation = (left.elevationDeg() + right.elevationDeg()) * 0.5D;
            Sample middle = evaluate(context, target, muzzle, targetDirection, targetDistance, worldYaw, elevation);
            if (middle == null) {
                break;
            }
            if (middle.missDistance() < best.missDistance()) {
                best = middle;
            }
            if (signsDiffer(left.rangeResidual(), middle.rangeResidual())) {
                right = middle;
            } else {
                left = middle;
            }
        }
        return best;
    }

    @Nullable
    private static Sample evaluate(Context context, Vec3 target, Vec3 muzzle, Vec3 targetDirection,
                                   double targetDistance, float worldYaw, double elevationDeg) {
        AimContext pose = launchPose(context, elevationDeg, worldYaw);
        Vec3 direction = VectorUtil.rotToVec(pose.direction.x, pose.direction.y).normalize();
        Vec3 impact = impactForAim(context, pose, target.y);
        if (impact == null) {
            return null;
        }
        Vec3 delta = new Vec3(impact.x - muzzle.x, 0.0D, impact.z - muzzle.z);
        double alongRange = delta.dot(targetDirection);
        double dx = impact.x - target.x;
        double dz = impact.z - target.z;
        double missDistance = Math.sqrt(dx * dx + dz * dz);
        return new Sample(elevationDeg, direction, impact, alongRange - targetDistance, missDistance);
    }

    /** 调用本体骨骼变换及当前炮管偏移，在候选角度下预演发射姿态。 */
    private static AimContext launchPose(Context context, double elevation, float localYaw) {
        return launchPose(context, elevation, localYaw, context.vehicle().rotYXZ());
    }

    /** 真实解算使用当前车身姿态，平地预览使用水平姿态。两者均不写回部件。 */
    private static AimContext launchPose(Context context, double elevation, float localYaw, Quaternionf vehicleRotation) {
        WeaponUnit turn = context.yawUnit();
        WeaponUnit launcher = context.launchUnit();
        if (launcher.xTurnGroup == null) return context.currentAim();
        var yawGroup = turn.getStructureGroup();
        var launcherGroup = launcher.getStructureGroup();
        var barrel = launcher.xTurnGroup;
        var transform = barrel.globalTransform(Vec3.ZERO, false, group -> {
            if (group != yawGroup && group != launcherGroup && group != barrel) return group.rotation;
            Quaternionf rotation = new Quaternionf(group.baseRotation);
            if (group == yawGroup) {
                rotation.mul(Axis.YN.rotationDegrees(localYaw));
            } else if (group == launcherGroup) {
                rotation.mul(Axis.YN.rotationDegrees(launcher.getYRot()));
            }
            if (group == barrel) rotation.mul(Axis.XP.rotationDegrees((float) -elevation));
            return rotation;
        }, group -> group.offset);

        Bolt bolt = context.bolt();
        AbstractVehicle vehicle = context.vehicle();
        Vec3 offset = transform.offset().add(new Vec3(transform.rotation().transform(bolt.offset.toVector3f())));
        Vec3 muzzle = vehicle.position().add(vehicle.centerOffset)
                .add(new Vec3(vehicleRotation.transform(offset.subtract(vehicle.centerOffset).toVector3f())));
        Vector3f angles = vehicleRotation.mul(transform.rotation()).getEulerAnglesYXZ(new Vector3f());
        AimContext aim = new AimContext();
        aim.direction = new Vec2((float) Math.toDegrees(angles.x) + bolt.xRot,
                (float) Math.toDegrees(-angles.y) + bolt.yRot);
        aim.from = muzzle.add(VectorUtil.rotToVec(aim.direction.x, aim.direction.y).scale(bolt.barrelLength));
        return aim;
    }

    @Nullable
    public static Vec3 impactForAim(Context context, AimContext aim, double targetY) {
        Vec3 direction = VectorUtil.rotToVec(aim.direction.x, aim.direction.y).normalize();
        Vec3 velocity = direction.scale(context.data().resolveMuzzleSpeed(context.kind()));
        if (context.data().isInheritVehicleVelocity()) velocity = velocity.add(context.vehicle().getDeltaMovement());
        var level = context.vehicle().level();
        // 复用炸弹或火箭弹的原落点预测，保留载具速度继承和目标高度回退。
        return context.kind() == RVP_EnumWeaponKind.BOMB
                ? RVP_CcipUtil.computeBombImpact(level, aim.from, velocity, context.data())
                : RVP_RocketBallistics.computeArtilleryImpact(level, aim.from, velocity, direction, context.data(),
                        context.vehicle(), RVP_RocketBallistics.ARTILLERY_PREDICTION_TICK, targetY,
                        context.terrain());
    }

    @Nullable
    public static Sample selectPreferred(List<Sample> candidates, double targetDistance, boolean yawReachable) {
        return selectPreferred(candidates, targetDistance, yawReachable, true);
    }

    @Nullable
    public static Sample selectPreferred(List<Sample> candidates, double targetDistance, boolean yawReachable,
                                  boolean high) {
        if (candidates.isEmpty()) {
            return null;
        }
        double tolerance = solutionTolerance(targetDistance);
        Comparator<Sample> byMissThenHigher = Comparator
                .comparingDouble(Sample::missDistance)
                .thenComparing(Comparator.comparingDouble(Sample::elevationDeg).reversed());
        Comparator<Sample> byMissThenLower = Comparator
                .comparingDouble(Sample::missDistance)
                .thenComparingDouble(Sample::elevationDeg);
        if (yawReachable) {
            Sample requestedExact = candidates.stream()
                    .filter(sample -> high
                            ? sample.elevationDeg() >= HIGH_ANGLE_THRESHOLD_DEG
                            : sample.elevationDeg() <= HIGH_ANGLE_THRESHOLD_DEG)
                    .filter(sample -> sample.missDistance() <= tolerance)
                    .min(high ? byMissThenHigher : byMissThenLower)
                    .orElse(null);
            if (requestedExact != null) {
                return requestedExact;
            }
            Sample anyExact = candidates.stream()
                    .filter(sample -> sample.missDistance() <= tolerance)
                    .min(high ? byMissThenHigher : byMissThenLower)
                    .orElse(null);
            if (anyExact != null) {
                return anyExact;
            }
        }
        // 射界外存在横向偏差，沿目标方向投影最远的落点未必最近。
        return candidates.stream().min(high ? byMissThenHigher : byMissThenLower).orElse(null);
    }

    private static boolean signsDiffer(double a, double b) {
        return a == 0.0D || b == 0.0D || Math.signum(a) != Math.signum(b);
    }

    /** 预测落点允许的水平误差，单位格。 */
    public static double solutionTolerance(double targetDistance) {
        return Mth.clamp(targetDistance * 0.005D, 2.5D, 8.0D);
    }
}
