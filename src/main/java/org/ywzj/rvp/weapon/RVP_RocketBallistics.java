package org.ywzj.rvp.weapon;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.ext.VehicleRocketWeaponDataExt;
import org.ywzj.rvp.util.RVP_PredictionTerrain;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_PropulsionMath;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileWorldAccess;
import org.ywzj.rvp.weapon.core.RVP_AimContexts;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.physics.RVP_UnguidedBallisticMath;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_QuadraticAirDrag;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.weapon.VehicleWeaponIndex;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.weapon.data.VehicleRocketWeaponData;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.physics.PhysicsEngine;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.pojo.AimContext;
import org.ywzj.vehicle.vehicle.pojo.Bolt;

import java.util.ArrayList;
import java.util.List;

public final class RVP_RocketBallistics {
    public static final int DEFAULT_PREDICTION_TICK = 240;
    public static final int ARTILLERY_PREDICTION_TICK = 1200;
    private static final int MIN_SUBSTEP = 2;
    private static final int MAX_SUBSTEP = 8;
    private static final double SUBSTEP_SPEED_SCALE = 6.0D;

    private RVP_RocketBallistics() {}

    public static boolean supportsArtilleryMap(RVP_WeaponData data) {
        if (!data.getMiscData().isArtilleryMap()) {
            return false;
        }
        return switch (data.getWeaponKind()) {
            case ROCKET, BOMB, MACHINEGUN -> true;
            default -> false;
        };
    }

    public record Params(double velocity, double gravity, double drag, int predictionTick) {}
    /** 预测器当前运动状态；currentSpeed 是上一子步的当前速率，不是历史峰值。 */
    private record RvpState(Vec3 velocity, Vec3 lookDir, double currentSpeed, double secondPulseStartTick) {}

    @FunctionalInterface
    public interface TerrainHeightResolver {
        @Nullable Integer resolve(int worldX, int worldZ);
    }

    @Nullable
    public static Params resolve(ResourceLocation weaponId) {
        if (weaponId == null) {
            return null;
        }
        VehicleWeaponIndex<?, ?> index = CommonAssetsManager.vehicleWeaponManager().getIndex(weaponId).orElse(null);
        if (index == null || !(index.data() instanceof VehicleRocketWeaponData data)) {
            return null;
        }
        return resolve(data);
    }

    @Nullable
    public static Params resolve(VehicleRocketWeaponData data) {
        if (!(data instanceof VehicleRocketWeaponDataExt ext) || !ext.ywzj_rvp$isBallisticEnabled()) {
            return null;
        }
        int predictionTick = Math.max(1, ext.ywzj_rvp$getBallisticPredictionTick());
        return new Params(
                Math.max(0.01, data.getVelocity()),
                Math.max(0.0, ext.ywzj_rvp$getBallisticGravity()),
                Math.max(0.0, ext.ywzj_rvp$getBallisticDrag()),
                predictionTick
        );
    }

    @Nullable
    public static Vec3 computeWeaponImpact(Level level, WeaponUnit weaponUnit, Vec3 vehicleVelocity, VehicleRocketWeaponData data, @Nullable Entity clipEntity) {
        Params params = resolve(data);
        if (params == null) {
            return null;
        }
        return computeWeaponImpact(level, weaponUnit, vehicleVelocity, params, clipEntity);
    }

    @Nullable
    public static Vec3 computeWeaponImpact(Level level, WeaponUnit weaponUnit, Vec3 vehicleVelocity, RVP_WeaponData data, @Nullable Entity clipEntity) {
        return computeWeaponImpact(level, weaponUnit, vehicleVelocity, data, clipEntity, resolvePredictionTick(data));
    }

    @Nullable
    public static Vec3 computeWeaponImpact(Level level, WeaponUnit weaponUnit, Vec3 vehicleVelocity,
                                           RVP_WeaponData data, @Nullable Entity clipEntity, int predictionTick) {
        return computeWeaponImpact(level, weaponUnit, vehicleVelocity, data, clipEntity, predictionTick,
                null, null);
    }

