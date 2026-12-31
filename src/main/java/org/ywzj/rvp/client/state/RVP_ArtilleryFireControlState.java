package org.ywzj.rvp.client.state;

import org.ywzj.rvp.artillery.RVP_ArtillerySolver;
import org.ywzj.rvp.artillery.RVP_ArtillerySolver.Context;
import org.ywzj.rvp.artillery.RVP_ArtillerySolver.Solution;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.rvp.client.RVP_ClientEvents;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.client.screen.RVP_TacticalMapScreen;
import org.ywzj.rvp.client.map.RVP_TacticalMapCache;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.pojo.Bolt;
import java.util.IdentityHashMap;
import java.util.Map;

/** 共用本车和母车的本地解算，只有本车直接驱动玩家操作站。 */
public final class RVP_ArtilleryFireControlState {

    public enum TrajectoryMode {
        HIGH,
        LOW
    }

    private static final int RESOLVE_INTERVAL_TICK = 8;
    private static final int HOVER_RESOLVE_INTERVAL_TICK = 2;
    /** 偏航轴进入该误差范围后，才允许俯仰轴追踪最新弹道解。 */
    static final float YAW_REACHED_TOLERANCE_DEG = 0.5F;

    @Nullable
    private static Vec3 designatedTarget;
    /** 仅当当前指定点来自个人 GPS 时屏蔽悬停和鼠标改炮。 */
    private static boolean followingGPS;
    /** 绑定本次解算的母车，防止切回本车或换子机时沿用旧目标。 */
    @Nullable private static RVP_RemoteArtilleryClient remote;
    @Nullable
    private static Solution solution;
    @Nullable
    private static Vec3 currentImpact;
    /** 当前本地地图的单次手动开火请求。 */
    private static final RVP_ArtillerySolver.PendingFire FIRE = new RVP_ArtillerySolver.PendingFire();
    /** 地图目标或弹道模式每次变化时递增，用于识别解算结果是否仍对应最新输入。 */
    private static long targetRevision;
    private static int designatedVehicleId = Integer.MIN_VALUE;
    @Nullable
    private static ResourceLocation designatedWeaponId;
    private static int lastResolveTick = Integer.MIN_VALUE;
    @Nullable
    private static Vec3 lastSolveVehiclePos;
    @Nullable
    private static Vec3 lastSolveVehicleVelocity;
    /** 记录上次解算时实际使用的发射口。 */
    @Nullable
    private static Bolt lastSolveBolt;
    private static TrajectoryMode trajectoryMode = TrajectoryMode.HIGH;
    /** 控制“先偏航、后俯仰”的纯状态门，独立于具体武器站，便于单元测试。 */
    private static final PitchGate PITCH_GATE = new PitchGate();
    /** 进入偏航等待阶段时，各武器站捕获的当前实际俯仰角。 */
    private static final Map<WeaponUnit, Float> LOCKED_PITCHES = new IdentityHashMap<>();
    /** 当前门控所属载具，防止换车后复用旧俯仰锁。 */
    private static int aimVehicleId = Integer.MIN_VALUE;
    /** 当前门控所属武器，防止切换弹种后复用旧俯仰锁。 */
    @Nullable
    private static ResourceLocation aimWeaponId;
    /** 当前门控所属水平转台实例。 */
    @Nullable
    private static WeaponUnit aimYawUnit;
    /** 当前门控所属实际发射武器站实例。 */
    @Nullable
    private static WeaponUnit aimLaunchUnit;

    /** 仅保留当前地图的配置。用实际部件与炮闩区分换装、重载资源和同车不同出膛口。 */
    private record RangeKey(WeaponUnit station, RVP_ArtillerySolver.Limits limits,
                            RVP_WeaponData data, Bolt bolt, int altitude) {}
    /** 当前射程使用的输入。退出地图或失去炮位时释放。 */
    @Nullable private static RangeKey rangeKey;
    /** 当前帧的射程和朝向，收放时保留灰色预览。 */
    @Nullable private static Sector sector;
    /** 与上次真正解算时的姿态比较，细小变化可累积，静止抖动不会反复重算。 */
    @Nullable private static Attitude lastSolveRotation;

