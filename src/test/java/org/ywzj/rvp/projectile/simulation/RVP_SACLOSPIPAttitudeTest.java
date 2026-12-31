package org.ywzj.rvp.projectile.simulation;

import com.google.gson.JsonParser;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileEntitySimulation;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileMotion;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AeroSteeringModel;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_BallisticTrajectoryMath;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_PredictiveInterceptMath;
import org.ywzj.vehicle.vehicle.physics.PhysicsEngine;

import static org.junit.jupiter.api.Assertions.*;

/** 使用合成动力弹和真实实体运动，验证 SACLOS PIP 在动力段及离架解锁处的姿态连续性。 */
class RVP_SACLOSPIPAttitudeTest {
    /** 原正常场景的机头单刻变化小于 12°，留出姿态瞬态余量但拒绝已复现的 25°～35° 回摆。 */
    private static final double MAX_BODY_STEP_DEG = 15.0;
    /** 速度投影和角度比较容差；实体姿态会经过 float 存储和 Minecraft 角度换算。 */
    private static final double EPSILON = 1.0E-5;

    @ParameterizedTest
    @ValueSource(doubles = {2.0, 3.0})
    void poweredPIPDoesNotSaturateBodyForStationaryOrCrossingTargets(double turnLimit) {
        // 分别覆盖弹体限角更严和离架限角更严的情况，沿用正式仿真解析与运动入口。
        String id = "rvp:pip_probe";
        var source = JsonParser.parseString("""
                {"type":"rvp:missile","life":120,
                 "projectile_data":{"velocity":0.5,"has_rocket_engine":true,"mass":20,"fuel_mass":5,
                  "thrust":4,"motor_burn_time":100,"drag_coefficient":0.003,"rvp_induced_drag":0.005,
                  "max_speed":3.5,"rotate_to_motion":true,"turning_factor":{"[[1,inf]]":0.12},
                  "altitude_max_speed_factor":{"[[128,256]]":1.05,"[[256,512]]":1.15},
                  "rvp_aero_steering":true,"rvp_attack_angle_limit_deg":60,"rvp_maxg":22,"rvp_turn_rate_limit":%s},
                 "guidance_data":{"guidance_type":"SACLOS","guidance_tick_range":"[[11,inf]]",
                  "max_guidance_angle":80,"predict_target_pos":true,"enable_inertial_guidance":true,
                  "guidance_target_distance_range":"[[0,1000]]","semi_correction_enabled":true,
                  "semi_correction_stiffness":0.2,"semi_correction_damping":1.5,"semi_correction_wobble":0.01}}
                """.formatted(turnLimit)).getAsJsonObject();
        var weapon = RVP_ProjectileSimulationWeapon.parse(id, source, "");
        for (double altitude : new double[]{164, 304}) {
            for (double targetSpeed : new double[]{0, 40}) {
                var scene = new RVP_ProjectileSimulationScenario();
                scene.id = "saclos_pip_attitude";
                scene.name = id;
                scene.weapon = id;
                scene.ticks = 40;
                scene.position = new double[]{0, altitude, 0};
                scene.target = new double[]{targetSpeed == 0 ? 80 : 0, altitude, 500};
                scene.targetVelocity = new double[]{targetSpeed, 0, 0};
                // 调用真实实体构造与逐刻入口；场景只提供稳定模式取得的实体观测。
                var flight = new RVP_ProjectileEntitySimulation(weapon.data(), weapon.kind(), scene);
                for (int tick = 1; tick <= scene.ticks; tick++) {
                    var projectile = flight.entity();
                    Vec3 beforeBody = projectile.getAttackAngleState().direction();
                    Vec3 beforeVelocity = projectile.getDeltaMovement();
                    var after = flight.step();
                    // 调用实体实际姿态和公共角度工具，直接检查模型所消费的机头变化。
                    double bodyStep = Math.toDegrees(RVP_BallisticTrajectoryMath.angleBetween(
                            beforeBody, projectile.getAttackAngleState().direction()));
                    String sample = id + " 限角=" + turnLimit + " 高度=" + altitude + " 目标速度=" + targetSpeed + " Tick=" + tick;
                    assertTrue(bodyStep <= MAX_BODY_STEP_DEG, sample + " 机头单刻突变=" + bodyStep);
                    if (tick >= 11) assertTrue(flight.guidanceAppliedLastTick(), sample + " 未实际执行 PIP");
                    // 调用实体预算，核对离架 16 刻的硬限角与窗口外的数据限角。
                    var limits = RVP_ProjectileMotion.resolveAeroSteeringLimits(projectile, weapon.data(), 0.1f);
                    // 调用数据解析器取本刻未夹取的原始限角，作为夹取规则的对照输入。
                    double configuredCap = weapon.data().getProjectileData().resolveAeroSteeringLimits(
                            weapon.data().getProjectileVelocity(), projectile.getY(), 0.1f, tick)
                            .turnRateLimitDegPerTick();
                    double expectedCap = configuredCap;
                    if (tick <= RVP_ProjectileMotion.LAUNCH_TURN_LIMIT_TICKS) {
                        expectedCap = configuredCap > 0.0
                                && configuredCap <= RVP_ProjectileMotion.LAUNCH_TURN_LIMIT_DEG
                                ? configuredCap : RVP_ProjectileMotion.LAUNCH_TURN_LIMIT_DEG;
                    }
                    assertEquals(expectedCap, limits.turnRateLimitDegPerTick(), EPSILON);
                    double trackStep = Math.toDegrees(RVP_BallisticTrajectoryMath.angleBetween(beforeVelocity, after.velocity()));
                    assertTrue(trackStep <= expectedCap + 0.01, sample + " 航迹超出限角=" + trackStep);
                    Vec3 axis = beforeVelocity.normalize();
                    double lateralStep = after.velocity().subtract(axis.scale(after.velocity().dot(axis))).length();
                    // 调用共同动压预算，法向速度不计前向加速，仍须遵守实际总 G。
                    double availableG = RVP_AeroSteeringModel.availableGs(beforeVelocity.length(), limits);
                    assertTrue(lateralStep <= availableG * PhysicsEngine.G + EPSILON, sample + " 总 G 超限");
                }
                // 调用正式 PIP 几何解，确保平滑不是靠停止制导或放弃目标实现。
                var after = flight.snapshot();
                var target = scene.targetAt(scene.ticks);
                Vec3 targetVelocity = new Vec3(target.velocity()[0], target.velocity()[1], target.velocity()[2]).scale(0.05);
                var intercept = RVP_PredictiveInterceptMath.solve(after.position(), after.velocity(), flight.targetPosition(), targetVelocity);
                assertTrue(intercept.usable(), id + " 场景应有可用的交会解");
                assertTrue(Math.toDegrees(RVP_BallisticTrajectoryMath.angleBetween(after.velocity(),
                        intercept.point().subtract(after.position()))) < 1.0, id + " 未收敛到交会航向");
            }
        }
    }
}