    @Nullable
    public static Vec3 computeArtilleryWeaponImpact(Level level, WeaponUnit weaponUnit, Vec3 vehicleVelocity,
                                                    RVP_WeaponData data, @Nullable Entity clipEntity,
                                                    double targetGroundY,
                                                    @Nullable TerrainHeightResolver terrainHeightResolver) {
        return computeWeaponImpact(level, weaponUnit, vehicleVelocity, data, clipEntity,
                ARTILLERY_PREDICTION_TICK, targetGroundY, terrainHeightResolver);
    }

    @Nullable
    private static Vec3 computeWeaponImpact(Level level, WeaponUnit weaponUnit, Vec3 vehicleVelocity,
                                            RVP_WeaponData data, @Nullable Entity clipEntity,
                                            int predictionTick, @Nullable Double fallbackGroundY,
                                            @Nullable TerrainHeightResolver terrainHeightResolver) {
        List<AimContext> contexts = weaponUnit.aimContexts();
        if (contexts.isEmpty()) {
            contexts = List.of(weaponUnit.aimContext());
        }
        if (contexts.isEmpty()) {
            return null;
        }
        // 多挂点火箭巢：先把发射原点与方向平均成一个，再只解算一次；
        // 左右翼相隔越远，逐点解算后平均落点与真实弹道的偏差越大。
        if (data.isCcipAverageLaunchPoints() && contexts.size() > 1) {
            return computeAimContextImpact(level, averageContexts(contexts), vehicleVelocity, data, clipEntity,
                    predictionTick, fallbackGroundY, terrainHeightResolver);
        }
        int nextIndex = resolveCurrentBoltIndex(weaponUnit, contexts.size());
        Vec3 selected = computeAimContextImpact(
                level, contexts.get(nextIndex), vehicleVelocity, data, clipEntity, predictionTick,
                fallbackGroundY, terrainHeightResolver);
        if (selected != null || contexts.size() == 1) {
            return selected;
        }
        List<Vec3> impacts = new ArrayList<>();
        for (AimContext context : contexts) {
            Vec3 impact = computeAimContextImpact(
                    level, context, vehicleVelocity, data, clipEntity, predictionTick,
                    fallbackGroundY, terrainHeightResolver);
            if (impact != null) {
                impacts.add(impact);
            }
        }
        return averageImpact(impacts);
    }

    @Nullable
    public static Vec3 computeWeaponImpact(Level level, WeaponUnit weaponUnit, Vec3 vehicleVelocity, Params params, @Nullable Entity clipEntity) {
        List<AimContext> contexts = weaponUnit.aimContexts();
        if (contexts.isEmpty()) {
            contexts = List.of(weaponUnit.aimContext());
        }
        if (contexts.isEmpty()) {
            return null;
        }
        if (weaponUnit.getFiringMode() == WeaponUnitData.FiringMode.SALVO || contexts.size() > 1) {
            List<Vec3> impacts = new ArrayList<>();
            for (AimContext context : contexts) {
                Vec3 impact = computeAimContextImpact(level, context, vehicleVelocity, params, clipEntity);
                if (impact != null) {
                    impacts.add(impact);
                }
            }
            return averageImpact(impacts);
        }
        int nextIndex = resolveCurrentBoltIndex(weaponUnit, contexts.size());
        return computeAimContextImpact(level, contexts.get(nextIndex), vehicleVelocity, params, clipEntity);
    }

    /**
     * 把多个 cube 发射点合并成一个平均发射点：原点取算术平均，方向按首点做环绕差后取平均。
     */
    public static AimContext averageContexts(List<AimContext> contexts) {
        AimContext first = contexts.get(0);
        Vec3 fromSum = Vec3.ZERO;
        double xRot = 0.0D;
        double yRot = 0.0D;
        for (AimContext context : contexts) {
            fromSum = fromSum.add(RVP_AimContexts.muzzle(context));
            xRot += Mth.wrapDegrees(context.direction.x - first.direction.x);
            yRot += Mth.wrapDegrees(context.direction.y - first.direction.y);
        }
        int count = contexts.size();
        AimContext average = new AimContext();
        average.from = fromSum.scale(1.0D / count);
        average.direction = new Vec2((float) (first.direction.x + xRot / count),
                (float) (first.direction.y + yRot / count));
        return average;
    }

