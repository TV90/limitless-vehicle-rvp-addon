package org.ywzj.rvp.guidance.trajectorymath.util;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 直接使用 Java PIP 与攻角工具的连续交会回归，避免只验证单 Tick 公式。 */
class RVP_PIPAttackAngleControllerTest {
    /** 诊断场景弹速，单位格/Tick。 */
    private static final double SPEED = 5.5;
    /** 比较向量和速率的浮点容差。 */
    private static final double EPSILON = 1.0E-6;
    /** 隔离对照的三种控制链。 */
    private enum Mode {
        /** 攻角前的航迹插值加气动裁决。 */
        BASELINE,
        /** 把 PIP 航向直接当机头的回归路径。 */
        RAW,
        /** 本次航迹到攻角适配。 */
        CONTROLLED
    }

    /** 冻结当前常见参数，仅按试验高度改变密度。 */
    private static RVP_AeroSteeringLimits limits(double density) {
        return new RVP_AeroSteeringLimits(null, 0.1f, SPEED, density, 0.003, 0.0, true, 60.0);
    }

    @Test
    void reproducesRawPIPToBodyRegressionWithActualJavaModels() {
        // 调用本测试连续交会工具，验证审阅方案中的退化可以由真实 Java 数学层复现。
        assertEquals(0.2319, crossingMiss(Mode.BASELINE, 0.5, 300), 0.01);
        assertTrue(crossingMiss(Mode.RAW, 0.5, 300) > 1.0);
    }

    @Test
    void statefulCrossingStaysSubBlockWithoutIncreasingGBudget() {
        double worstAdditionalMiss = 0;
        for (double[] scene : new double[][]{{1.0, 300}, {0.5, 300}, {0.25, 600}, {0.25, 1000}}) {
            // 调用连续交会工具对比同 G 预算，恢复惯量后也维持半格内首次交会。
            double baseline = crossingMiss(Mode.BASELINE, scene[0], scene[1]);
            double fixed = crossingMiss(Mode.CONTROLLED, scene[0], scene[1]);
            System.out.printf("PIP density=%.2f distance=%.0f baseline=%.6f controlled=%.6f%n",
                    scene[0], scene[1], baseline, fixed);
            worstAdditionalMiss = Math.max(worstAdditionalMiss, fixed - baseline);
            assertTrue(fixed < 0.5, "首次交会脱靶量=" + fixed);
        }
        // 恢复惯量后沿用历史启用状态的 0.2 格增量预算（实现文档 §8.2），绝对误差仍须小于半格。
        // 无惯量专用的 0.05 格门槛不适用于重新要求角速度加速/制动的系统；不能提高 G 来抵消滞后。
        assertTrue(worstAdditionalMiss <= 0.2, "最大额外首次交会脱靶量=" + worstAdditionalMiss);
    }

    @Test
    void compensatesThrustInsteadOfAddingNormalCorrectionTwice() {
        Vec3 velocity = new Vec3(SPEED, 0, 0);
        // 使用首刻可达的小指令，单独验证沿机头推力补偿，不让攻角饱和掩盖重复转向。
        Vec3 desired = new Vec3(Math.cos(Math.toRadians(1)), 0, Math.sin(Math.toRadians(1)));
        for (double thrust : new double[]{0.0, 0.1, 0.4}) {
            var motor = new RVP_PropulsionMath.MotorState(thrust > 0, thrust, 1.0);
            // 调用控制器和真实推进工具，验证含推力的最终方向而非只验证气动半步。
            var result = RVP_PIPAttackAngleController.solve(velocity, velocity, desired, limits(0.5), motor);
            Vec3 actual = RVP_PropulsionMath.applyAttackAngleThrust(
                    result.steering().velocity(), result.steering(), motor);
            assertFalse(result.responseLimited());
            assertTrue(RVP_BallisticTrajectoryMath.angleBetween(result.requestedVelocity(), actual) < 1.0E-3);
            assertEquals(SPEED, result.steering().velocity().length(), EPSILON);
        }
    }

