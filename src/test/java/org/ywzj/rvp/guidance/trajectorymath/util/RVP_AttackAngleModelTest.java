package org.ywzj.rvp.guidance.trajectorymath.util;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.vehicle.physics.PhysicsEngine;

import static org.junit.jupiter.api.Assertions.*;

/** 攻角纯数学回归；不构造世界或客户端实体。 */
class RVP_AttackAngleModelTest {
    /** 常规向量误差阈值。 */
    private static final double EPSILON = 1.0E-8;
    /** 测试用沿世界 Z 的初速度，单位格/Tick。 */
    private static final Vec3 FORWARD = new Vec3(0.0, 0.0, 10.0);
    /** 测试用世界 X 方向指令。 */
    private static final Vec3 RIGHT = new Vec3(1.0, 0.0, 0.0);

    /** 调用本项目快照构造器，冻结不减载的测试预算。 */
    private RVP_AeroSteeringLimits limits(Double gs, float factor, double cap) {
        return new RVP_AeroSteeringLimits(gs, factor, 10.0, 1.0, 0.2, 0.0, true, cap);
    }

    /** 同轴直飞没有攻角、转向或诱导阻力。 */
    @Test
    void alignedFlightHasNoLoad() {
        // 调用本项目模型验证无输入偏差的稳态。
        var result = RVP_AttackAngleModel.solve(FORWARD, FORWARD, FORWARD, limits(10.0, 0.5f, 20.0));
        assertEquals(FORWARD, result.velocity());
        assertEquals(0.0, result.loadFactor(), EPSILON);
        assertEquals(0.0, result.turnAngleRadians(), EPSILON);
        // 调用本项目阻力公式，验证稳态不额外扣速。
        assertEquals(0.0, RVP_AeroSteeringModel.inducedDragLoss(0.2, result.loadFactor(), 10.0));
    }

    /** 大指令先受攻角锥和质量惯量约束，速度仍受实际载荷对应的 G 预算限制。 */
    @Test
    void saturationSeparatesBodyFromVelocityAndHonorsG() {
        // 调用本项目模型以及夹角工具，验证受控机头锥与实际速度的独立性。
        var result = RVP_AttackAngleModel.solve(FORWARD, FORWARD, RIGHT, limits(10.0, 0.5f, 20.0));
        assertEquals(Math.toRadians(10.0 * (1.0 - Math.exp(-1.0))), result.attackAngleRadians(), EPSILON);
        assertTrue(result.loadFactor() > 0.0 && result.loadFactor() < 1.0);
        assertEquals(10.0, result.velocity().length(), EPSILON);
        assertEquals(10.0 * PhysicsEngine.G * result.loadFactor(),
                result.velocity().subtract(FORWARD).length(), EPSILON);
        assertTrue(RVP_BallisticTrajectoryMath.angleBetween(result.bodyDirection(), result.velocity()) > 0.01);
    }

    /** 小攻角按照正弦占比计载荷，阻力继续遵循载荷平方。 */
    @Test
    void partialLoadUsesSineRatioAndSquaredDrag() {
        double angle = Math.toRadians(10.0);
        Vec3 desired = new Vec3(Math.sin(angle), 0.0, Math.cos(angle));
        // 调用本项目惯量模型，10 度指令按 0.5 比例及基准质量的指数响应建立攻角。
        var result = RVP_AttackAngleModel.solve(FORWARD, FORWARD, desired, limits(10.0, 0.5f, 20.0));
        double expected = Math.sin(Math.toRadians(5.0 * (1.0 - Math.exp(-1.0))))
                / Math.sin(Math.toRadians(20.0));
        assertEquals(expected, result.loadFactor(), EPSILON);
        // 调用本项目诱导阻力公式，保证新的载荷定义仍只扣一次平方代价。
        assertEquals(2.0 * expected * expected,
                RVP_AeroSteeringModel.inducedDragLoss(0.2, result.loadFactor(), 10.0), EPSILON);
    }