    @Nullable
    public static Vec3 computeImpact(Level level, Vec3 startPos, Vec3 startVelocity, Params params, @Nullable Entity clipEntity) {
        Vec3 pos = startPos;
        Vec3 velocity = startVelocity;
        var preview = RVP_PredictionTerrain.forLevel(level);
        for (int i = 0; i < params.predictionTick(); i++) {
            int subStep = resolveSubStepCount(velocity.length());
            double dt = 1.0D / subStep;
            for (int sub = 0; sub < subStep; sub++) {
                Vec3 nextPos = pos.add(velocity.scale(dt));
                BlockHitResult hit = level.clip(new ClipContext(pos, nextPos, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, clipEntity));
                Vec3 impact = hit.getType() == HitResult.Type.BLOCK ? hit.getLocation() : null;
                if (preview != null) impact = preview.impact(level, pos, nextPos, impact);
                if (impact != null) return impact;
                pos = nextPos;
                velocity = stepVelocity(velocity, params, dt);
                if (pos.y < level.getMinBuildHeight() - 16) {
                    return null;
                }
            }
        }
        return null;
    }

    @Nullable
    public static Vec3 computeImpact(Level level, Vec3 startPos, Vec3 startVelocity, Vec3 startLookDir,
                                     RVP_WeaponData data, @Nullable Entity clipEntity) {
        return computeImpact(level, startPos, startVelocity, startLookDir, data, clipEntity,
                resolvePredictionTick(data));
    }

    @Nullable
    public static Vec3 computeImpact(Level level, Vec3 startPos, Vec3 startVelocity, Vec3 startLookDir,
                                     RVP_WeaponData data, @Nullable Entity clipEntity, int predictionTick) {
        return computeImpact(level, startPos, startVelocity, startLookDir, data, clipEntity,
                predictionTick, null);
    }

    /**
     * Artillery prediction must keep working beyond the client's loaded chunks. Loaded terrain still
     * wins, while the designated ground height provides a flat-plane fallback for unloaded terrain.
     */
    @Nullable
    public static Vec3 computeArtilleryImpact(Level level, Vec3 startPos, Vec3 startVelocity,
                                              Vec3 startLookDir, RVP_WeaponData data,
                                              @Nullable Entity clipEntity, int predictionTick,
                                              double targetGroundY,
                                              @Nullable TerrainHeightResolver terrainHeightResolver) {
        return computeImpact(level, startPos, startVelocity, startLookDir, data, clipEntity,
                predictionTick, targetGroundY, terrainHeightResolver);
    }

    @Nullable
    private static Vec3 computeImpact(Level level, Vec3 startPos, Vec3 startVelocity, Vec3 startLookDir,
                                      RVP_WeaponData data, @Nullable Entity clipEntity, int predictionTick,
                                      @Nullable Double fallbackGroundY) {
        return computeImpact(level, startPos, startVelocity, startLookDir, data, clipEntity,
                predictionTick, fallbackGroundY, null);
    }