    /** 限幅后仍保留 0.6 侧推时，请求不足不能继续把机头顶到满攻角。 */
    @Test
    void poweredTurnCapStopsInverseAtFirstCombinedSaturation() {
        Vec3 velocity = new Vec3(0, 0, SPEED);
        var motor = new RVP_PropulsionMath.MotorState(true, 32.0, 100.0);
        for (double cap : new double[]{1.5, 2.0, 2.5}) {
            var limits = new RVP_AeroSteeringLimits(32.0, 0.1f, 0, 1, 0, cap, true, 60);
            // 调用正式反解，以大离轴请求覆盖离架限角及两种防空弹的后续限角。
            var result = RVP_PIPAttackAngleController.solve(velocity,
                    new RVP_AttackAngleState(0, 0, 0, 0), new Vec3(1, 0, 1), limits, motor, motor.mass());
            assertEquals(Math.toRadians(cap), result.requestedTurnRadians(), EPSILON);
            assertTrue(result.steering().attackAngleRadians() < Math.toRadians(15), "不可达请求不应建立满攻角");
            assertFalse(result.responseLimited(), "本场景首次合计饱和姿态应能在本刻到达");
            // 调用公共角度工具，实际推进仍须保留限幅和侧推损耗产生的航迹差。
            double actualTurn = RVP_BallisticTrajectoryMath.angleBetween(velocity, result.predictedVelocity());
            assertTrue(actualTurn > 0 && actualTurn < result.requestedTurnRadians());
        }
    }

    /** PIP 与弹道前视必须同时恢复惯量，并把低动压机头转角上限计入响应时间。 */
    @Test
    void enabledInertiaIncludesMassAngularRatesAndPressureLimitInPrediction() {
        Vec3 velocity = new Vec3(0, 0, SPEED);
        Vec3 desired = new Vec3(1, 1, 10);
        var rest = new RVP_AttackAngleState(-5, 8, 0, 0);
        var spinning = new RVP_AttackAngleState(-5, 8, 30, -40);
        for (double density : new double[]{1.0, 0.014}) {
            var limits = new RVP_AeroSteeringLimits(null, 0.125f, SPEED, density, 0, 0, true, 60);
            // 调用正式控制器，非零角速度和质量必须参与真实可达姿态预测。
            assertNotEquals(RVP_PIPAttackAngleController.solve(velocity, rest, desired, limits, null, 10),
                    RVP_PIPAttackAngleController.solve(velocity, spinning, desired, limits, null, 900));
            // 调用两种前视入口，低动压留出更多姿态建立时间，PIP 的经验补偿仍有三刻边界。
            double lead = RVP_PIPAttackAngleController.estimateResponseLeadTicks(velocity, limits, 900);
            assertTrue(lead > 0 && lead <= 3);
            assertEquals(density == 1.0 ? 11 : 23,
                    RVP_BallisticTrajectoryMath.resolveSteeringResponseTicks(SPEED, limits));
        }
    }

    /** 请求回到当前航向时，PPN 让残余机头转速自然消退，PIP 仍可在一刻内到位。 */
    @Test
    void ppnHandoverLetsExistingInertiaBrakeBothBodyAxes() {
        Vec3 velocity = new Vec3(0, 0, SPEED);
        var attitude = new RVP_AttackAngleState(0, 0, -0.7, 1.0);
        double mass = 280;
        var limits = limits(1.0);
        // 调用共同反解，固定航迹请求并依次验证 PIP、接管中点与纯 PPN。
        var pip = RVP_PIPAttackAngleController.solveVelocityRequest(velocity, attitude, velocity, limits, null, mass);
        var mixed = RVP_PIPAttackAngleController.solveVelocityRequest(velocity, attitude, velocity, limits, null, mass, 0.5);
        var ppn = RVP_PIPAttackAngleController.solveVelocityRequest(velocity, attitude, velocity, limits, null, mass, 0.0);
        // 调用现有模型的质量响应，纯 PPN 的衰减应与惯量执行器一致。
        double retained = 1.0 - RVP_AttackAngleInertiaModel.rateResponse(mass);
        assertEquals(0.0, pip.steering().state().yawRateDeg(), EPSILON);
        assertEquals(0.0, pip.steering().state().pitchRateDeg(), EPSILON);
        assertTrue(mixed.steering().state().yawRateDeg() > 0.0 && mixed.steering().state().yawRateDeg() < retained);
        assertEquals(retained * attitude.yawRateDeg(), ppn.steering().state().yawRateDeg(), EPSILON);
        assertEquals(retained * attitude.pitchRateDeg(), ppn.steering().state().pitchRateDeg(), EPSILON);
        assertEquals(pip.requestedVelocity(), ppn.requestedVelocity());
    }