    /** 密度和低速动压共同减载，但不改变机头控制锥。 */
    @Test
    void densityAndSpeedReduceAvailableAcceleration() {
        var dense = limits(10.0, 0.5f, 20.0);
        var thin = new RVP_AeroSteeringLimits(10.0, 0.5f, 10.0, 0.25, 0.0, 0.0, true, 20.0);
        // 调用本项目模型比较相同指令在不同动压下的响应。
        var high = RVP_AttackAngleModel.solve(FORWARD, FORWARD, RIGHT, dense);
        var low = RVP_AttackAngleModel.solve(FORWARD, FORWARD, RIGHT, thin);
        var slowVelocity = FORWARD.scale(0.5);
        var slow = RVP_AttackAngleModel.solve(slowVelocity, FORWARD, RIGHT, dense);
        assertEquals(high.velocity().subtract(FORWARD).length() * 0.25 * low.loadFactor() / high.loadFactor(),
                low.velocity().subtract(FORWARD).length(), EPSILON);
        assertEquals(low.velocity().subtract(FORWARD).length(),
                slow.velocity().subtract(slowVelocity).length(), EPSILON);
        assertTrue(high.attackAngleRadians() > low.attackAngleRadians());
        assertEquals(low.bodyDirection(), slow.bodyDirection());
    }

    /** 绝对角速率与最大 G 同时存在时取较紧限制。 */
    @Test
    void turnRateCapsAerodynamicTurn() {
        var limits = new RVP_AeroSteeringLimits(100.0, 0.5f, 10.0, 1.0, 0.0, 0.1, true, 20.0);
        // 调用本项目攻角模型验证附加角速率限制。
        var result = RVP_AttackAngleModel.solve(FORWARD, FORWARD, RIGHT, limits);
        assertEquals(Math.toRadians(0.1), result.turnAngleRadians(), EPSILON);
    }

    /** 无论侧推是否触及合计 G 上限，都按限幅后的新增量折减。 */
    @Test
    void poweredTurnScalesEffectiveLateralThrustAndKeepsForwardThrust() {
        var body = new RVP_AttackAngleState(0, -30, 0, 0);
        var motor = new RVP_PropulsionMath.MotorState(true, 1.5, 1.0);
        // 调用本项目攻角和推进公式，对照原始推力是否确实会令气动预算超限。
        var steering = RVP_AttackAngleModel.evaluateBody(FORWARD, body, limits(4.0, 0.5f, 60.0));
        Vec3 uncapped = RVP_PropulsionMath.applyThrust(steering.velocity(), steering.bodyDirection(), motor, 1.0);
        Vec3 actual = RVP_PropulsionMath.applyAttackAngleThrust(steering.velocity(), steering, motor);
        double lateralLimit = 4.0 * PhysicsEngine.G;
        double aeroLateral = steering.velocity().x;
        assertTrue(uncapped.x > lateralLimit);
        assertEquals(0.6 * (lateralLimit - aeroLateral), actual.x - aeroLateral, EPSILON);
        assertEquals(uncapped.z, actual.z, EPSILON);
        // 调用同一推进入口，确认侧推未触及上限时也按实际新增量折减。
        var weakMotor = new RVP_PropulsionMath.MotorState(true, 0.01, 1.0);
        Vec3 weakPowered = RVP_PropulsionMath.applyAttackAngleThrust(steering.velocity(), steering, weakMotor);
        double weakLateral = weakMotor.thrust() * steering.bodyDirection().x;
        assertTrue(aeroLateral + weakLateral < lateralLimit);
        assertEquals(0.6 * weakLateral, weakPowered.x - aeroLateral, EPSILON);
        // 调用同一推进入口，验证外力分量和无推力输入不会被限幅步骤覆盖。
        Vec3 wind = new Vec3(0.0, 0.15, 0.0);
        Vec3 drifted = steering.velocity().add(wind);
        assertEquals(actual.add(wind), RVP_PropulsionMath.applyAttackAngleThrust(drifted, steering, motor));
        assertSame(drifted, RVP_PropulsionMath.applyAttackAngleThrust(drifted, steering,
                new RVP_PropulsionMath.MotorState(false, 0, 1.0)));
        // 调用同一攻角和推进路径，验证显式 0 G 仍有纵向加速。
        var zeroG = RVP_AttackAngleModel.evaluateBody(FORWARD, body, limits(0.0, 0.5f, 60.0));
        Vec3 zeroGPowered = RVP_PropulsionMath.applyAttackAngleThrust(zeroG.velocity(), zeroG, motor);
        assertEquals(0.0, zeroGPowered.x, EPSILON);
        assertTrue(zeroGPowered.z > FORWARD.z);
    }

