package org.ywzj.rvp.entity.projectile;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.ywzj.rvp.debug.RVP_DualPulseDebug;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AeroSteeringModel;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AeroSteeringLimits;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AttackAngleModel;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AttackAngleSolution;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AttackAngleState;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_PropulsionMath;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_QuadraticAirDrag;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.data.RVP_ProjectileData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.physics.PhysicsEngine;

/**
 * 弹道与朝向：直接对齐 {@link org.ywzj.vehicle.entity.weapon.BulletEntity} 与
 * {@link org.ywzj.vehicle.entity.weapon.MissileEntity#tickMove()}，供 RVP 全弹种复用。
 */
public final class RVP_ProjectileMotion {

    private static final double MISSILE_COAST_LERP = 0.2D;

    /** @return 速度方向实际转角，单位度；零速度或非法结果按 0 处理。 */
    public static double velocityTurnAngleDegrees(Vec3 before, Vec3 after) {
        if (before == null || after == null
                || before.lengthSqr() <= 1.0E-12 || after.lengthSqr() <= 1.0E-12) {
            return 0.0;
        }
        double degrees = Math.toDegrees(VectorUtil.angleBetween(before, after));
        if (!Double.isFinite(degrees)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(degrees, 180.0));
    }

    /** 新攻角导弹解除发射姿态锁定后的限角时长，单位 Tick；公开供模拟测试核对同一窗口。 */
    public static final int LAUNCH_TURN_LIMIT_TICKS = 16;
    /** 离架初期的航迹转角上限，单位度/Tick；2.5 度/刻 = 50 度/秒（20 TPS）。 */
    public static final double LAUNCH_TURN_LIMIT_DEG = 2.5;

    /**
     * 临时开关（2026-11-12）：关闭空中载具"叠加式冷发射"修复，回到冷发射窗口内每 Tick
     * 整段替换速度、机头锁定弹射轴的基线行为，供冷发射实机对比测试。恢复修复时改回 {@code true}。
     */
    private static final boolean AIR_COLD_LAUNCH_ADDITIVE_FIX = false;

    private RVP_ProjectileMotion() {}

    /** 只在导弹且显式请求攻角时接管姿态；瞬转豁免由共用参数快照判定。 */
    public static boolean usesAttackAngle(RVP_BaseBullet projectile) {
        if (projectile == null || !projectile.isMissile() || projectile.smartFuseActive) return false;
        // 调用本项目双端配置出口，远程渲染克隆同样可按已同步的武器配置判断姿态门控。
        RVP_WeaponData config = projectile.getResolvedWeaponConfig();
        if (config == null) return false;
        var data = config.getProjectileData();
        // 调用本项目字段访问器，未启用时提前返回，避免在默认运动热路径反复分配快照。
        if (!data.isRvpAeroSteering() || data.getRvpAttackAngleLimitDeg() <= 0.0) return false;
        // 调用本项目数据解析器，区间切换时按当前飞行 Tick 重新判断，不缓存武器 ID。
        Float factor = data.resolveTurningFactor(projectile.getFlightTickCount());
        return data.resolveAeroSteeringLimits(config.getProjectileVelocity(),
                projectile.getY(), factor == null ? 0.5F : factor,
                projectile.getFlightTickCount()).attackAngleEnabled();
    }

    /** 解析实体本刻气动预算，离架初期对使用独立攻角的推进导弹额外限制航迹转角。 */
    public static RVP_AeroSteeringLimits resolveAeroSteeringLimits(RVP_BaseBullet projectile,
            RVP_WeaponData weapon, float turningFactor) {
        // 调用本项目飞行时钟和数据解析器，保留阶段生效的 G、密度和已有转角配置。
        int tick = projectile.getFlightTickCount();
        RVP_ProjectileData data = weapon.getProjectileData();
        RVP_AeroSteeringLimits limits = data.resolveAeroSteeringLimits(
                weapon.getProjectileVelocity(), projectile.getY(), turningFactor, tick);
        if (!projectile.isMissile() || projectile.smartFuseActive || !limits.attackAngleEnabled()
                || !data.usesPropulsion()) {
            return limits;
        }
        // 调用本项目实际点火与冷发射解锁边界，锁定刻不消耗限角窗口，一级燃尽即结束。
        int ignitionTick = resolveMotorIgnitionTick(projectile, weapon);
        int startTick = projectile.getColdLaunchTimeTick() > 0
                ? resolveColdLaunchSteeringStartTick(ignitionTick, data.getColdLaunchSteeringLeadTick()) : 1;
        if (tick < startTick || tick - startTick >= LAUNCH_TURN_LIMIT_TICKS
                || tick - ignitionTick > data.getResolvedMotorBurnTime()) {
            return limits;
        }
        double configured = limits.turnRateLimitDegPerTick();
        if (configured > 0.0 && configured <= LAUNCH_TURN_LIMIT_DEG) return limits;
        return new RVP_AeroSteeringLimits(limits.rvpMaxGs(), limits.turningFactor(), limits.referenceSpeed(),
                limits.densityFactor(), limits.inducedDrag(), LAUNCH_TURN_LIMIT_DEG,
                limits.enabled(), limits.attackAngleLimitDeg());
    }

    /** 写回独立姿态和载荷；返回速度供原制导链在碰撞检测前使用。 */
    public static Vec3 applyAttackAngleSteering(RVP_BaseBullet projectile, Vec3 current,
                                               Vec3 desired, RVP_AeroSteeringLimits limits) {
        if (isPreIgnitionAttitudeLocked(projectile)) {
            // 冷发射锁定期间保持生成时姿态；目标和制导状态仍可刷新。
            return current;
        }
        // 调用双轴状态极点脱离修复：首次有效制导必须先确定目标水平转弯平面，避免任意 yaw=0 产生载具前向偏航。
        projectile.setAttackAngleState(projectile.getAttackAngleState().reanchorPoleYaw(desired));
        // 调用本项目纯数学攻角模型，用同步姿态作为跨 Tick 机体轴。
        RVP_AttackAngleSolution solution = RVP_AttackAngleModel.solve(
                current, projectile.getAttackAngleState(), desired, limits, resolveAttackAngleMass(projectile));
        // 调用统一写回入口，普通制导与 PIP 控制器都只能提交一次姿态及载荷。
        return applyAttackAngleSolution(projectile, solution);
    }