    /** 竖直点火首 Tick 的水平分量必须沿目标侧脱离，不能先落入载具前向的固定偏航平面。 */
    @Test
    void exitsVerticalPoleTowardDesiredHorizontalDirection() {
        Vec3 velocity = new Vec3(0, 2, 0);
        Vec3 desired = new Vec3(1, 2, -1);
        var state = new RVP_AttackAngleState(-90, 0, 0, 0);
        var result = RVP_PIPAttackAngleController.solve(
                velocity, state, desired, limits(0.5),
                new RVP_PropulsionMath.MotorState(true, 0.4, 100), 100);

        assertTrue(result.steering().velocity().x > 0.0);
        assertTrue(result.steering().velocity().z < 0.0);
        assertTrue(result.predictedVelocity().z < 0.0);
        assertEquals(-135.0, result.steering().state().yawDeg(), 1.0E-6);
    }

    @Test
    void respectsGTurnRateAndBodyReachabilityInThreeDimensions() {
        Vec3 velocity = new Vec3(1, 2, 3).normalize().scale(SPEED);
        Vec3 body = new Vec3(-2, 1, 0).normalize();
        var attitude = RVP_AttackAngleState.fromDirection(body, 0);
        var limits = new RVP_AeroSteeringLimits(8.0, 0.1f, SPEED, 0.25, 0.003, 0.2, true, 60.0);
        for (int tick = 0; tick < 80; tick++) {
            Vec3 desired = tick < 40 ? velocity.reverse() : new Vec3(3, -2, 1);
            // 调用本项目控制器，以离面残余姿态和反向指令覆盖三维饱和及反转。
            var result = RVP_PIPAttackAngleController.solve(velocity, attitude, desired, limits, null, 100);
            var steering = result.steering();
            assertTrue(RVP_BallisticTrajectoryMath.isFinite(steering.bodyDirection()));
            assertTrue(steering.attackAngleRadians() <= Math.toRadians(60.0) + EPSILON);
            assertTrue(steering.turnAngleRadians() <= Math.toRadians(0.2) + EPSILON);
            assertTrue(steering.velocity().subtract(velocity).length() <= 2.0 * 0.0245 + EPSILON);
            assertEquals(SPEED, steering.velocity().length(), EPSILON);
            velocity = steering.velocity();
            body = steering.bodyDirection();
            attitude = steering.state();
        }
    }

    @Test
    void zeroGZeroSpeedAndInvalidCommandsStayFinite() {
        Vec3 velocity = new Vec3(SPEED, 0, 0);
        var zeroG = new RVP_AeroSteeringLimits(0.0, 0.1f, SPEED, 1, 0, 0, true, 60);
        // 调用本项目控制器验证显式 0 G 不凭空产生气动转向。
        assertEquals(velocity, RVP_PIPAttackAngleController.solve(
                velocity, velocity, new Vec3(0, 1, 0), zeroG, null).steering().velocity());
        // 调用同一入口验证坏输入走原模型的安全退化。
        assertEquals(Vec3.ZERO, RVP_PIPAttackAngleController.solve(
                Vec3.ZERO, velocity, velocity, limits(1), null).steering().velocity());
        assertEquals(velocity, RVP_PIPAttackAngleController.solve(
                velocity, velocity, new Vec3(Double.NaN, 0, 0), limits(1), null).steering().velocity());
    }