    /** 车身三轴欧拉角，单位度。坡度变化使用母车姿态同步的精度。 */
    record Attitude(float pitch, float yaw, float roll) {
        boolean changed(float x, float y, float z) {
            return Math.abs(Mth.wrapDegrees(x - pitch)) >= 0.01F
                    || Math.abs(Mth.wrapDegrees(y - yaw)) > 0.25F
                    || Math.abs(Mth.wrapDegrees(z - roll)) >= 0.01F;
        }
    }

    /** 地图只读快照。米、世界偏航、局部左/右限位、发射架实际世界方向以及展开状态。 */
    public record Sector(double range, float heading, float left, float right, float direction, boolean deployed) {}

    @Nullable
    public static Sector sector() {
        return sector;
    }

    /** 仅在配置或炮口变化时重算平地半径。每刻从实际转台取朝向，不按地图缩放或鼠标位置重算。 */
    private static void updateSector(@Nullable Context mount) {
        if (mount == null) {
            rangeKey = null;
            sector = null;
            return;
        }
        var limits = RVP_ArtillerySolver.limits(mount);
        WeaponUnit turn = mount.yawUnit();
        RangeKey key = new RangeKey(mount.launchUnit(), limits, mount.data(),
                mount.bolt(), mount.vehicle().getBlockY());
        boolean changed = !key.equals(rangeKey);
        double radius = changed ? RVP_ArtillerySolver.flatRange(mount, limits) : sector.range();
        if (changed) {
            // 切换装备后不得向新装备转移上一项未完成的请求。
            if (rangeKey != null && rangeKey.data() != key.data()) cancelPendingFire();
            rangeKey = key;
            lastResolveTick = Integer.MIN_VALUE;
        }
        float heading = turn.worldRot(0, turn.yBarrelSelfRot).y;
        float direction = turn.worldRot(0, turn.getYRot() + turn.yBarrelSelfRot).y;
        sector = new Sector(radius, heading, limits.left(), limits.right(), direction, mount.deployed());
    }

    /** 可用性与精确度独立。实际命中优先于平地参考距离，保留下坡超出参考弧的有效解。 */
    public enum Status { UNAVAILABLE, DEPLOYING, SELECT, CALCULATING, OUTSIDE, TOO_FAR, NO_TERRAIN, NO_SOLUTION, HIT }

    public static Status status(double distance) {
        Status state = classify(sector, designatedTarget != null,
                solution != null && solution.targetRevision() == targetRevision ? solution : null, distance);
        // 地图在既无区块又无高度缓存时返回世界下界。不要把未知地形报成弹药不可达。
        if (state == Status.NO_SOLUTION && designatedTarget != null && rangeKey != null
                && designatedTarget.y <= rangeKey.station().getVehicle().level().getMinBuildHeight()) {
            return Status.NO_TERRAIN;
        }
        return state;
    }

    static Status classify(@Nullable Sector area, boolean hasTarget, @Nullable Solution result, double distance) {
        if (area == null) return Status.UNAVAILABLE;
        if (!area.deployed()) return Status.DEPLOYING;
        if (!hasTarget) return Status.SELECT;
        if (result == null) return Status.CALCULATING;
        if (result.exact()) return Status.HIT;
        if (!result.yawReachable()) return Status.OUTSIDE;
        if (area.range() > 0 && distance > area.range() + RVP_ArtillerySolver.solutionTolerance(distance)) {
            return Status.TOO_FAR;
        }
        return Status.NO_SOLUTION;
    }

    private RVP_ArtilleryFireControlState() {}

    public record Snapshot(@Nullable Vec3 target, boolean hasSolution, boolean exact,
                           double elevationDeg, double missDistance) {}