    /** 提交已求解的攻角结果；PIP 的无副作用试算不能调用此方法。 */
    public static Vec3 applyAttackAngleSolution(RVP_BaseBullet projectile, RVP_AttackAngleSolution solution) {
        if (isPreIgnitionAttitudeLocked(projectile)) {
            // 冷发射尚未解锁机动时不提交 PIP/攻角结果，维持弹射轴上的速度和姿态。
            return projectile.getDeltaMovement();
        }
        // 调用统一双轴状态写回，保留极点偏航及角速度，姿态仍走现有同步通道。
        projectile.setAttackAngleState(solution.state());
        // 调用本项目单刻结果入口，让推进读取同一预算，无目标兜底也不会重复积分。
        projectile.recordAeroLoadFactor(solution.loadFactor());
        projectile.recordAttackAngleSolution(solution);
        return solution.velocity();
    }

    /** 读取本 Tick 动力状态供 PIP 反解，绝不在制导试算中触发二脉冲或修改点火时间。 */
    public static RVP_PropulsionMath.MotorState resolvePIPMotorState(RVP_BaseBullet projectile) {
        // 调用本项目状态访问器和纯时序解析入口，与运动阶段使用相同的点火及燃烧边界。
        RVP_WeaponData data = projectile.getRvpData();
        return resolvePIPMotorState(data == null ? null : data.getProjectileData(), projectile.getFlightTickCount(),
                projectile.getColdLaunchTimeTick(), projectile.getSecondPulseStartTick(),
                data != null && isDualPulseSupportedMissile(data), projectile.isSecondPulseExtinguished());
    }

    /** 惯量独立于是否正在燃烧：点火前为满载质量，燃烧中为剩余质量，燃尽为干质量。 */
    public static double resolveAttackAngleMass(RVP_BaseBullet projectile) {
        // 调用配置和飞行时序出口，不在读取质量时触发二脉冲或消耗燃料。
        var config = projectile.getRvpData();
        if (config == null) return 0.0;
        var data = config.getProjectileData();
        int ignition = Math.max(data.getResolvedIgnitionDelayTick(), projectile.getColdLaunchTimeTick());
        // 调用共用惯量质量解析器，与虚拟态使用完全相同的点火前/燃烧中/滑翔质量。
        return RVP_PropulsionMath.resolveAttitudeMass(data, projectile.getFlightTickCount() - ignition);
    }

    /** 可独立回归的动力快照解析；等待二脉冲期间制导继续，但不预判未来点火。 */
    static RVP_PropulsionMath.MotorState resolvePIPMotorState(RVP_ProjectileData data, int flightTick,
            int coldLaunchTick, int secondPulseStartTick, boolean dualPulseSupported) {
        return resolvePIPMotorState(data, flightTick, coldLaunchTick, secondPulseStartTick,
                dualPulseSupported, false);
    }

    /** 可独立回归的动力快照解析；已过载熄火的二段脉冲不再产生推力。 */
    static RVP_PropulsionMath.MotorState resolvePIPMotorState(RVP_ProjectileData data, int flightTick,
            int coldLaunchTick, int secondPulseStartTick, boolean dualPulseSupported,
            boolean secondPulseExtinguished) {
        // 调用本项目推进资格与点火配置，不给无发动机或点火前的弹体虚构推力。
        if (data == null || !data.usesPropulsion()
                || flightTick < Math.max(data.getResolvedIgnitionDelayTick(), coldLaunchTick)) {
            return new RVP_PropulsionMath.MotorState(false, 0.0, 0.0);
        }
        int motorTick = flightTick - Math.max(data.getResolvedIgnitionDelayTick(), coldLaunchTick);
        // 调用本项目二脉冲资格与配置出口，沿用运动阶段的闭区间燃烧窗口。
        boolean secondBurning = motorTick > data.getResolvedMotorBurnTime()
                && dualPulseSupported && data.usesSecondPulse() && !secondPulseExtinguished
                && secondPulseStartTick >= 0 && flightTick >= secondPulseStartTick
                && flightTick - secondPulseStartTick <= data.getResolvedSecondPulseBurnTime();
        // 调用共用推进模型读取曲线推力与燃料质量，控制器和运动阶段不各写一套质量公式。
        return RVP_PropulsionMath.resolveMotorState(data, motorTick, secondBurning);
    }

    /** 丢锁、延迟制导或无目标时仍推进残留攻角，姿态逐步向当前速度回正。 */
    public static void finishAttackAngleGuidance(RVP_BaseBullet projectile) {
        if (isPreIgnitionAttitudeLocked(projectile)) {
            // 冷发射尚未解锁机动时保持生成姿态，解锁后再结算残余攻角。
            return;
        }
        // 调用本项目门控和单步标记，确保每个真实飞行 Tick 最多求解一次。
        if (!usesAttackAngle(projectile)) {
            // 调用状态清理出口，离开攻角区间后不能遗留角动量给下一次启用。
            projectile.resetAttackAngleRates();
            return;
        }
        if (projectile.hasAttackAngleApplied()) return;
        var data = projectile.rvpData.getProjectileData();
        Float factor = data.resolveTurningFactor(projectile.getFlightTickCount());
        // 调用本项目实体气动预算，丢锁或制导尚未开始时的残余攻角也遵守离架限角。
        RVP_AeroSteeringLimits limits = resolveAeroSteeringLimits(
                projectile, projectile.rvpData, factor == null ? 0.5F : factor);
        Vec3 velocity = projectile.getDeltaMovement();
        // 调用本项目实体适配器，保留独立姿态并按残余攻角转向。
        projectile.setDeltaMovement(applyAttackAngleSteering(projectile, velocity, velocity, limits));
    }

    /** 干扰强制改变速度后，在制导修正前记录实际攻角，防止大载荷被后续小修正覆盖。 */
    public static void recordAttackAngleDeflection(RVP_BaseBullet projectile) {
        // 调用本项目门控，普通弹继续沿用自己的干扰行为。
        if (!usesAttackAngle(projectile)) return;
        // 调用本项目攻角载荷测量和载荷合并入口，本函数不额外旋转速度。
        projectile.recordAeroLoadFactor(RVP_AttackAngleModel.loadFactor(projectile.getDeltaMovement(),
                projectile.getLookAngle(), projectile.rvpData.getProjectileData().getRvpAttackAngleLimitDeg()));
    }