    @Test
    void tracksMovingTargetsAcrossIgnitionCoastAndSecondPulseWithoutBreakingLimits() {
        // 四档高度密度、四档距离及静止/横穿/迎头/尾追/转弯/反转，验证动力切换后的有界性。
        for (double density : new double[]{1.5, 0.5, 0.25, 0.014}) {
            for (double distance : new double[]{100, 300, 600, 1000}) {
                for (int behavior = 0; behavior < 6; behavior++) {
                    Vec3 position = Vec3.ZERO;
                    Vec3 velocity = new Vec3(1.5, 0, 0);
                    Vec3 body = velocity.normalize();
                    var attitude = RVP_AttackAngleState.fromDirection(body, 0);
                    Vec3 target = new Vec3(distance, 20, 0);
                    var limits = limits(density);
                    for (int tick = 0; tick < 200; tick++) {
                        Vec3 targetVelocity = switch (behavior) {
                            case 0 -> Vec3.ZERO;
                            case 1 -> new Vec3(0, 0, 2);
                            case 2 -> new Vec3(-2, 0, 0);
                            case 3 -> new Vec3(2, 0, 0);
                            case 4 -> new Vec3(2 * Math.sin(tick * 0.015), 0, 2 * Math.cos(tick * 0.015));
                            default -> new Vec3(0, 0, tick < 80 ? 2 : -2);
                        };
                        // 调用真实 PIP 解算；目标不可达时与运行时一样退回普通攻角追踪。
                        var intercept = RVP_PredictiveInterceptMath.solve(position, velocity, target, targetVelocity);
                        Vec3 desired = (intercept.usable() ? intercept.point() : target).subtract(position);
                        double thrust = tick < 10 ? 0 : tick <= 70 ? 0.1 : tick < 120 ? 0 : tick <= 150 ? 0.05 : 0;
                        var motor = new RVP_PropulsionMath.MotorState(thrust > 0, thrust, 1.0);
                        // 调用控制器或原回退执行器；各动力阶段都必须遵守同一 G 和攻角约束。
                        var steering = intercept.usable()
                                ? RVP_PIPAttackAngleController.solve(velocity, attitude, desired, limits, motor, motor.mass()).steering()
                                : RVP_AttackAngleModel.solve(velocity, attitude, desired, limits, motor.mass());
                        assertEquals(velocity.length(), steering.velocity().length(), EPSILON);
                        assertTrue(steering.velocity().subtract(velocity).length()
                                <= RVP_AeroSteeringModel.availableGs(velocity.length(), limits) * 0.0245 + EPSILON);
                        assertTrue(steering.attackAngleRadians() <= Math.toRadians(60) + EPSILON);
                        attitude = steering.state();
                        // 调用真实推进、速率钳制和诱导阻力公式，每 Tick 仅结算一次。
                        velocity = RVP_PropulsionMath.applyAttackAngleThrust(steering.velocity(), steering, motor);
                        velocity = RVP_BallisticTrajectoryMath.clampSpeed(velocity, 0, (float) SPEED);
                        double loss = RVP_AeroSteeringModel.inducedDragLoss(limits.inducedDrag(), steering.loadFactor(), velocity.length());
                        velocity = velocity.normalize().scale(Math.max(velocity.length() - loss, 0.01));
                        assertTrue(RVP_BallisticTrajectoryMath.isFinite(velocity));
                        position = position.add(velocity);
                        target = target.add(targetVelocity);
                    }
                }
            }
        }
    }

    @Test
    void explicitGOwnsRequestRegardlessOfTurningFactor() {
        Vec3 velocity = new Vec3(SPEED, 0, 0);
        Vec3 desired = new Vec3(1, 0.2, 0.3);
        var zeroFactor = new RVP_AeroSteeringLimits(20.0, 0, SPEED, 0.5, 0, 1, true, 60);
        var fullFactor = new RVP_AeroSteeringLimits(20.0, 1, SPEED, 0.5, 0, 1, true, 60);
        // 调用控制器验证显式 G 的响应仍完全独立于 factor；0 和 1 两端不能改变结果。
        assertEquals(RVP_PIPAttackAngleController.solve(velocity, velocity, desired, zeroFactor, null),
                RVP_PIPAttackAngleController.solve(velocity, velocity, desired, fullFactor, null));
    }