    /**
     * 一次俯仰门控判定的结果。
     *
     * @param lockPitch 当前帧是否保持已捕获的实际俯仰角
     * @param capturePitch 当前帧是否需要首次捕获各武器站的实际俯仰角
     */
    record GateDecision(boolean lockPitch, boolean capturePitch) {}

    /**
     * 只负责决定俯仰是否应锁定，不持有 Minecraft 或本体对象，确保边界行为可直接单测。
     */
    static final class PitchGate {
        /** 上一次处理的地图目标版本。 */
        private long handledRevision = Long.MIN_VALUE;
        /** 当前是否正等待最新解算和偏航到位。 */
        private boolean locked;

        GateDecision update(long revision, boolean movableYaw, boolean latestSolution,
                            float currentYaw, float targetYaw) {
            if (!movableYaw) {
                handledRevision = revision;
                locked = false;
                return new GateDecision(false, false);
            }
            boolean revisionChanged = revision != handledRevision;
            handledRevision = revision;
            boolean yawReached = isYawReached(currentYaw, targetYaw);
            boolean capturePitch = revisionChanged && !locked && (!latestSolution || !yawReached);
            if (revisionChanged && (!latestSolution || !yawReached)) {
                locked = true;
            }
            if (locked && latestSolution && yawReached) {
                locked = false;
            }
            return new GateDecision(locked, capturePitch);
        }

        void reset() {
            handledRevision = Long.MIN_VALUE;
            locked = false;
        }
    }

    public static void designate(Vec3 target) {
        if (followingGPS || target == null) {
            return;
        }
        if (designatedTarget != null && designatedTarget.distanceToSqr(target) <= 0.01D) {
            return;
        }
        designatedTarget = target;
        targetRevision++;
    }

    /** 离开世界或服务端撤权时释放引用，避免结构副本持有旧的 ClientLevel。 */
    static void disconnect() {
        remote = null;
        clear();
    }

    public static void clear() {
        updateSector(null);
        followingGPS = false;
        designatedTarget = null;
        solution = null;
        currentImpact = null;
        cancelPendingFire();
        designatedVehicleId = Integer.MIN_VALUE;
        designatedWeaponId = null;
        lastResolveTick = Integer.MIN_VALUE;
        lastSolveRotation = null;
        lastSolveVehiclePos = null;
        lastSolveVehicleVelocity = null;
        lastSolveBolt = null;
        targetRevision = 0L;
        resetAimGate();
    }

    @Nullable
    public static Vec3 getDesignatedTarget() {
        return designatedTarget;
    }

    public static Snapshot snapshot() {
        Solution current = solution;
        return current == null || current.targetRevision() != targetRevision
                ? new Snapshot(designatedTarget, false, false, 0.0D, Double.POSITIVE_INFINITY)
                : new Snapshot(designatedTarget, true, current.exact(), current.elevationDeg(), current.missDistance());
    }

    public static TrajectoryMode getTrajectoryMode() {
        return trajectoryMode;
    }

    public static void toggleTrajectoryMode() {
        trajectoryMode = trajectoryMode == TrajectoryMode.HIGH
                ? TrajectoryMode.LOW
                : TrajectoryMode.HIGH;
        invalidateSolution();
    }

    static void invalidateSolution() {
        targetRevision++;
        lastResolveTick = Integer.MIN_VALUE;
    }

    @Nullable
    public static Vec3 getCurrentImpact() {
        return currentImpact;
    }

    public static boolean hasPendingFire() {
        return FIRE.active();
    }

    public static void cancelPendingFire() {
        FIRE.cancel();
    }

    public static void requestFire(@Nullable Vec3 point) {
        Context context = resolveContext(LocalVehiclePlayer.instance);
        if (point == null || context == null || remote != null) return;
        requestFire(context, point);
    }

    static void requestFire(Context context, Vec3 point) {
        designate(point);
        FIRE.request(context.vehicle().tickCount);
    }