    /** 低速时 G 折算可能允许大转角，额外角度上限须对气动与推力合计生效。 */
    @Test
    void poweredTurnHonorsAbsoluteCapAtLowSpeed() {
        var limits = new RVP_AeroSteeringLimits(120.0, 0.5f, 0, 1, 0, 1.5, true, 60);
        var motor = new RVP_PropulsionMath.MotorState(true, 0.5, 1);
        var body = new RVP_AttackAngleState(0, -30, 0, 0);
        Vec3 incoming = new Vec3(0, 0, 0.05);
        // 调用本项目求解与合计推进，覆盖低速转角先饱和、G 仍有余额的场景。
        var steering = RVP_AttackAngleModel.evaluateBody(incoming, body, limits);
        Vec3 actual = RVP_PropulsionMath.applyAttackAngleThrust(steering.velocity(), steering, motor);
        double maxTurn = Math.toRadians(1.5);
        double cappedLateral = actual.z * Math.tan(maxTurn);
        double aeroLateral = steering.velocity().x;
        assertTrue(cappedLateral < steering.maxLateralStep());
        assertEquals(0.6 * (cappedLateral - aeroLateral), actual.x - aeroLateral, EPSILON);
        assertTrue(Math.atan2(actual.x, actual.z) < maxTurn);
    }

    /** 显式 G 优先，不能因 turning_factor 为 1 而绕过；0 G 不产生气动转向。 */
    @Test
    void explicitGOverridesFactorIncludingZeroG() {
        // 调用本项目模型对比 factor 两端，显式 G 下响应必须一致。
        var zeroFactor = RVP_AttackAngleModel.solve(FORWARD, FORWARD, RIGHT, limits(10.0, 0f, 20.0));
        var fullFactor = RVP_AttackAngleModel.solve(FORWARD, FORWARD, RIGHT, limits(10.0, 1f, 20.0));
        assertEquals(zeroFactor, fullFactor);
        var zeroG = RVP_AttackAngleModel.solve(FORWARD, FORWARD, RIGHT, limits(0.0, 1f, 20.0));
        assertEquals(FORWARD, zeroG.velocity());
        assertTrue(zeroG.loadFactor() > 0.0);
    }

    /** 未配置 G 时，旧瞬转弹豁免攻角模型；普通插值弹仍开启。 */
    @Test
    void instantaneousFactorIsExemptOnlyWithoutG() {
        assertFalse(limits(null, 1f, 20.0).attackAngleEnabled());
        assertTrue(limits(null, 0.2f, 20.0).attackAngleEnabled());
        assertTrue(limits(10.0, 1f, 20.0).attackAngleEnabled());
        // 调用本项目模型，关闭门控不应偷偷改变速度。
        assertEquals(FORWARD, RVP_AttackAngleModel.solve(FORWARD, FORWARD, RIGHT,
                limits(null, 1f, 20.0)).velocity());
    }