    @Nullable
    private static Vec3 computeImpact(Level level, Vec3 startPos, Vec3 startVelocity, Vec3 startLookDir,
                                      RVP_WeaponData data, @Nullable Entity clipEntity, int predictionTick,
                                      @Nullable Double fallbackGroundY,
                                      @Nullable TerrainHeightResolver terrainHeightResolver) {
        // 服务端炮兵预测复用只读地形视图，射线和相邻方块形状查询都不触发同步加载。
        BlockGetter terrain = level instanceof ServerLevel server && fallbackGroundY != null
                ? RVP_VirtualMissileWorldAccess.loadedTerrain(server) : level;
        var preview = RVP_PredictionTerrain.forLevel(level);
        int minBuildHeight = level.getMinBuildHeight();
        return trace(startPos, startVelocity, startLookDir, data, predictionTick, minBuildHeight, (pos, segmentEnd) -> {
            BlockHitResult hit = terrain.clip(new ClipContext(pos, segmentEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, clipEntity));
            Vec3 impact = hit.getType() == HitResult.Type.BLOCK ? hit.getLocation() : null;
            if (preview != null) impact = preview.impact(level, pos, segmentEnd, impact);
            if (impact != null) return impact;
            Vec3 cachedTerrainImpact = intersectCachedTerrain(pos, segmentEnd, terrainHeightResolver);
            if (cachedTerrainImpact != null && (preview == null || !preview.hasTerrain(level, cachedTerrainImpact))) {
                return cachedTerrainImpact;
            }
            Vec3 fallbackImpact = intersectDescendingGroundPlane(pos, segmentEnd, fallbackGroundY, minBuildHeight);
            if (fallbackImpact != null && (preview == null || !preview.hasTerrain(level, fallbackImpact))) {
                int x = Mth.floor(fallbackImpact.x), z = Mth.floor(fallbackImpact.z);
                // 客户端须查询区块源。缺少已加载地形和地图高度时才按目标平面回退。
                if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)
                        && (terrainHeightResolver == null || terrainHeightResolver.resolve(x, z) == null)) {
                    return fallbackImpact;
                }
            }
            return null;
        });
    }

    /** 计算无障碍平地包络，仅替换碰撞查询，不加载区块。 */
    @Nullable
    public static Vec3 flatImpact(Vec3 origin, Vec3 velocity, Vec3 direction, RVP_WeaponData data, double groundY) {
        return trace(origin, velocity, direction, data, ARTILLERY_PREDICTION_TICK, Integer.MIN_VALUE + 16,
                (from, to) -> intersectDescendingGroundPlane(from, to, groundY, Integer.MIN_VALUE));
    }

    @FunctionalInterface
    private interface SegmentHit {
        /** 返回本段最先遇到的碰撞点，没有相交时返回空。 */
        @Nullable Vec3 intersect(Vec3 from, Vec3 to);
    }

    /** 共用逐刻飞行、寿命和自毁距离。先检查当前线段，再按实体运动顺序推进。 */
    @Nullable
    private static Vec3 trace(Vec3 startPos, Vec3 startVelocity, Vec3 startLookDir, RVP_WeaponData data,
                              int predictionTick, int minBuildHeight, SegmentHit collision) {
        Vec3 pos = startPos;
        Vec3 lookDir = startLookDir.lengthSqr() > 1.0E-6 ? startLookDir.normalize() : Vec3.ZERO;
        RvpState state = new RvpState(startVelocity, lookDir, Math.max(startVelocity.length(), 0.01), -1.0D);
        boolean cannon = data.getWeaponKind() == RVP_EnumWeaponKind.MACHINEGUN;
        boolean ballisticRocket = !data.usesPropulsion() && data.getWeaponKind() == RVP_EnumWeaponKind.ROCKET
                && !data.getProjectileData().isConstantSpeed();
        int maxTicks = cannon || ballisticRocket ? Math.min(predictionTick, data.getLife() + 1) : predictionTick;
        double cannonRange = cannon ? data.getProjectileData().resolveSelfDestructDistance(data.getWeaponKind()) : 0;
        double cannonTravel = 0;
        for (int tick = 0; tick < Math.max(maxTicks, 1); tick++) {
            // RVP_BaseBullet performs tickHit() before tickMotion(); collision must use the
            // current velocity, then physics advances the projectile for the next tick.
            Vec3 segmentEnd = pos.add(state.velocity());
            Vec3 impact = collision.intersect(pos, segmentEnd);
            if (impact != null) return impact;
            if (cannon) {
                // 机枪弹先按当前速度移动，再施加全轴阻力和重力。复用真实弹体的步进。
                var step = RVP_UnguidedBallisticMath.stepCannon(
                        pos, state.velocity(), data.getCannonFriction(), data.getCannonGravity());
                cannonTravel += pos.distanceTo(step.position());
                if (cannonRange > 0 && cannonTravel >= cannonRange) {
                    return null;
                }
                pos = step.position();
                state = new RvpState(step.velocity(), lookDir, step.velocity().length(), -1.0D);
            } else if (ballisticRocket) {
                var step = RVP_UnguidedBallisticMath.stepProjectile(pos, state.velocity(), data);
                pos = step.position();
                state = new RvpState(step.velocity(), lookDir, step.velocity().length(), -1.0D);
            } else {
                state = stepVelocity(state, data, tick + 1.0D, 1.0D, pos.y);
                pos = pos.add(state.velocity());
            }
            if (pos.y < minBuildHeight - 16) {
                return null;
            }
        }
        return null;
    }

    @Nullable
    static Vec3 intersectCachedTerrain(Vec3 from, Vec3 to,
                                       @Nullable TerrainHeightResolver terrainHeightResolver) {
        if (from == null || to == null || terrainHeightResolver == null || to.y >= from.y) {
            return null;
        }
        double horizontalLength = Math.hypot(to.x - from.x, to.z - from.z);
        int steps = Mth.clamp((int) Math.ceil(horizontalLength / 2.0D), 1, MAX_SUBSTEP);
        Vec3 previous = from;
        Integer previousHeight = terrainHeightResolver.resolve(Mth.floor(from.x), Mth.floor(from.z));
        for (int step = 1; step <= steps; step++) {
            double t = step / (double) steps;
            Vec3 current = from.add(to.subtract(from).scale(t));
            Integer currentHeight = terrainHeightResolver.resolve(Mth.floor(current.x), Mth.floor(current.z));
            if (currentHeight != null && current.y <= currentHeight) {
                if (previousHeight != null && previous.y > previousHeight) {
                    double previousClearance = previous.y - previousHeight;
                    double currentClearance = current.y - currentHeight;
                    double denominator = previousClearance - currentClearance;
                    double hitT = denominator > 1.0E-9D
                            ? Mth.clamp(previousClearance / denominator, 0.0D, 1.0D)
                            : 1.0D;
                    Vec3 interpolated = previous.add(current.subtract(previous).scale(hitT));
                    return new Vec3(interpolated.x, Mth.lerp(hitT, previousHeight, currentHeight), interpolated.z);
                }
                return new Vec3(current.x, currentHeight, current.z);
            }
            previous = current;
            previousHeight = currentHeight;
        }
        return null;
    }

    @Nullable
    static Vec3 intersectDescendingGroundPlane(Vec3 from, Vec3 to, @Nullable Double groundY, int minBuildHeight) {
        // 战术地图缺少区块和高度缓存时返回维度下界。该占位值不能作为地表参与落点解算。
        if (groundY == null || groundY <= minBuildHeight || from == null || to == null || to.y >= from.y
                || from.y < groundY || to.y > groundY) {
            return null;
        }
        double dy = to.y - from.y;
        if (Math.abs(dy) <= 1.0E-9D) {
            return null;
        }
        double t = Mth.clamp((groundY - from.y) / dy, 0.0D, 1.0D);
        return from.add(to.subtract(from).scale(t));
    }

    public static Vec3 stepVelocity(Vec3 velocity, Params params) {
        return stepVelocity(velocity, params, 1.0D);
    }

    public static Vec3 stepVelocity(Vec3 velocity, Params params, double dt) {
        Vec3 next = velocity.add(0.0, -params.gravity() * dt, 0.0);
        if (params.drag() <= 0.0) {
            return next;
        }
        double speed = next.length();
        if (speed <= 1.0E-6) {
            return next;
        }
        double nextSpeed = Math.max(0.0, speed - params.drag() * dt);
        return next.scale(nextSpeed / speed);
    }

    @Nullable
    private static Vec3 computeAimContextImpact(Level level, AimContext aimContext, Vec3 vehicleVelocity, Params params, @Nullable Entity clipEntity) {
        Vec2 direction = aimContext.direction;
        Vec3 launchVelocity = VectorUtil.rotToVec(direction.x, direction.y).normalize().scale(params.velocity()).add(vehicleVelocity);
        return computeImpact(level, RVP_AimContexts.muzzle(aimContext), launchVelocity, params, clipEntity);
    }

    @Nullable
    private static Vec3 computeAimContextImpact(Level level, AimContext aimContext, Vec3 vehicleVelocity,
                                                RVP_WeaponData data, @Nullable Entity clipEntity) {
        return computeAimContextImpact(level, aimContext, vehicleVelocity, data, clipEntity,
                resolvePredictionTick(data));
    }

    @Nullable
    private static Vec3 computeAimContextImpact(Level level, AimContext aimContext, Vec3 vehicleVelocity,
                                                RVP_WeaponData data, @Nullable Entity clipEntity,
                                                int predictionTick) {
        return computeAimContextImpact(level, aimContext, vehicleVelocity, data, clipEntity,
                predictionTick, null, null);
    }

    @Nullable
    private static Vec3 computeAimContextImpact(Level level, AimContext aimContext, Vec3 vehicleVelocity,
                                                RVP_WeaponData data, @Nullable Entity clipEntity,
                                                int predictionTick, @Nullable Double fallbackGroundY,
                                                @Nullable TerrainHeightResolver terrainHeightResolver) {
        Vec2 direction = aimContext.direction;
        Vec3 lookDir = VectorUtil.rotToVec(direction.x, direction.y).normalize();
        Vec3 launchVelocity = lookDir.scale(data.resolveMuzzleSpeed(data.getWeaponKind()));
        if (data.isInheritVehicleVelocity()) {
            launchVelocity = launchVelocity.add(vehicleVelocity);
        }
        return computeImpact(level, RVP_AimContexts.muzzle(aimContext), launchVelocity, lookDir,
                data, clipEntity, predictionTick, fallbackGroundY, terrainHeightResolver);
    }

    private static int resolveCurrentBoltIndex(WeaponUnit weaponUnit, int size) {
        if (size <= 1) {
            return 0;
        }
        List<Bolt> bolts = weaponUnit.getBolts();
        Bolt currentBolt = weaponUnit.getCurrentBolt();
        int index = bolts.indexOf(currentBolt);
        if (index < 0) {
            return 0;
        }
        return Math.min(index, size - 1);
    }

    @Nullable
    private static Vec3 averageImpact(List<Vec3> impacts) {
        if (impacts.isEmpty()) {
            return null;
        }
        double x = impacts.stream().mapToDouble(pos -> pos.x).average().orElse(0.0);
        double y = impacts.stream().mapToDouble(pos -> pos.y).average().orElse(0.0);
        double z = impacts.stream().mapToDouble(pos -> pos.z).average().orElse(0.0);
        return new Vec3(x, y, z);
    }

    private static int resolvePredictionTick(RVP_WeaponData data) {
        return Math.max(DEFAULT_PREDICTION_TICK, 1);
    }

    private static RvpState stepVelocity(RvpState state, RVP_WeaponData data,
                                         double tickTime, double dt, double altitude) {
        Vec3 velocity = state.velocity();
        Vec3 lookDir = state.lookDir();
        double currentSpeed = Math.max(state.currentSpeed(), velocity.length());
        double secondPulseStartTick = state.secondPulseStartTick();
        if (data.usesPropulsion()) {
            int ignition = data.getResolvedIgnitionDelayTick();
            if (tickTime >= ignition) {
                if (data.getProjectileData().isRotateToMotion() && velocity.lengthSqr() > 1.0E-6) {
                    lookDir = velocity.normalize();
                }
                double motorTick = tickTime - ignition;
                float burn1 = data.getResolvedMotorBurnTime();
                boolean burning1 = motorTick <= burn1;
                boolean burning2 = false;
                if (!burning1 && data.getProjectileData().usesSecondPulse()) {
                    float speedThreshold = data.getProjectileData().getResolvedSecondPulseTriggerSpeed();
                    if (secondPulseStartTick < 0 && speedThreshold > 0f && velocity.length() <= speedThreshold) {
                        secondPulseStartTick = tickTime;
                    }
                    if (secondPulseStartTick >= 0) {
                        double t2 = tickTime - secondPulseStartTick;
                        burning2 = t2 >= 0 && t2 <= data.getProjectileData().getResolvedSecondPulseBurnTime();
                    }
                }
                // 调用本项目推进工具：预测统一解析主燃烧、第二脉冲和滑翔阶段的推力与质量。
                RVP_PropulsionMath.MotorState motorState = RVP_PropulsionMath.resolveMotorState(
                        data.getProjectileData(), (int) motorTick, burning2);
                if (motorState.burning()) {
                    // 调用本项目推进工具：沿当前朝向并按预测子步比例积分推力。
                    velocity = RVP_PropulsionMath.applyThrust(velocity, lookDir, motorState, dt);
                }
                // 调用本项目统一空气阻力工具：预测按当前位置高度倍率和积分子步时长扣速。
                velocity = RVP_QuadraticAirDrag.apply(velocity, data.getResolvedDragCoefficient(), motorState.mass(),
                        data.getProjectileData().resolveAltitudeDragFactor(altitude), dt);
                velocity = applyGravity(velocity, data, dt);
                velocity = clampSpeed(velocity, data);
                if (data.getProjectileData().isRotateToMotion() && velocity.lengthSqr() > 1.0E-6) {
                    lookDir = velocity.normalize();
                }
            }
            return new RvpState(velocity, lookDir, Math.max(velocity.length(), 0.01D), secondPulseStartTick);
        }

        velocity = velocity.add(0.0, data.getGravity() * dt, 0.0);
        velocity = applyMchHorizontalDrag(velocity, data.getDragInAir(), dt);
        if (data.getProjectileData().isConstantSpeed() && velocity.lengthSqr() > 1.0E-6) {
            velocity = velocity.normalize().scale(Math.max(currentSpeed, 0.01D));
        }
        velocity = clampSpeed(velocity, data);
        if (data.getProjectileData().isRotateToMotion() && velocity.lengthSqr() > 1.0E-6) {
            lookDir = velocity.normalize();
        }
        return new RvpState(velocity, lookDir, Math.max(velocity.length(), 0.01D), secondPulseStartTick);
    }

    private static Vec3 applyGravity(Vec3 velocity, RVP_WeaponData data, double dt) {
        float gravity = data.getGravity();
        if (gravity != 0f) {
            return velocity.add(0.0, gravity * dt, 0.0);
        }
        return velocity.add(0.0, -PhysicsEngine.G * dt, 0.0);
    }

    private static Vec3 applyMchHorizontalDrag(Vec3 velocity, float drag, double dt) {
        if (drag <= 0f) {
            return velocity;
        }
        double speed = velocity.length();
        if (speed <= 1.0E-6) {
            return velocity;
        }
        double dirX = velocity.x / speed;
        double dirZ = velocity.z / speed;
        return new Vec3(
                velocity.x - dirX * drag * dt,
                velocity.y,
                velocity.z - dirZ * drag * dt
        );
    }

    private static int resolveSubStepCount(double speedPerTick) {
        int bySpeed = (int) Math.ceil(Math.max(speedPerTick, 0.0D) / SUBSTEP_SPEED_SCALE);
        return Math.max(MIN_SUBSTEP, Math.min(MAX_SUBSTEP, bySpeed));
    }

    private static Vec3 clampSpeed(Vec3 velocity, RVP_WeaponData data) {
        double speed = velocity.length();
        if (speed <= 1.0E-6) {
            return velocity;
        }
        float min = data.getProjectileData().getMinSpeed();
        float max = data.getProjectileData().getMaxSpeed();
        if (max > 0f && min > 0f && min > max) {
            min = 0f;
        }
        if (max > 0f && speed > max) {
            return velocity.normalize().scale(max);
        }
        if (min > 0f && speed < min) {
            return velocity.normalize().scale(min);
        }
        return velocity;
    }
}