    /** 地图和普通视角共用同一 GPS 来源，地图关闭不清除个人坐标。 */
    @Nullable
    public static Vec3 gpsTarget() {
        var level = Minecraft.getInstance().level;
        return level == null ? null : RVP_ClientGPSState.latestIn(level.dimension().location());
    }

    public static void tick(Minecraft mc) {
        var controller = RVP_RemoteArtilleryClient.current();
        if (controller != remote) {
            clear();
            remote = controller;
        }
        boolean map = remote != null ? remote.opened()
                : mc.screen instanceof RVP_TacticalMapScreen screen && screen.isArtilleryMode();
        Vec3 gps = gpsTarget();
        Context context = !map && gps == null ? null
                : remote != null ? remote.context() : inspectMount(LocalVehiclePlayer.instance);
        if (context == null) gps = null;
        // 新点和清空都取消旧请求，禁止把上次点击转给新坐标。
        if (followingGPS && gps == null) {
            clear();
            if (remote != null) remote.clearAim();
        }
        if (gps != null && (!followingGPS || !gps.equals(designatedTarget))) {
            cancelPendingFire();
            followingGPS = true;
            designatedTarget = gps;
            targetRevision++;
            lastResolveTick = Integer.MIN_VALUE;
        }
        // 关图后跳过射界预览及实际落点绘制，仅保留 GPS 逆解。
        updateSector(map ? context : null);
        if (!map) {
            currentImpact = null;
            cancelPendingFire();
            if (!followingGPS) return;
        }
        if (context == null || !context.deployed()) {
            // 无有效上下文时重置缓存，防止切回炮兵载具时 contextChanged 误判为 false
            solution = null;
            currentImpact = null;
            cancelPendingFire();
            designatedVehicleId = Integer.MIN_VALUE;
            designatedWeaponId = null;
            lastResolveTick = Integer.MIN_VALUE;
            lastSolveRotation = null;
            lastSolveVehiclePos = null;
            lastSolveVehicleVelocity = null;
            lastSolveBolt = null;
            resetAimGate();
            return;
        }
        if (designatedTarget == null) return;
        refreshSolution(context);
        if (map) {
            // 用同步的真实轴角预测当前落点，不能用目标角代替实际到位。
            currentImpact = RVP_ArtillerySolver.impactForAim(context, context.currentAim(), designatedTarget.y);
        }
        Solution current = solution;
        boolean latest = current != null && current.targetRevision() == targetRevision;
        boolean ready = hasPendingFire() && latest
                && RVP_ArtillerySolver.aligned(context, current, designatedTarget, currentImpact, followingGPS);
        int tick = context.vehicle().tickCount;
        if (remote != null) {
            // 快照会跨刻复用。客户端只核对预测落点，连续四刻到位由服务端按实际转台判断。
            boolean shoot = map && FIRE.forward(tick, ready);
            if (latest && current.predictedImpact() != null) {
                remote.control(tick, current.localYaw(), (float) -current.elevationDeg(), gps, shoot);
            }
        } else if (map && FIRE.consume(tick, ready)) {
            RVP_ClientEvents.fireCurrentWeaponClient();
        }
    }