    /**
     * {@link org.ywzj.vehicle.entity.weapon.BulletEntity#tick()} 运动与朝向（含 lerp）。
     */
    public static void tickCannonBullet(RVP_BulletEntity bullet) {
        Vec3 movement = bullet.getDeltaMovement();
        bullet.applyCannonFacingFromVelocity(movement, true);

        double mx = movement.x;
        double my = movement.y;
        double mz = movement.z;
        double nextPosX = bullet.getX() + mx;
        double nextPosY = bullet.getY() + my;
        double nextPosZ = bullet.getZ() + mz;
        bullet.setPos(nextPosX, nextPosY, nextPosZ);
        bullet.flightDistance += movement.length();

        float friction = bullet.cannonFriction;
        float gravity = bullet.cannonGravity;
        if (bullet.isInWater()) {
            friction = 0.4F;
            gravity *= 0.6F;
        }
        bullet.setDeltaMovement(bullet.getDeltaMovement().scale(1f - friction));
        bullet.setDeltaMovement(bullet.getDeltaMovement().add(0, -gravity, 0));
        // 调用本项目弹体速率状态入口，使炮弹当前基准跟随摩擦与重力后的权威速度。
        bullet.updateFlightSpeedState(bullet.getDeltaMovement());
    }

    /**
     * {@link org.ywzj.vehicle.entity.weapon.MissileEntity#tickMove()} — 推力沿 {@code getLookAngle()}，
     * 点火后无目标时按速度归正朝向；RVP 在 {@code rotate_to_motion} 时每 tick 将朝向对齐速度后再推力。
     */
    public static void tickMissileMove(RVP_BaseBullet projectile) {
        RVP_WeaponData data = projectile.rvpData;
        if (data == null) {
            return;
        }

        Vec3 velocity = projectile.getDeltaMovement();
        // 记录本 Tick 起始竖直速度，供下一 Tick 的顶端点火判断"由爬升转为到达顶点"。
        double startVerticalSpeed = velocity.y;
        int ignition = resolveMotorIgnitionTick(projectile, data);

        if (projectile.getFlightTickCount() >= ignition) {
            if (!usesAttackAngle(projectile) && data.getProjectileData().isRotateToMotion() && velocity.lengthSqr() > 1.0E-6) {
                applyMissileCoastFacing(projectile, velocity, 1.0F);
            }
            Vec3 lookDir = projectile.getLookAngle();
            int motorTick = projectile.getFlightTickCount() - ignition;
            float burn1 = data.getResolvedMotorBurnTime();
            boolean burning1 = motorTick <= burn1;
            boolean burning2 = false;
            if (!burning1
                    && projectile.isMissile()
                    && data.getProjectileData().usesSecondPulse()
                    && isDualPulseSupportedMissile(data)) {
                if (projectile.secondPulseStartTick < 0 && !projectile.isSecondPulseExtinguished()
                        && shouldStartSecondPulse(projectile, data, velocity)) {
                    projectile.secondPulseStartTick = projectile.getFlightTickCount();
                    projectile.getEntityData().set(RVP_BaseBullet.DATA_SECOND_PULSE_START_TICK, projectile.secondPulseStartTick);
                    projectile.getEntityData().set(
                            RVP_BaseBullet.DATA_SECOND_PULSE_BURN_TIME_TICK,
                            Math.round(data.getProjectileData().getResolvedSecondPulseBurnTime())
                    );
                    projectile.resetSecondPulseManeuverWindow(
                            data.getProjectileData().getResolvedSecondPulseOverloadWindowTick());
                    RVP_DualPulseDebug.noteSecondPulseStarted(projectile, data);
                }
                if (projectile.secondPulseStartTick >= 0) {
                    int t2 = projectile.getFlightTickCount() - projectile.secondPulseStartTick;
                    burning2 = t2 >= 0 && t2 <= data.getProjectileData().getResolvedSecondPulseBurnTime()
                            && !projectile.isSecondPulseExtinguished();
                    if (burning2 && data.getProjectileData().isSecondPulseOverloadShutdown()) {
                        int window = data.getProjectileData().getResolvedSecondPulseOverloadWindowTick();
                        double average = projectile.recordSecondPulseManeuverTurn(
                                projectile.getLastManeuverTurnDeg(), window);
                        if (Double.isFinite(average)
                                && average > data.getProjectileData().getResolvedSecondPulseOverloadLimit()) {
                            // 二段燃烧期滑动平均超限：模拟进气紊乱熄火，二段永久结束。
                            projectile.extinguishSecondPulse();
                            burning2 = false;
                        }
                    }
                }
            }
            // 调用本项目推进工具：实体导弹统一解析主燃烧、第二脉冲和滑翔阶段的推力与质量。
            RVP_PropulsionMath.MotorState motorState = RVP_PropulsionMath.resolveMotorState(
                    data.getProjectileData(), motorTick, burning2);
            if (motorState.burning()) {
                // 调用本项目单刻结果及推进入口，让独立弹轴的侧推与已经施加的气动力共用预算。
                RVP_AttackAngleSolution steering = projectile.getAttackAngleSolution();
                velocity = steering == null
                        ? RVP_PropulsionMath.applyThrust(velocity, lookDir, motorState, 1.0D)
                        : RVP_PropulsionMath.applyAttackAngleThrust(velocity, steering, motorState);
            }
            // 调用本项目统一空气阻力工具：按当前质量、速度平方及弹体高度倍率扣速。
            velocity = RVP_QuadraticAirDrag.apply(velocity, data.getResolvedDragCoefficient(), motorState.mass(),
                    resolveMissileAltitudeDragFactor(projectile, data));
        }

        if (projectile.getFlightTickCount() < ignition) {
            velocity = applyPreIgnitionVelocity(projectile, velocity, ignition);
        } else {
            // 施加沿y轴向下的PhysicsEngine.G 武器配置里面gravity设置为0也不能避免
            velocity = applyPropulsionGravity(projectile, velocity, data);
        }

        velocity = clampSpeed(projectile, velocity, data);
        // 调用本项目诱导阻力结算，在速度上下限钳制后扣除本 Tick 转向能量代价。
        velocity = applyInducedDrag(projectile, velocity, data);
        if (projectile.isMissile() && data.getProjectileData().isConstantSpeed()
                && velocity.lengthSqr() > 1.0E-12) {
            // 调用本项目弹体速率基准入口，使恒速导弹在推力/阻力结算后恢复至已达到的峰值。
            velocity = velocity.normalize().scale(Math.max(
                    projectile.getMotionSpeedReference(), velocity.length()));
            velocity = clampSpeed(projectile, velocity, data);
        }
        projectile.setDeltaMovement(velocity);
        projectile.advanceProjectile(velocity);
        // 调用本项目弹体速率状态入口，分离当前速率与只增不减的历史峰值。
        projectile.updateFlightSpeedState(velocity);

        // 攻角模式已由制导阶段更新姿态，运动结束不得重新对齐速度。
        if (!usesAttackAngle(projectile) && projectile.getFlightTickCount() >= ignition) {
            int motorTick = projectile.getFlightTickCount() - ignition;
            boolean secondPulseWindowActive = projectile.secondPulseStartTick >= 0
                    && !projectile.isSecondPulseExtinguished()
                    && projectile.getFlightTickCount() - projectile.secondPulseStartTick
                            <= data.getProjectileData().getResolvedSecondPulseBurnTime();
            boolean coasting = motorTick > data.getResolvedMotorBurnTime()
                    && !secondPulseWindowActive
                    && projectile.getTargetEntity() == null
                    && projectile.getTargetPos() == null;
            if (data.getProjectileData().isRotateToMotion()) {
                if (coasting && velocity.lengthSqr() > 0.01) {
                    applyMissileCoastFacing(projectile, velocity, (float) MISSILE_COAST_LERP);
                } else if (velocity.lengthSqr() > 1.0E-6) {
                    applyMissileCoastFacing(projectile, velocity, 1.0F);
                }
            } else if (coasting && velocity.lengthSqr() > 0.01) {
                applyMissileCoastFacing(projectile, velocity, (float) MISSILE_COAST_LERP);
            }
        }
        // 在本 Tick 末尾落盘起始竖直速度：下一 Tick 读到的才是上一 Tick 的 vy，可与当前 vy 比较出顶点穿越。
        projectile.updatePreviousVerticalSpeed(startVerticalSpeed);
    }