    /** 反向、近零和坏方向均不能产生 NaN，零速也不能凭空加速。 */
    @Test
    void oppositeZeroAndInvalidInputsStayFinite() {
        // 调用本项目模型和有限值判据，覆盖球面插值奇点。
        var opposite = RVP_AttackAngleModel.solve(FORWARD, FORWARD, FORWARD.reverse(), limits(10.0, 0.5f, 20.0));
        assertTrue(RVP_BallisticTrajectoryMath.isFinite(opposite.velocity()));
        assertEquals(10.0, opposite.velocity().length(), EPSILON);
        assertTrue(opposite.attackAngleRadians() <= Math.toRadians(20.0) + EPSILON);
        var stopped = RVP_AttackAngleModel.solve(Vec3.ZERO, RIGHT, FORWARD, limits(10.0, 0.5f, 20.0));
        assertEquals(Vec3.ZERO, stopped.velocity());
        assertTrue(RIGHT.distanceTo(stopped.bodyDirection()) < EPSILON);
        var invalid = RVP_AttackAngleModel.solve(FORWARD, null, new Vec3(Double.NaN, 0, 0), limits(10.0, 0.5f, 20.0));
        assertEquals(FORWARD, invalid.velocity());
    }

    /** 丢锁后保留真实角速度，允许短暂继续偏转，但最终须收敛回速度轴。 */
    @Test
    void noTargetSettlesResidualAngleOverTime() {
        var limits = limits(1.0, 0.5f, 20.0);
        // 调用本项目模型生成一次机头偏转，再以当前速度作为无目标回正指令。
        var initial = RVP_AttackAngleModel.solve(FORWARD, FORWARD, RIGHT, limits);
        var next = RVP_AttackAngleModel.solve(initial.velocity(), initial.state(), initial.velocity(), limits, 100);
        assertTrue(next.loadFactor() > 0.0);
        double previous = next.loadFactor();
        for (int tick = 0; tick < 150; tick++) {
            next = RVP_AttackAngleModel.solve(next.velocity(), next.state(), next.velocity(), limits, 100);
            assertTrue(next.loadFactor() >= 0 && next.loadFactor() <= 1);
            previous = next.loadFactor();
        }
        assertTrue(previous < 0.001);
    }

    /** 正式入口必须恢复质量响应与角速度记忆，且保持输入快照不变。 */
    @Test
    void enabledInertiaUsesMassAndRestoredAngularRates() {
        var rest = new RVP_AttackAngleState(5, -10, 0, 0);
        var spinning = new RVP_AttackAngleState(5, -10, 30, -40);
        var limits = limits(10.0, 0.5f, 30.0);
        // 调用正式实体/虚拟共用入口，重弹首刻更慢，已有角速度必须参与本刻推进。
        assertTrue(RVP_AttackAngleModel.INERTIA_ENABLED);
        var light = RVP_AttackAngleModel.solve(FORWARD, rest, RIGHT, limits, 10);
        var heavy = RVP_AttackAngleModel.solve(FORWARD, rest, RIGHT, limits, 900);
        assertTrue(RVP_BallisticTrajectoryMath.angleBetween(rest.direction(), light.bodyDirection())
                > RVP_BallisticTrajectoryMath.angleBetween(rest.direction(), heavy.bodyDirection()));
        assertNotEquals(heavy, RVP_AttackAngleModel.solve(FORWARD, spinning, RIGHT, limits, 900));
        assertNotEquals(0, heavy.state().yawRateDeg());
        assertEquals(new RVP_AttackAngleState(5, -10, 30, -40), spinning);
    }

    /** 外力/干扰形成的超限角按满载记账，不能因超过 90 度而变成负载荷。 */
    @Test
    void forcedDeflectionSaturatesLoad() {
        // 调用本项目载荷测量，覆盖干扰强制旋转速度的独立入口。
        assertEquals(1.0, RVP_AttackAngleModel.loadFactor(FORWARD, FORWARD.reverse(), 20.0), EPSILON);
        assertEquals(0.0, RVP_AttackAngleModel.loadFactor(Vec3.ZERO, RIGHT, 20.0));
        assertEquals(0.0, RVP_AttackAngleModel.loadFactor(FORWARD, RIGHT, 90.0));
    }
}