    private static void refreshSolution(Context context) {
        // 逐槽发射后，车身静止时实际炮口也可能变化。
        Bolt bolt = context.bolt();
        // 重新进入跟踪范围后，同一实体 ID 的客户端计时会从头开始，旧解不能再参与节流。
        boolean contextChanged = context.vehicle().tickCount < lastResolveTick
                || context.vehicle().getId() != designatedVehicleId
                || !context.weaponId().equals(designatedWeaponId) || bolt != lastSolveBolt;
        var vehicle = context.vehicle();
        boolean sourceMoved = lastSolveVehiclePos == null || lastSolveRotation == null
                || lastSolveRotation.changed(vehicle.getXRot(), vehicle.getYRot(), vehicle.getZRot())
                || lastSolveVehiclePos.distanceToSqr(context.vehicle().position()) > 0.0625D
                || lastSolveVehicleVelocity == null
                || lastSolveVehicleVelocity.distanceToSqr(context.vehicle().getDeltaMovement()) > 0.0025D;
        // "无解"的 Solution（missDistance == POSITIVE_INFINITY）不应被节流逻辑跳过，
        // 否则从无人机切回火箭炮时第一次解算失败后会卡在"无解"状态。
        boolean latestSolution = solution != null && solution.targetRevision() == targetRevision;
        boolean hasValidSolution = latestSolution
                && solution.missDistance() < Double.POSITIVE_INFINITY;
        // 有解但不精确（如炮口状态未同步导致 yaw 暂不可达、exact=false）同样需要重试：
        // 专用服务器下网络同步慢，第一次解算常得到非精确解，若当作有效解节流会永久"无解"，
        // 必须切换弹道才强制重解；此处按慢节奏持续重解，待同步完成后自然收敛为精确解。
        boolean hasExactSolution = latestSolution && solution.exact();
        if (!contextChanged && lastResolveTick != Integer.MIN_VALUE) {
            int sinceResolve = context.vehicle().tickCount - lastResolveTick;
            if (!hasValidSolution) {
                if (sinceResolve < HOVER_RESOLVE_INTERVAL_TICK) {
                    return;
                }
            } else if (!hasExactSolution) {
                if (sinceResolve < RESOLVE_INTERVAL_TICK) {
                    return;
                }
            } else if (!sourceMoved) {
                return;
            } else if (sinceResolve < RESOLVE_INTERVAL_TICK) {
                return;
            }
        }
        // 使用与远程母车相同的逆解，保留本地高低弹道偏好。
        boolean high = remote != null ? remote.high() : trajectoryMode == TrajectoryMode.HIGH;
        solution = RVP_ArtillerySolver.solve(context, designatedTarget, targetRevision, high);
        lastSolveRotation = new Attitude(vehicle.getXRot(), vehicle.getYRot(), vehicle.getZRot());
        designatedVehicleId = context.vehicle().getId();
        designatedWeaponId = context.weaponId();
        lastResolveTick = context.vehicle().tickCount;
        lastSolveVehiclePos = context.vehicle().position();
        lastSolveVehicleVelocity = context.vehicle().getDeltaMovement();
        lastSolveBolt = bolt;
    }

    /** 关图后只接管炮架，保留实际视角、测距及落点更新，不修改全局自由视角开关。 */
    public static void updateGPSView(LocalVehiclePlayer local, WeaponUnit sight) {
        for (var part : local.vehicle.getPartUnits()) {
            if (part instanceof WeaponUnit unit) unit.tickHit();
        }
        float x = local.cameraAimRotX, y = local.cameraAimRotY, z = local.cameraAimRotZ;
        if (local.viewType == LocalVehiclePlayer.ViewType.SCOPE
                && sight.getOpticalSightType() != WeaponUnitData.OpticalSightType.NONE) {
            // 调用本体观瞄、测距，不再把镜头方向发送给操作站及其子站。
            local.cameraAimWith(sight);
            local.rangeFinding(sight.aimHitPosition());
        } else {
            if (local.viewType == LocalVehiclePlayer.ViewType.SCOPE) {
                local.switchViewType(LocalVehiclePlayer.ViewType.OPERATOR);
            }
            var player = local.getPlayer();
            local.cameraAimRotX = player.getXRot();
            local.cameraAimRotY = player.getYRot();
            local.cameraAimRotZ = 0;
            if (local.viewType == LocalVehiclePlayer.ViewType.OPERATOR) {
                // 驾驶位保留车身横滚及玩家相对车身的视角，避免清点时镜头跳变。
                var rotation = local.vehicle.rotYXZ();
                var euler = rotation.invert(new org.joml.Quaternionf()).mul(local.cameraRotation())
                        .getEulerAnglesYXZ(new Vector3f());
                local.playerLocalXRot = (float) Math.toDegrees(euler.x);
                local.playerLocalYRot = (float) Math.toDegrees(-euler.y);
                rotation.rotateY(euler.y).rotateX(euler.x).getEulerAnglesYXZ(euler);
                local.cameraAimRotX = (float) Math.toDegrees(euler.x);
                local.cameraAimRotY = (float) Math.toDegrees(-euler.y);
                local.cameraAimRotZ = (float) Math.toDegrees(euler.z);
            }
        }
        // 按最短角度插值，跨越 ±180° 时保持镜头连续。
        local.cameraAimRotXO = local.cameraAimRotX + Mth.wrapDegrees(x - local.cameraAimRotX);
        local.cameraAimRotYO = local.cameraAimRotY + Mth.wrapDegrees(y - local.cameraAimRotY);
        local.cameraAimRotZO = local.cameraAimRotZ + Mth.wrapDegrees(z - local.cameraAimRotZ);
    }