    /**
     * 二级脉冲支持的制导类型白名单：IR/ARH/SARH/ARM（空空弹传统双脉冲）+ GPS
     * （弹道/准弹道导弹的两级推进，如 9M723 一级助推 + 二级脉冲接力；2026-09-15 应用户要求加入）。
     * 门控仅在 {@code second_pulse} 显式配置时生效——未配置该字段的 GPS 导弹行为不变。
     */
    private static boolean isDualPulseSupportedMissile(RVP_WeaponData data) {
        return data.usesGuidanceType(RVP_EnumGuidanceType.IR)
                // AIR 主动红外同样使用显式 second_pulse 配置，不能漏掉其第二动力段。
                || data.usesGuidanceType(RVP_EnumGuidanceType.AIR)
                || data.usesGuidanceType(RVP_EnumGuidanceType.ARH)
                || data.usesGuidanceType(RVP_EnumGuidanceType.SARH)
                || data.usesGuidanceType(RVP_EnumGuidanceType.ARM)
                || data.usesGuidanceType(RVP_EnumGuidanceType.GPS);
    }

    private static boolean shouldStartSecondPulse(RVP_BaseBullet projectile, RVP_WeaponData data, Vec3 velocity) {
        int ignition = resolveMotorIgnitionTick(projectile, data);
        int motorTick = projectile.getFlightTickCount() - ignition;
        if (motorTick <= data.getResolvedMotorBurnTime()) {
            return false;
        }

        float speedThreshold = data.getProjectileData().getResolvedSecondPulseTriggerSpeed();
        float distThreshold = data.getProjectileData().getResolvedSecondPulseTriggerDistance();
        boolean speedEnabled = speedThreshold > 0f;
        boolean distEnabled = distThreshold > 0f;

        boolean speedOk = false;
        if (speedEnabled) {
            speedOk = velocity.length() <= speedThreshold;
        }

        // 极速比例触发：阈值基准取"当前高度下的实际极速"，与 clampSpeed 的钳制口径完全一致，
        // 因此低空极速高、高空极速低时，触发点都落在同一个相对速度区间。
        float ratioThreshold = data.getProjectileData().getResolvedSecondPulseTriggerSpeedRatio();
        float ratioMaxSpeed = ratioThreshold > 0f ? data.getProjectileData().getMaxSpeed() : 0f;
        float ratioBaseSpeed = 0f;
        if (ratioMaxSpeed > 0f) {
            ratioBaseSpeed = (float) (ratioMaxSpeed
                    * data.getProjectileData().resolveAltitudeMaxSpeedFactor(projectile.getY()));
        }
        boolean ratioEnabled = ratioThreshold > 0f && ratioBaseSpeed > 0f;
        boolean ratioOk = ratioEnabled && velocity.length() <= ratioThreshold * ratioBaseSpeed;

        // 顶端点火：上一 Tick 仍在爬升（vy > 0），本 Tick 竖直速度已降到容差以内，即视为到达高抛弹道顶点。
        boolean apexEnabled = data.getProjectileData().isSecondPulseTriggerApex();
        double apexTolerance = data.getProjectileData().getResolvedSecondPulseTriggerApexTolerance();
        double previousVerticalSpeed = projectile.getPreviousVerticalSpeed();
        boolean apexOk = apexEnabled
                && projectile.hasPreviousVerticalSpeed()
                && previousVerticalSpeed > 0.0D
                && velocity.y <= apexTolerance;

        boolean distOk = false;
        double resolvedDistance = -1D;
        String distanceSource = null;
        Entity target = null;
        Vec3 targetPos = null;
        Vec3 lastGuidancePos = projectile.getLastGuidancePos();
        if (distEnabled) {
            target = projectile.getTargetEntity();
            if (target != null && target.isAlive()) {
                targetPos = projectile.aimPoint(target);
                resolvedDistance = projectile.position().distanceTo(targetPos);
                distanceSource = "targetEntity";
                distOk = resolvedDistance <= distThreshold;
            } else {
                targetPos = projectile.getTargetPos();
                if (targetPos == null) {
                    targetPos = lastGuidancePos;
                    if (targetPos != null) {
                        distanceSource = "lastGuidancePos";
                    }
                } else {
                    distanceSource = "targetPos";
                }
                if (targetPos != null) {
                    resolvedDistance = projectile.position().distanceTo(targetPos);
                    distOk = resolvedDistance <= distThreshold;
                }
            }
        }

        RVP_DualPulseDebug.noteEvaluation(
                projectile,
                data,
                velocity,
                ignition,
                motorTick,
                data.getResolvedMotorBurnTime(),
                speedEnabled,
                speedThreshold,
                speedOk,
                ratioEnabled,
                ratioThreshold,
                ratioBaseSpeed,
                ratioOk,
                apexEnabled,
                (float) apexTolerance,
                previousVerticalSpeed,
                apexOk,
                distEnabled,
                distThreshold,
                distOk,
                target,
                targetPos,
                lastGuidancePos,
                resolvedDistance,
                distanceSource
        );

        // 四个点火条件取并集：任一满足即点火；第一段动力段烧完的前置校验在此方法开头。
        return speedOk || distOk || ratioOk || apexOk;
    }