    /** PIP 的所有低动压候选都必须从同一初态试算，诊断预测与最终正式执行逐位一致。 */
    @Test
    void pressureLimitedPredictionMatchesForwardExecutorAcrossSpeedsAndMotorStates() {
        var state = new RVP_AttackAngleState(-3, 4, 2, -3);
        for (double speed : new double[]{1, 2.75, 5.5}) {
            for (double density : new double[]{0.01, 0.25, 1}) {
                for (double thrust : new double[]{0, 20}) {
                    var velocity = new Vec3(0, 0, speed);
                    var limits = new RVP_AeroSteeringLimits(null, 0.14f, 5.5, density, 0.007, 0, true, 60);
                    var motor = new RVP_PropulsionMath.MotorState(thrust > 0, thrust, 112);
                    // 调用正式控制器与执行器，不能用理想姿态或额外推进一刻代替实际可达姿态。
                    var prediction = RVP_PIPAttackAngleController.solve(velocity, state,
                            new Vec3(1, 1, 1), limits, motor, 112);
                    var actual = RVP_AttackAngleModel.solve(velocity, state, prediction.bodyCommand(), limits, 112);
                    assertEquals(actual, prediction.steering());
                    assertEquals(RVP_PropulsionMath.applyAttackAngleThrust(actual.velocity(), actual, motor),
                            prediction.predictedVelocity());
                    double turn = Math.toDegrees(RVP_BallisticTrajectoryMath.angleBetween(state.direction(), actual.bodyDirection()));
                    assertTrue(turn <= 90.0 * (double) 0.14f * Math.max(0.05, density * Math.pow(speed / 5.5, 2)) + EPSILON);
                    if (speed == 1) assertTrue(prediction.responseLimited(), "低速大指令不能伪装成一刻可达");
                }
            }
        }
        assertEquals(new RVP_AttackAngleState(-3, 4, 2, -3), state);
    }

    /** 恒速、共面、质点目标；以首次相对运动线段交会为准，不允许绕圈重逢掩盖脱靶。 */
    private static double crossingMiss(Mode mode, double density, double distance) {
        Vec3 position = Vec3.ZERO;
        Vec3 velocity = new Vec3(SPEED, 0, 0);
        Vec3 body = velocity.normalize();
        var attitude = RVP_AttackAngleState.fromDirection(body, 0);
        Vec3 target = new Vec3(distance, 0, 0);
        Vec3 targetVelocity = new Vec3(0, 0, 2);
        var limits = limits(density);
        double best = Double.POSITIVE_INFINITY;
        for (int tick = 0; tick < 500; tick++) {
            // 调用本项目 PIP 求解当前预测点，两组共享完全相同的解算。
            var intercept = RVP_PredictiveInterceptMath.solve(position, velocity, target, targetVelocity);
            assertTrue(intercept.usable());
            Vec3 desired = intercept.point().subtract(position);
            if (mode == Mode.CONTROLLED) {
                // 调用本次控制器，提交其唯一实际攻角结果；不再次执行方向插值。
                var result = RVP_PIPAttackAngleController.solve(velocity, attitude, desired, limits, null, 100);
                assertTrue(result.steering().velocity().subtract(velocity).length()
                        <= RVP_AeroSteeringModel.availableGs(SPEED, limits) * 0.0245 + EPSILON);
                velocity = result.steering().velocity();
                body = result.steering().bodyDirection();
                attitude = result.steering().state();
            } else if (mode == Mode.RAW) {
                // 调用现有攻角模型，复现把期望速度方向直接当机头方向的路径。
                var next = RVP_AttackAngleModel.solve(velocity, attitude, desired, limits, 100);
                velocity = next.velocity();
                body = next.bodyDirection();
                attitude = next.state();
            } else {
                // 调用本项目旧航迹插值和气动裁决，预算与攻角组一致。
                Vec3 request = RVP_TrajectorySteeringMath.applyTurningFactor(
                        velocity, desired, velocity.length(), limits.turningFactor());
                velocity = RVP_AeroSteeringModel.solve(velocity, request, limits).velocity();
                body = velocity.normalize();
            }
            Vec3 relative = target.subtract(position);
            Vec3 relativeStep = targetVelocity.subtract(velocity);
            double fraction = Math.max(0.0, Math.min(1.0,
                    -relative.dot(relativeStep) / relativeStep.lengthSqr()));
            double miss = relative.add(relativeStep.scale(fraction)).length();
            if (miss >= best && tick > 1) return best;
            best = Math.min(best, miss);
            position = position.add(velocity);
            target = target.add(targetVelocity);
            assertEquals(SPEED, velocity.length(), EPSILON);
        }
        return best;
    }
}