    /** 地图和关图 GPS 都在本体处理视线之前接管。清点后同刻即交回人工操作。 */
    public static boolean applyAutomaticAim(LocalVehiclePlayer player) {
        if (remote != null) return false;
        if (followingGPS && gpsTarget() == null) clear();
        if (!followingGPS && (!(Minecraft.getInstance().screen instanceof RVP_TacticalMapScreen screen) || !screen.isArtilleryMode())) {
            resetAimGate();
            return false;
        }
        Vec3 target = designatedTarget;
        if (target == null) {
            resetAimGate();
            return false;
        }
        Context context = resolveContext(player);
        if (context == null) {
            resetAimGate();
            return false;
        }
        if (aimContextChanged(context)) {
            resetAimGate();
            aimVehicleId = context.vehicle().getId();
            aimWeaponId = context.weaponId();
            aimYawUnit = context.yawUnit();
            aimLaunchUnit = context.launchUnit();
        }

        Solution current = solution;
        boolean latestSolution = current != null
                && current.targetRevision() == targetRevision
                && context.vehicle().getId() == current.vehicleId()
                && context.weaponId().equals(current.weaponId());
        // GPS 暂无有效落点时停在当前角度，不能向直瞄方向转动。
        if (followingGPS && (!latestSolution || current.predictedImpact() == null)) {
            forEachAimUnit(context.operatorUnit(), unit -> {
                if (unit.rotByAim) RVP_ArtillerySolver.applyUnitAim(unit, unit.getXRot(), unit.getYRot());
            });
            return true;
        }
        Vec3 yawAimPoint = latestSolution ? current.aimPoint() : target;
        // 先让水平转台到位。锁俯仰时仍从原操作站遍历，覆盖同属驾驶席的两个子部件。
        var turn = context.yawUnit();
        float targetYaw = latestSolution ? current.localYaw() : reachableYaw(turn, yawAimPoint);
        boolean movableYaw = turn.rotByAim
                && turn.getYRotSpeed() > 0.0F
                && turn.getYRotMax() - turn.getYRotMin() > 1.0E-4F;
        GateDecision decision = PITCH_GATE.update(targetRevision, movableYaw, latestSolution,
                turn.getYRot(), targetYaw);

        if (!movableYaw) {
            LOCKED_PITCHES.clear();
            if (!latestSolution) {
                // 固定挂架没有可等待的偏航轴；解算未完成时保留本体原有视线瞄准行为。
                return false;
            }
            // 固定转台直接提交实际发射站的目标角。
            RVP_ArtillerySolver.applyAngles(context, current.localYaw(), (float) -current.elevationDeg());
            return true;
        }

        if (decision.capturePitch()) {
            captureCurrentPitches(context.operatorUnit());
        }
        if (decision.lockPitch()) {
            applyLockedPitchAim(context.operatorUnit(), yawAimPoint);
            return true;
        }
        LOCKED_PITCHES.clear();
        if (!latestSolution) {
            return true;
        }
        // 偏航到位后再提交发射站的目标俯仰。
        RVP_ArtillerySolver.applyAngles(context, current.localYaw(), (float) -current.elevationDeg());
        return true;
    }