    /** 发射完成：初速 + 可选载机速度已写入 {@code deltaMovement}。 */
    public static void finalizeSpawnOrientation(RVP_BaseBullet projectile, RVP_BaseBullet.AimRot aim) {
        Vec3 vel = projectile.getDeltaMovement();
        // 调用本项目弹体速率状态入口，吸收载机速度叠加后的最终出膛速度。
        projectile.updateFlightSpeedState(vel);
        if (projectile.usesCannonBallistics()) {
            if (vel.lengthSqr() > 1.0E-8) {
                projectile.applyCannonFacingFromVelocity(vel, false);
            } else {
                projectile.applySpawnAimRot(aim);
            }
        } else {
            projectile.applySpawnAimRot(aim);
            // 冷发射攻角弹的机头必须先对齐弹射轴；否则初始瞄准姿态会在点火后被当作推力方向。
            initializeColdLaunchAttackAngle(projectile, aim);
            if (projectile.rvpData != null
                    && !usesAttackAngle(projectile)
                    && projectile.rvpData.getProjectileData().isRotateToMotion()
                    && vel.lengthSqr() > 1.0E-6) {
                applyMissileCoastFacing(projectile, vel, 1.0F);
            }
        }
        projectile.yRotO = projectile.getYRot();
        projectile.xRotO = projectile.getXRot();
    }

    /**
     * 冷发射开始前初始化一次攻角机头状态，消除“初始瞄准轴”和“冷发射速度轴”的断层。
     *
     * <p>这里不能直接使用最终 deltaMovement：它仍包含出膛初速，
     * 而冷发射弹的机头应沿“发射瞬间载机速度 + 武器单元配置的局部弹射速度”合成轴。
     * 方向转换必须与
     * {@link #applyPreIgnitionVelocity(RVP_BaseBullet, Vec3, int)} 使用同一套载具 OBB 轴。</p>
     */
    private static void initializeColdLaunchAttackAngle(RVP_BaseBullet projectile, RVP_BaseBullet.AimRot aim) {
        // 调用本项目攻角门控，仅改变启用冷发射攻角模型的导弹，普通弹及普通导弹保持原有发射姿态。
        // 空中载具的叠加式冷发射保持生成时瞄准姿态，不能把机头锁到竖直弹射轴上。
        if (projectile.getColdLaunchTimeTick() <= 0 || !usesAttackAngle(projectile)
                || usesAdditiveColdLaunch(projectile)) {
            return;
        }
        AbstractVehicle carrier = projectile.shooterVehicle;
        if (carrier == null || carrier.getMainCubeOBB() == null) {
            return;
        }
        Vector3f[] axes = carrier.getMainCubeOBB().obb().getAxes();
        Vec3 effectiveColdVelocity = resolveEffectiveColdLaunchVelocity(
                projectile.getLaunchVehicleVelocity(), projectile.getColdLaunchVelocity(), axes);
        Vec3 coldDirection = effectiveColdVelocity.lengthSqr() <= 1.0E-8
                ? Vec3.ZERO
                : effectiveColdVelocity.normalize();
        if (coldDirection.lengthSqr() <= 1.0E-8) {
            return;
        }
        // 调用本项目目标位置入口：竖直冷发射没有唯一偏航，预先保存目标水平投影作为首个脱离转弯平面。
        double coldLaunchYaw = resolveColdLaunchYaw(projectile, aim.yRot());
        // 调用本项目双轴状态入口：从冷发射轴静止起步，但不再使用任意的载具前向备用偏航。
        projectile.setAttackAngleState(RVP_AttackAngleState.fromDirection(coldDirection, coldLaunchYaw));
    }

    /** 解析竖直冷发射的稳定备用偏航；目标没有水平投影时才回退到生成姿态。 */
    private static double resolveColdLaunchYaw(RVP_BaseBullet projectile, float fallbackYaw) {
        // 调用本项目弹体目标点访问器：读取生成阶段已经锁定的目标点，确定冷发射首个水平转弯平面。
        Vec3 target = projectile.getTargetPos();
        if (target == null) {
            return fallbackYaw;
        }
        // 调用本项目实体位置入口：将目标点转换为相对发射位置的世界方向。
        Vec3 horizontal = target.subtract(projectile.position());
        // 调用本项目双轴角度解析器：只使用目标水平投影，不改变冷发射的竖直速度方向。
        return RVP_AttackAngleState.resolveHorizontalYaw(horizontal, fallbackYaw);
    }