    private static boolean aimContextChanged(Context context) {
        return aimVehicleId != context.vehicle().getId()
                || !context.weaponId().equals(aimWeaponId)
                || aimYawUnit != context.yawUnit()
                || aimLaunchUnit != context.launchUnit();
    }

    private static void resetAimGate() {
        PITCH_GATE.reset();
        LOCKED_PITCHES.clear();
        aimVehicleId = Integer.MIN_VALUE;
        aimWeaponId = null;
        aimYawUnit = null;
        aimLaunchUnit = null;
    }

    private static void captureCurrentPitches(WeaponUnit root) {
        forEachAimUnit(root, unit -> LOCKED_PITCHES.put(unit, unit.getXRot()));
    }

    private static void applyLockedPitchAim(WeaponUnit root, Vec3 yawAimPoint) {
        forEachAimUnit(root, unit -> {
            Float lockedPitch = LOCKED_PITCHES.get(unit);
            if (lockedPitch == null || !unit.rotByAim) {
                return;
            }
            float targetYaw = reachableYaw(unit, yawAimPoint);
            // 复用分轴调炮，偏航到位前只改变水平目标。
            RVP_ArtillerySolver.applyUnitAim(unit, lockedPitch, targetYaw);
        });
    }

    private static void forEachAimUnit(WeaponUnit root, java.util.function.Consumer<WeaponUnit> action) {
        Map<WeaponUnit, Boolean> visited = new IdentityHashMap<>();
        forEachAimUnit(root, action, visited);
    }

    private static void forEachAimUnit(WeaponUnit unit, java.util.function.Consumer<WeaponUnit> action,
                                       Map<WeaponUnit, Boolean> visited) {
        if (unit == null || visited.put(unit, Boolean.TRUE) != null) {
            return;
        }
        action.accept(unit);
        // 调用本体公开的子武器站关系，覆盖与 WeaponUnit.aim 相同的递归瞄准范围。
        for (WeaponUnit child : unit.getSubWeaponUnits()) {
            forEachAimUnit(child, action, visited);
        }
    }

    private static float reachableYaw(WeaponUnit unit, Vec3 worldAimPoint) {
        // 调用本体 aimRot，将世界地图目标转换为当前武器站的局部偏航角。
        float desiredYaw = Mth.wrapDegrees(unit.aimRot(worldAimPoint).y - unit.yBarrelSelfRot);
        float yawMin = unit.getYRotMin() - unit.ySelfRot;
        float yawMax = unit.getYRotMax() - unit.ySelfRot;
        return Mth.clamp(desiredYaw, yawMin, yawMax);
    }

    static boolean isYawReached(float currentYaw, float targetYaw) {
        float delta = (targetYaw - currentYaw) % 360.0F;
        if (delta >= 180.0F) {
            delta -= 360.0F;
        } else if (delta < -180.0F) {
            delta += 360.0F;
        }
        return Math.abs(delta) <= YAW_REACHED_TOLERANCE_DEG;
    }

    @Nullable
    private static Context resolveContext(LocalVehiclePlayer player) {
        Context mount = inspectMount(player);
        return mount != null && mount.deployed() ? mount : null;
    }

    @Nullable
    private static Context inspectMount(LocalVehiclePlayer player) {
        if (player == null || !player.onVehicle()) {
            return null;
        }
        WeaponUnit operatorUnit = player.getWeaponUnit();
        return RVP_ArtillerySolver.inspectMount(player.vehicle, operatorUnit, RVP_ArtilleryFireControlState::terrainHeight);
    }

    /** 本车和遥控母车共用当前维度的高度缓存。已加载区块交给真实碰撞查询。 */
    @Nullable
    static Integer terrainHeight(int x, int z) {
        var level = Minecraft.getInstance().level;
        if (level == null || level.getChunkSource().hasChunk(x >> 4, z >> 4)) return null;
        Integer top = RVP_TacticalMapCache.getCachedHeight(x, z);
        return top == null ? null : top + 1;
    }
}