    /** 按载具主 OBB 轴把局部冷发射速度转换为世界速度，供实体初始化和单元测试共用。 */
    static Vec3 resolveColdLaunchVelocity(Vec3 configuredVelocity, Vector3f[] axes) {
        if (configuredVelocity == null || axes == null || axes.length < 3
                || configuredVelocity.lengthSqr() <= 1.0E-8) {
            return Vec3.ZERO;
        }
        // 与 applyPreIgnitionVelocity 保持相同的局部 X/Y/Z 轴映射，禁止冷发射方向另走一套坐标约定。
        Vec3 world = new Vec3(axes[0]).scale(configuredVelocity.x)
                .add(new Vec3(axes[1]).scale(configuredVelocity.y))
                .add(new Vec3(axes[2]).scale(configuredVelocity.z));
        if (!Double.isFinite(world.x) || !Double.isFinite(world.y) || !Double.isFinite(world.z)
                || world.lengthSqr() <= 1.0E-8) {
            return Vec3.ZERO;
        }
        return world;
    }

    /** 合成冷发射阶段的有效世界速度；载机速度只使用发射瞬间快照，不读取后续实时速度。 */
    static Vec3 resolveEffectiveColdLaunchVelocity(Vec3 launchVehicleVelocity,
                                                   Vec3 configuredVelocity,
                                                   Vector3f[] axes) {
        Vec3 inherited = launchVehicleVelocity == null
                || !Double.isFinite(launchVehicleVelocity.x)
                || !Double.isFinite(launchVehicleVelocity.y)
                || !Double.isFinite(launchVehicleVelocity.z)
                ? Vec3.ZERO
                : launchVehicleVelocity;
        return inherited.add(resolveColdLaunchVelocity(configuredVelocity, axes));
    }

    /** 按载具主 OBB 轴把局部冷发射速度转换为世界单位方向，保留原测试与调用语义。 */
    static Vec3 resolveColdLaunchDirection(Vec3 configuredVelocity, Vector3f[] axes) {
        Vec3 world = resolveColdLaunchVelocity(configuredVelocity, axes);
        return world.lengthSqr() <= 1.0E-8 ? Vec3.ZERO : world.normalize();
    }

    /**
     * 导弹无目标惯性段：{@link org.ywzj.vehicle.entity.weapon.MissileEntity#tickMove()} 归正公式。
     */
    public static void applyMissileCoastFacing(Entity entity, Vec3 velocity, float lerpFactor) {
        if (velocity.lengthSqr() <= 1.0E-6) {
            return;
        }
        Vec3 norm = velocity.normalize();
        double pitch = Math.toDegrees(-Math.asin(Mth.clamp(norm.y, -1.0, 1.0)));
        double yaw = Math.toDegrees(Math.atan2(norm.z, norm.x)) - 90.0;
        entity.setXRot((float) Mth.lerp(lerpFactor, entity.getXRot(), pitch));
        entity.setYRot((float) Mth.lerp(lerpFactor, entity.getYRot(), yaw));
    }

    /** 制导改速后朝向：与 {@link org.ywzj.vehicle.entity.weapon.MissileEntity} 转向一致，用 {@link VectorUtil#vecToRot}。 */
    public static void applyGuidanceFacing(Entity entity, Vec3 direction) {
        // 调用本项目攻角门控，防止普通制导出口覆盖刚写回的独立机体轴。
        if (entity instanceof RVP_BaseBullet projectile
                && (usesAttackAngle(projectile) || isPreIgnitionAttitudeLocked(projectile))) {
            // 冷发射姿态锁定期间保持生成时朝向，制导只更新目标状态。
            return;
        }
        if (direction.lengthSqr() <= 1.0E-8) {
            return;
        }
        Vec2 rot = VectorUtil.vecToRot(direction);
        entity.setXRot(rot.x);
        entity.setYRot(rot.y);
    }

    public static void applyRotationFromVelocity(RVP_BaseBullet projectile, Vec3 velocity) {
        // 调用本项目攻角门控；穿透减速等外力只改速度，姿态留待下次求解。
        if (usesAttackAngle(projectile) || isPreIgnitionAttitudeLocked(projectile)) {
            // 冷发射姿态锁定期间禁止运动出口按速度改写模型朝向。
            return;
        }
        if (velocity.lengthSqr() <= 1.0E-6) {
            return;
        }
        RVP_WeaponData data = projectile.rvpData;
        if (data == null || !data.getProjectileData().isRotateToMotion()) {
            return;
        }
        if (projectile.usesCannonBallistics()) {
            projectile.applyCannonFacingFromVelocity(velocity, false);
        } else {
            applyMissileCoastFacing(projectile, velocity, 1.0F);
        }
    }

    /**
     * TV / HITL MOUSE flight: speed along {@link RVP_BaseBullet#getLookAngle()}, no {@code rotate_to_motion}.
     */
    public static void tickHitlTvMove(RVP_MissileEntity missile) {
        // 调用本项目普通运动入口：攻角直控不再把速度强制投到视线，双脉冲也走统一推进链。
        if (usesAttackAngle(missile)) {
            if (missile.rvpData.usesPropulsion()) tickMissileMove(missile);
            else missile.tickBallisticMotion();
            return;
        }
        RVP_WeaponData data = missile.rvpData;
        if (data == null) {
            return;
        }
        Vec3 velocity = missile.getDeltaMovement();
        Vec3 lookDir = missile.getLookAngle();
        int ignition = resolveMotorIgnitionTick(missile, data);

        if (missile.getFlightTickCount() < ignition) {
            velocity = applyPreIgnitionVelocity(missile, velocity, ignition);
        } else {
            double speed = Math.max(velocity.length(), missile.getMotionSpeedReference());
            int motorTick = missile.getFlightTickCount() - ignition;
            // 调用本项目推进工具：HITL 导弹复用主燃烧与滑翔阶段的质量、推力解析。
            RVP_PropulsionMath.MotorState motorState = RVP_PropulsionMath.resolveMotorState(
                    data.getProjectileData(), motorTick, false);
            // 调用本项目推进工具：沿操作手视线方向积分当前主发动机推力。
            Vec3 thrustAdjustedVelocity = RVP_PropulsionMath.applyThrust(
                    lookDir.scale(speed), lookDir, motorState, 1.0D);
            speed = Math.max(thrustAdjustedVelocity.length(), 0.01D);
            thrustAdjustedVelocity = lookDir.scale(speed);
            // 调用本项目统一空气阻力工具：HITL 沿视线方向应用与自动导弹相同的质量相关阻力。
            Vec3 dragAdjustedVelocity = RVP_QuadraticAirDrag.apply(thrustAdjustedVelocity,
                    data.getResolvedDragCoefficient(), motorState.mass(),
                    resolveMissileAltitudeDragFactor(missile, data));
            speed = Math.max(dragAdjustedVelocity.length(), 0.01D);
            if (data.getProjectileData().isConstantSpeed()) {
                speed = Math.max(missile.getMotionSpeedReference(), data.getProjectileVelocity());
            }
            velocity = lookDir.scale(speed);
            velocity = applyPropulsionGravity(missile, velocity, data);
            velocity = clampSpeed(missile, velocity, data);
        }

        // 调用本项目诱导阻力结算，使 HITL/线导直控与自动制导使用同一能量代价。
        velocity = applyInducedDrag(missile, velocity, data);
        if (data.getProjectileData().isConstantSpeed() && velocity.lengthSqr() > 1.0E-12) {
            // 调用本项目弹体速率基准入口，使恒速 HITL 导弹无论点火阶段都按已达峰值恢复速度。
            velocity = velocity.normalize().scale(Math.max(
                    missile.getMotionSpeedReference(), velocity.length()));
            velocity = clampSpeed(missile, velocity, data);
        }
        missile.setDeltaMovement(velocity);
        missile.advanceProjectile(velocity);
        // 调用本项目弹体速率状态入口，使 HITL 转向损失不会在下一 Tick 被历史峰值回填。
        missile.updateFlightSpeedState(velocity);
    }

    /** 运动学生效的点火 Tick = max(ignition_delay_tick, 冷发射时长)，冷发射窗口整体覆盖到点火。 */
    public static int resolveMotorIgnitionTick(RVP_BaseBullet projectile, RVP_WeaponData data) {
        if (projectile == null || data == null) {
            return 0;
        }
        return Math.max(data.getResolvedIgnitionDelayTick(), projectile.getColdLaunchTimeTick());
    }

    /** 判断冷发射弹是否仍处于点火前姿态锁定窗口；普通延迟点火弹不进入本锁定。 */
    public static boolean isPreIgnitionAttitudeLocked(RVP_BaseBullet projectile) {
        if (projectile == null || !projectile.isMissile() || projectile.getColdLaunchTimeTick() <= 0) {
            return false;
        }
        RVP_WeaponData data = projectile.getRvpData();
        return data != null && isPreIgnitionAttitudeLocked(
                projectile.getFlightTickCount(),
                projectile.getColdLaunchTimeTick(),
                data.getResolvedIgnitionDelayTick(), data.getProjectileData().getColdLaunchSteeringLeadTick());
    }

    /** 按纯时序判断锁定窗口，供单元测试覆盖冷发射与配置点火延迟的边界。 */
    static boolean isPreIgnitionAttitudeLocked(int flightTick, int coldLaunchTick, int ignitionDelayTick,
                                                int steeringLeadTick) {
        if (coldLaunchTick <= 0) {
            return false;
        }
        int ignitionTick = Math.max(Math.max(ignitionDelayTick, 0), coldLaunchTick);
        // 调用本项目统一解锁边界，制导写入姿态时与运动保留速度时采用同一 Tick。
        return flightTick >= 0 && flightTick < resolveColdLaunchSteeringStartTick(ignitionTick, steeringLeadTick);
    }

    /** 至少沿发射轴运行首个 Tick，随后在点火前按配置解锁姿态与速度。 */
    private static int resolveColdLaunchSteeringStartTick(int ignitionTick, int steeringLeadTick) {
        return Math.max(1, ignitionTick - Math.max(0, steeringLeadTick));
    }

    private static Vec3 applyPreIgnitionVelocity(RVP_BaseBullet projectile, Vec3 velocity, int ignition) {
        AbstractVehicle carrier = projectile.shooterVehicle;
        if (carrier == null || carrier.getMainCubeOBB() == null) {
            return velocity;
        }
        int coldLaunchTick = projectile.getColdLaunchTimeTick();
        // 调用同一个解锁边界，提前机动窗口内不再用原冷发射轴覆盖已更新的速度。
        if (coldLaunchTick > 0 && projectile.isMissile()
                && projectile.getFlightTickCount() >= resolveColdLaunchSteeringStartTick(ignition,
                        projectile.rvpData.getProjectileData().getColdLaunchSteeringLeadTick())) {
            return velocity;
        }
        // 读取冷发射窗口内的 PRESET 接管标记，使单 Tick 的 GPS 源抖动不会把弹体掰回竖直。
        boolean presetGuidanceApplied = projectile.hasPresetGuidanceMotionAppliedDuringLaunch();
        if (shouldPreserveGuidanceDuringColdLaunch(
                projectile.getFlightTickCount(), coldLaunchTick,
                projectile.rvpData.getResolvedIgnitionDelayTick(), presetGuidanceApplied)) {
            // 当前速度已经由 PRESET 制导写入；保留其水平分量，避免冷发射配置每 Tick 将弹体掰回竖直。
            return velocity;
        }
        Vector3f[] axes = carrier.getMainCubeOBB().obb().getAxes();
        if (usesAdditiveColdLaunch(projectile)) {
            // 空中载具的继承+方向跟随弹：只在离架首 Tick 叠一次向下弹射速度，
            // 之后保留"出膛速度 + 载机速度"前飞，不再每 Tick 替换速度把机头掰向弹射轴。
            if (projectile.getFlightTickCount() == 0) {
                return velocity.add(resolveColdLaunchVelocity(projectile.getColdLaunchVelocity(), axes));
            }
            return velocity;
        }
        if (coldLaunchTick > 0 && projectile.getFlightTickCount() < coldLaunchTick) {
            // 调用本项目冷发射速度解析：冷段每 Tick 重算局部弹射速度，但载机部分固定为发射快照。
            return resolveEffectiveColdLaunchVelocity(
                    projectile.getLaunchVehicleVelocity(), projectile.getColdLaunchVelocity(), axes);
        }
        Vec3 eject = new Vec3(axes[1].negate());
        float muzzle = projectile.rvpData.getProjectileVelocity();
        if (muzzle > 1.0E-4f) {
            if (projectile.getFlightTickCount() == 0) {
                return velocity.add(eject);
            }
            return velocity;
        }
        // 调用本项目发射速度快照入口：无枪口初速的延迟点火弹同样不得读取载机实时速度。
        return projectile.getLaunchVehicleVelocity().add(eject);
    }

    /**
     * 空中载具（固定翼/旋翼）上同时配置载机速度继承与方向跟随的导弹走叠加式冷发射。
     *
     * <p>航空武器站的冷发射速度是本体系向下弹射（{@code [0,-0.5,0]}），原先相对载机速度
     * 每 Tick 整段替换速度，方向跟随随即把机头对齐到弹射轴，离架就呈俯冲姿态。
     * 这类弹本来就继承载机速度前飞，只需离架时叠加一次向下弹射速度。</p>
     */
    private static boolean usesAdditiveColdLaunch(RVP_BaseBullet projectile) {
        // 临时开关关闭时一律走基线冷发射分支，修复代码保留待对比测试后重新启用。
        if (!AIR_COLD_LAUNCH_ADDITIVE_FIX) {
            return false;
        }
        if (projectile.getColdLaunchTimeTick() <= 0 || projectile.rvpData == null) {
            return false;
        }
        AbstractVehicle carrier = projectile.shooterVehicle;
        if (!(carrier instanceof FixedWingVehicle) && !(carrier instanceof RotaryWingVehicle)) {
            return false;
        }
        RVP_ProjectileData projectileData = projectile.rvpData.getProjectileData();
        return projectileData.isInheritVehicleVelocity() && projectileData.isRotateToMotion();
    }

    /**
     * 判断冷发射运动是否应让位给当前 Tick 的 PRESET 制导速度。
     *
     * <p>只有冷发射时长覆盖发动机点火延迟时才启用接管。这样 YJ-20 这类
     * {@code cold_launch_time_tick == ignition_delay_tick} 的弹体可以在冷发射末段转向，
     * 而伊斯坎德尔等冷发射更短的弹体继续沿原有冷发射速度运行。</p>
     *
     * @param flightTick 当前飞行 Tick
     * @param coldLaunchTick 冷发射持续 Tick 数
     * @param ignitionDelayTick 配置的发动机点火延迟 Tick 数
     * @param guidanceApplied 当前冷发射窗口是否已经写入过 PRESET 制导速度
     * @return 是否保留制导层刚写入的速度
     */
    static boolean shouldPreserveGuidanceDuringColdLaunch(
            int flightTick,
            int coldLaunchTick,
            int ignitionDelayTick,
            boolean guidanceApplied
    ) {
        return guidanceApplied
                && coldLaunchTick > 0
                && flightTick < coldLaunchTick
                && coldLaunchTick >= Math.max(ignitionDelayTick, 0);
    }

    private static Vec3 applyPropulsionGravity(RVP_BaseBullet projectile, Vec3 velocity, RVP_WeaponData data) {
        if (projectile.isInWater()) {
            float waterGravity = data.getGravityInWater();
            if (waterGravity != 0f) {
                return velocity.add(0, waterGravity, 0);
            }
            return velocity.subtract(0, PhysicsEngine.G * 0.6f, 0);
        }
        float gravity = data.getGravity();
//        if (gravity != 0f) {
        // 不再对rvp:missile导弹默认施加 - PhysicsEngine.G
        return velocity.add(0, gravity, 0);
//        }
//        return velocity.subtract(0, PhysicsEngine.G, 0);
    }

    static float resolveMissileAltitudeDragFactor(RVP_BaseBullet projectile, RVP_WeaponData data) {
        if (projectile == null || data == null || !projectile.isMissile()) {
            return 1.0f;
        }
        return data.getProjectileData().resolveAltitudeDragFactor(projectile.getY());
    }

    public static Vec3 clampSpeed(RVP_BaseBullet projectile, Vec3 velocity, RVP_WeaponData data) {
        double speed = velocity.length();
        if (speed <= 1.0E-6) {
            return velocity;
        }
        float min = data.getProjectileData().getMinSpeed();
        // 高度分层极速：实际极速 = max_speed × 当前高度倍率（未配置倍率表时恒 1.0，行为不变）
        float max = data.getProjectileData().getMaxSpeed();
        if (max > 0f && projectile.isMissile()) {
            max = (float) (max * data.getProjectileData().resolveAltitudeMaxSpeedFactor(projectile.getY()));
        }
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

    /**
     * 在推力、基础阻力、重力和速度钳制之后结算气动转向诱导阻力。
     *
     * <p>{@code constant_speed=true} 明确表示保持配置速率，因此跳过该独立损失。阶段 S2
     * 默认关闭气动模型，旧配置不会进入本分支。</p>
     *
     * @param projectile 当前弹体，用于读取本 Tick 的载荷因子
     * @param velocity 已完成速度钳制的速度
     * @param data 当前武器配置
     * @return 扣除诱导阻力后的速度
     */
    static Vec3 applyInducedDrag(RVP_BaseBullet projectile, Vec3 velocity, RVP_WeaponData data) {
        if (projectile == null || data == null || velocity == null) {
            return velocity;
        }
        // 调用本项目弹体数据访问器，确认气动开关与恒速豁免后再解析损失系数。
        var projectileData = data.getProjectileData();
        if (!projectileData.isRvpAeroSteering() || projectileData.isConstantSpeed()) {
            return velocity;
        }
        double loadFactor = projectile.getAeroLoadFactor();
        double speed = velocity.length();
        // 调用本项目诱导阻力系数解析器，显式配置优先，未配置时复用有效基础阻力。
        double inducedDrag = projectileData.resolveInducedDragCoefficient();
        // 调用本项目纯数学公式，按 λ² 计算本 Tick 应扣除的速率。
        double loss = RVP_AeroSteeringModel.inducedDragLoss(
                inducedDrag, loadFactor, speed);
        if (loss <= 0.0 || speed <= 1.0E-8) {
            return velocity;
        }
        double minimumSpeed = Math.max(projectileData.getMinSpeed(), 0.01);
        // 调用本项目攻角门控，新分支与虚拟积分一致：阻力不可反向加速极低速弹体。
        if (usesAttackAngle(projectile)) minimumSpeed = Math.min(speed, minimumSpeed);
        return velocity.normalize().scale(Math.max(speed - loss, minimumSpeed));
    }
}
