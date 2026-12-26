package org.ywzj.rvp.projectile.simulation;

import com.google.gson.JsonParser;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileEntitySimulation;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AttackAngleState;
import org.ywzj.rvp.guidance.*;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_PredictiveInterceptMath;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_ProportionalNavigationMath;

import static org.junit.jupiter.api.Assertions.*;

/** 通过真实弹体和正式意图执行器验证准入、配置门控及高抛交接，不替换转向或运动实现。 */
class RVP_EntityPPNGuidanceTest {
    /** 构造可解析验证的瞬时航迹；1 表示无气动模式下的完整执行器响应。 */
    private static final String PROJECTILE = "\"velocity\":5,\"has_rocket_engine\":false,"
            + "\"turning_factor\":{\"[[0,inf]]\":1}";
    /** 与解析角度比较的浮点容差。 */
    private static final double EPSILON = 1.0E-6;

    /**
     * @param flight 真实生产构造器初始化的弹体环境
     * @param target 仅提供当前坐标和速度的观测实体
     * @param context 正式配置解析器产生的活动阶段
     */
    private record Sample(RVP_ProjectileEntitySimulation flight, Marker target,
                          RVP_GuidanceRuntimeContext context) {}

    @ParameterizedTest
    @EnumSource(value = RVP_EnumGuidanceType.class, names = {"IR", "AIR", "ARH", "SARH"})
    void onlyAuthorizedEntitySeekersExecuteTheAnalyticPPNCommand(RVP_EnumGuidanceType type) {
        var sample = sample("rvp:missile", type, PROJECTILE, "", RVP_GuidancePhase.MAIN);
        // 调用正式捕获入口，ARH/AIR 的中继实体意图不能冒充弹上寻的。
        sample.flight.entity().markAutonomousSeekerCatch();
        // 调用正式意图执行器；该几何 PPN 转角为 0.03 弧度，PIP 的提前角约为 0.20 弧度。
        assertTrue(apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, type)));
        assertVector(new Vec3(5 * Math.sin(0.03), 0, 5 * Math.cos(0.03)), sample.flight.entity().getDeltaMovement());
    }

    @ParameterizedTest
    @EnumSource(value = RVP_EnumGuidanceType.class, names = {"GPS", "ARM", "SALH", "LH", "SACLOS", "HITL_TV"})
    void otherEntityIntentPathsKeepTheirExistingPIP(RVP_EnumGuidanceType type) {
        var sample = sample("rvp:missile", type, PROJECTILE, "", RVP_GuidancePhase.MAIN);
        assertTrue(apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, type)));
        // 恒速解析相遇点要求横向速度恰为目标的 1 格/刻；不应被 PPN 的约 0.15 替代。
        assertEquals(1, sample.flight.entity().getDeltaMovement().x, EPSILON);
    }

    @Test
    void bombsCoordinateMemoryAndDirectControlNeverEnterPPN() {
        var bomb = sample("rvp:bomb", RVP_EnumGuidanceType.IR, PROJECTILE, "", RVP_GuidancePhase.MAIN);
        assertTrue(apply(bomb, RVP_GuidanceIntent.entity(bomb.target, false, 1, RVP_EnumGuidanceType.IR)));
        assertEquals(1, bomb.flight.entity().getDeltaMovement().x, EPSILON);
        var point = sample("rvp:missile", RVP_EnumGuidanceType.IR, PROJECTILE, "", RVP_GuidancePhase.MAIN);
        assertTrue(apply(point, RVP_GuidanceIntent.point(point.target.position(), false, 1, RVP_EnumGuidanceType.IR)));
        assertEquals(0, point.flight.entity().getDeltaMovement().x, EPSILON);
        var direct = sample("rvp:missile", RVP_EnumGuidanceType.IR, PROJECTILE, "", RVP_GuidancePhase.MAIN);
        assertTrue(apply(direct, RVP_GuidanceIntent.point(direct.target.position(), true, 1, RVP_EnumGuidanceType.IR)));
        assertEquals(0, direct.flight.entity().getDeltaMovement().x, EPSILON);
    }

    @Test
    void originalPredictionSwitchStartTickAndZeroGainStillGateTheNewLaw() {
        for (String setting : new String[]{"\"predict_target_pos\":false", "\"predict_target_pos_start_tick\":10",
                "\"predict_target_pos_gain\":0"}) {
            var sample = sample("rvp:missile", RVP_EnumGuidanceType.IR, PROJECTILE, setting, RVP_GuidancePhase.MAIN);
            assertTrue(apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, RVP_EnumGuidanceType.IR)));
            assertEquals(0, sample.flight.entity().getDeltaMovement().x, EPSILON, setting);
        }
        var stronger = sample("rvp:missile", RVP_EnumGuidanceType.IR, PROJECTILE,
                "\"predict_target_pos_gain\":5", RVP_GuidancePhase.MAIN);
        apply(stronger, RVP_GuidanceIntent.entity(stronger.target, false, 1, RVP_EnumGuidanceType.IR));
        assertEquals(5 * Math.sin(0.05), stronger.flight.entity().getDeltaMovement().x, EPSILON);
    }

    @Test
    void explicitZeroGAndDisabledActuatorResponseCannotBeBypassed() {
        for (String physical : new String[]{PROJECTILE.replace(":1}", ":0}"),
                PROJECTILE + ",\"rvp_aero_steering\":true,\"rvp_attack_angle_limit_deg\":60,\"rvp_maxg\":0"}) {
            var sample = sample("rvp:missile", RVP_EnumGuidanceType.IR, physical, "", RVP_GuidancePhase.MAIN);
            Vec3 before = sample.flight.entity().getDeltaMovement();
            apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, RVP_EnumGuidanceType.IR));
            assertVector(before, sample.flight.entity().getDeltaMovement());
        }
    }

    @Test
    void decoyHoldAndTopAttackKeepTheirOriginalGuidanceWhileSecondPulseWaitAllowsPPN() {
        var jammed = sample("rvp:missile", RVP_EnumGuidanceType.IR, PROJECTILE, "", RVP_GuidancePhase.MAIN);
        // 调用正式反制保持入口，不能仅在测试里伪造 PPN 资格布尔值。
        jammed.flight.entity().markJamGracePeriod();
        apply(jammed, RVP_GuidanceIntent.entity(jammed.target, false, 1, RVP_EnumGuidanceType.IR));
        assertEquals(0, jammed.flight.entity().getDeltaMovement().x, EPSILON);
        String dualPulse = PROJECTILE.replace("\"has_rocket_engine\":false", "\"has_rocket_engine\":true")
                + ",\"motor_burn_time\":1,\"second_pulse\":true,\"second_pulse_thrust\":1,"
                + "\"second_pulse_burn_time\":10,\"second_pulse_trigger_distance\":20";
        var waiting = sample("rvp:missile", RVP_EnumGuidanceType.IR, dualPulse, "", RVP_GuidancePhase.MAIN);
        waiting.flight.entity().tickCount = 20;
        assertTrue(waiting.context.data().getProjectileData().usesSecondPulse());
        apply(waiting, RVP_GuidanceIntent.entity(waiting.target, false, 1, RVP_EnumGuidanceType.IR));
        assertVector(new Vec3(5 * Math.sin(0.03), 0, 5 * Math.cos(0.03)),
                waiting.flight.entity().getDeltaMovement());
        assertEquals(-1, waiting.flight.entity().getSecondPulseStartTick(), "制导只读取等待状态，不能提前点火");
        var topAttack = sample("rvp:missile", RVP_EnumGuidanceType.IR, PROJECTILE,
                "\"top_attack_height\":30", RVP_GuidancePhase.MAIN);
        apply(topAttack, RVP_GuidanceIntent.entity(topAttack.target, false, 1, RVP_EnumGuidanceType.IR));
        assertEquals(0, topAttack.flight.entity().getDeltaMovement().x, EPSILON);
        assertTrue(topAttack.flight.entity().getDeltaMovement().y > 0);
    }

    @Test
    void GPSTerminalSeekerUsesPPNEvenForAStationaryEntity() {
        var sample = sample("rvp:missile", RVP_EnumGuidanceType.GPS,
                PROJECTILE + ",\"rvp_aero_steering\":true,\"rvp_maxg\":1000", "", RVP_GuidancePhase.TERMINAL);
        sample.target.setPos(30, 164, 100);
        sample.target.setBoundingBox(new AABB(sample.target.position(), sample.target.position()));
        sample.target.setDeltaMovement(Vec3.ZERO);
        assertTrue(apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, RVP_EnumGuidanceType.IR)));
        // r=(30,0,100)、v=(0,0,5)，PPN 请求转角为 450/10900 弧度。
        assertEquals(5 * Math.sin(450.0 / 10900.0), sample.flight.entity().getDeltaMovement().x, EPSILON);
    }

    @Test
    void fullLoftKeepsPIPAndZeroLoftOrAutonomousCatchUsesPPN() {
        for (boolean caught : new boolean[]{false, true}) {
            var sample = sample("rvp:missile", RVP_EnumGuidanceType.ARH, PROJECTILE,
                    "\"loft_height_above_target\":30,\"loft_end_distance\":20,\"loft_blend_distance\":20",
                    RVP_GuidancePhase.MAIN);
            if (caught) ((RVP_MissileEntity) sample.flight.entity()).markAutonomousSeekerCatch();
            apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, RVP_EnumGuidanceType.ARH));
            if (caught) assertEquals(0, sample.flight.entity().getDeltaMovement().y, EPSILON);
            else assertTrue(sample.flight.entity().getDeltaMovement().y > 1, "满高抛阶段必须保留原路线请求");
        }
    }

    @Test
    void fullLoftWithDisabledAeroAppliesTheOriginalTurningFactorExactlyOnce() {
        String physical = PROJECTILE.replace(":1}", ":0.1}");
        var sample = sample("rvp:missile", RVP_EnumGuidanceType.ARH, physical,
                "\"loft_height_above_target\":30,\"loft_end_distance\":20,\"loft_blend_distance\":20",
                RVP_GuidancePhase.MAIN);
        var entity = sample.flight.entity();
        // 调用保留的原 PIP 入口计算满高抛基线；新衔接不能把 0.1 响应再缩成约 0.01。
        Vec3 expected = RVP_GuidanceRuntimeMath.steerPredictiveIntercept(entity, entity.position(),
                entity.getDeltaMovement(), sample.target.position().add(0, 30, 0),
                sample.target.getDeltaMovement(), entity.getDeltaMovement().length(), 0.1F);
        assertTrue(apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, RVP_EnumGuidanceType.ARH)));
        assertVector(expected, entity.getDeltaMovement());
    }

    /** 捕获得比预测起始刻早时，原瞄点要保持到能够接管；半程辅助高度与 PIP 权重都应减半。 */
    @Test
    void earlyAutonomousCatchKeepsLoftUntilHandoverCanFadeIt() {
        var type = RVP_EnumGuidanceType.ARH;
        var sample = sample("rvp:missile", type, PROJECTILE,
                "\"predict_target_pos_start_tick\":2,\"loft_height_above_target\":30,"
                        + "\"loft_end_distance\":80,\"loft_blend_distance\":40",
                RVP_GuidancePhase.MAIN, true);
        var missile = sample.flight.entity();
        // 调用共同目标构造，固定相对几何，水平距离 100 格时原高抛偏移为 15 格。
        moveTarget(sample, new Vec3(0, 164, 100), Vec3.ZERO);
        Vec3 incoming = new Vec3(0, 0, 5);
        var intent = RVP_GuidanceIntent.entity(sample.target, false, 1, type);
        int[] ticks = {0, 1, 2, 7, 12};
        double[] weights = {1, 1, 1, 0.5, 0};
        for (int index = 0; index < ticks.length; index++) {
            missile.tickCount = ticks[index];
            missile.setDeltaMovement(incoming);
            // 调用捕获入口，在预测起始刻之前确认同一个目标。
            if (ticks[index] == 1) missile.markAutonomousSeekerCatch();
            if (ticks[index] == 7) {
                // 调用正式运行态保存与恢复，确认接续高抛点的标志与时钟一起恢复。
                var runtime = missile.saveVirtualRuntimeData();
                missile.clearTarget();
                missile.restoreVirtualRuntimeData(runtime);
            }
            // 调用正式制导入口，检查过渡各刻提交给实体的速度。
            assertTrue(apply(sample, intent));
            Vec3 lead = new Vec3(0, 15 * weights[index], 100).normalize().scale(5);
            // 调用球面混合工具，用已知半程高度与权重构造期望方向。
            assertVector(RVP_ProportionalNavigationMath.blendDirectionRequest(incoming, incoming, lead, weights[index]),
                    missile.getDeltaMovement());
        }
        // 调用清锁入口模拟同一次自主捕获下重新获得观测，此时不应把已经收回的高度抬起。
        missile.clearTarget();
        missile.setDeltaMovement(incoming);
        assertTrue(apply(sample, intent));
        assertVector(incoming, missile.getDeltaMovement());
    }

    /** 普通高抛的气动前视不能改变捕获时的目标记忆，也不能在换源后重启。 */
    @ParameterizedTest
    @EnumSource(value = RVP_EnumGuidanceType.class, names = {"ARH", "AIR"})
    void dynamicLoftKeepsTheRealObservationAcrossCaptureAndTargetChange(RVP_EnumGuidanceType type) {
        // 使用显式高过载排除执行端限角，只观察参考高度与接管时钟。
        var sample = sample("rvp:missile", type,
                PROJECTILE + ",\"rvp_aero_steering\":true,\"rvp_maxg\":1000",
                "\"loft_height_above_target\":30,\"loft_end_distance\":80,\"loft_blend_distance\":40",
                RVP_GuidancePhase.MAIN, true);
        var shot = sample.flight.entity();
        Vec3 real = new Vec3(0, 164, 100);
        Vec3 incoming = new Vec3(0, 0, 5);
        // 固定相同的实体位置与速度，捕获首刻应延续前一刻的动态高度。
        moveTarget(sample, real, Vec3.ZERO);
        var intent = RVP_GuidanceIntent.entity(sample.target, false, 1, type);
        shot.setDeltaMovement(incoming);
        assertTrue(apply(sample, intent));
        Vec3 before = shot.getDeltaMovement();
        assertTrue(before.y > 0 && before.y < new Vec3(0, 15, 100).normalize().scale(5).y);
        shot.tickCount++;
        shot.markAutonomousSeekerCatch();
        shot.setDeltaMovement(incoming);
        assertTrue(apply(sample, intent));
        assertVector(before, shot.getDeltaMovement());
        assertVector(real, shot.getLastGuidancePos());

        // 清锁并换一个同高度的目标实体，原高抛参考不应再次生效。
        shot.clearTarget();
        Marker other = new Marker(EntityType.MARKER, shot.level());
        Vec3 moved = real.add(0, 0, 30);
        other.setPos(moved);
        other.setBoundingBox(new AABB(moved, moved));
        shot.tickCount++;
        shot.setDeltaMovement(incoming);
        assertTrue(apply(sample, RVP_GuidanceIntent.entity(other, false, 1, type)));
        assertVector(incoming, shot.getDeltaMovement());
        assertVector(moved, shot.getLastGuidancePos());
    }

    /** 调用正式执行器及单刻准备，测试只替换目标观测，不提前运行额外一次气动积分。 */
    private static boolean apply(Sample sample, RVP_GuidanceIntent intent) {
        sample.flight.entity().prepareKinematicGuidanceTick();
        return RVP_GuidanceRuntimeMath.applyIntent(sample.context, intent);
    }

    /** 从当前 schema 构造真实实体，保留生产配置默认值，避免测试依赖硬编码武器 ID。 */
    private static Sample sample(String kind, RVP_EnumGuidanceType type, String physical, String extra,
                                 RVP_GuidancePhase phase) {
        return sample(kind, type, physical, extra, phase, false);
    }

    /** 可保留默认接管窗口的构造入口；显式零窗口用于解析纯 PPN 断言。 */
    private static Sample sample(String kind, RVP_EnumGuidanceType type, String physical, String extra,
                                 RVP_GuidancePhase phase, boolean feedForward) {
        var json = JsonParser.parseString("{\"type\":\"" + kind + "\",\"projectile_data\":{" + physical
                + "},\"guidance_data\":{\"guidance_type\":\"" + type + "\",\"predict_target_pos\":true,"
                + "\"predict_target_pos_start_tick\":0,\"max_guidance_angle\":180"
                + (feedForward ? "" : ",\"ppn_lead_feedforward_ticks\":0")
                + (phase == RVP_GuidancePhase.TERMINAL ? ",\"terminal_guidance\":{\"guidance_type\":\"IR\","
                    + "\"predict_target_pos\":true,\"max_guidance_angle\":180}" : "")
                + (extra.isEmpty() ? "" : "," + extra) + "}}").getAsJsonObject();
        // 调用生产武器解析与真实弹体环境；场景只提供目标的当前平移速度。
        var weapon = RVP_ProjectileSimulationWeapon.parse("rvp:probe", json, "0".repeat(64));
        var scene = new RVP_ProjectileSimulationScenario();
        scene.id = "ppn-intent"; scene.name = "实体 PPN 接入验证"; scene.weapon = "rvp:probe";
        scene.target = new double[]{0, 164, 100}; scene.targetVelocity = new double[]{20, 0, 0};
        var flight = new RVP_ProjectileEntitySimulation(weapon.data(), weapon.kind(), scene);
        Marker target = new Marker(EntityType.MARKER, flight.entity().level());
        target.setPos(0, 164, 100); target.setBoundingBox(new AABB(target.position(), target.position()));
        target.setDeltaMovement(1, 0, 0);
        // 调用正式活动配置解析，末段测试同样继承主段增益和总飞行计时。
        var context = new RVP_GuidanceRuntimeContext(flight.entity(), weapon.data(),
                RVP_GuidanceModelResolver.resolveActive(weapon.data(), phase));
        return new Sample(flight, target, context);
    }

    /** 把测试目标搬到指定位置与速度；Marker 的包围盒必须同步，否则瞄准点仍留在旧位置。 */
    private static void moveTarget(Sample sample, Vec3 position, Vec3 velocity) {
        sample.target.setPos(position.x, position.y, position.z);
        sample.target.setBoundingBox(new AABB(position, position));
        sample.target.setDeltaMovement(velocity);
    }

    /** 远距目标也必须在捕获后的固定窗口结束时持续使用 PPN，覆盖默认窗口和显式立即接管。 */
    @ParameterizedTest
    @EnumSource(value = RVP_EnumGuidanceType.class, names = {"IR", "AIR", "ARH", "SARH"})
    void capturedSeekerFinishesHandoverEvenWhenInterceptIsStillFarAway(RVP_EnumGuidanceType type) {
        Vec3 targetPosition = new Vec3(0, 164, 600);
        Vec3 targetVelocity = new Vec3(3.25, 0, 0);
        Sample enabled = sample("rvp:missile", type, PROJECTILE, "",
                RVP_GuidancePhase.MAIN, true);
        moveTarget(enabled, targetPosition, targetVelocity);
        // 调用捕获入口并固定每刻几何，只让接管时钟变化，避免航迹变化掩盖算法选择。
        enabled.flight.entity().markAutonomousSeekerCatch();
        var intercept = RVP_PredictiveInterceptMath.solve(enabled.flight.entity().position(),
                new Vec3(0, 0, 5), targetPosition, targetVelocity);
        assertTrue(intercept.usable());
        Vec3 expectedLead = intercept.point().subtract(enabled.flight.entity().position())
                .normalize().scale(5);
        var ppn = RVP_ProportionalNavigationMath.solve(enabled.flight.entity().position(),
                new Vec3(0, 0, 5), targetPosition, targetVelocity, 3);
        for (int tick : new int[]{0, 5, 10, 30}) {
            enabled.flight.entity().tickCount = tick;
            enabled.flight.entity().setDeltaMovement(0, 0, 5);
            assertTrue(apply(enabled, RVP_GuidanceIntent.entity(enabled.target, false, 1, type)));
            double weight = tick == 0 ? 1.0 : tick == 5 ? 0.5 : 0.0;
            // 调用球面混合核对中点和两端，PIP 相遇时间始终远大于默认 10 Tick。
            assertVector(RVP_ProportionalNavigationMath.blendDirectionRequest(new Vec3(0, 0, 5),
                    ppn.requestedVelocity(), expectedLead, weight), enabled.flight.entity().getDeltaMovement());
        }
        Sample disabled = sample("rvp:missile", type, PROJECTILE, "",
                RVP_GuidancePhase.MAIN, false);
        moveTarget(disabled, targetPosition, targetVelocity);
        disabled.flight.entity().markAutonomousSeekerCatch();
        assertTrue(apply(disabled, RVP_GuidanceIntent.entity(disabled.target, false, 1, type)));
        assertVector(ppn.requestedVelocity(), disabled.flight.entity().getDeltaMovement());
    }

    /** 关闭混合也不能让中继目标提前成为弹上寻的，实际捕获后才使用 PPN。 */
    @ParameterizedTest
    @EnumSource(value = RVP_EnumGuidanceType.class, names = {"AIR", "ARH"})
    void relayKeepsPIPUntilTheSeekerActuallyCatches(RVP_EnumGuidanceType type) {
        var sample = sample("rvp:missile", type, PROJECTILE, "", RVP_GuidancePhase.MAIN);
        assertTrue(apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, type)));
        assertEquals(1, sample.flight.entity().getDeltaMovement().x, EPSILON);
        sample.flight.entity().markAutonomousSeekerCatch();
        sample.flight.entity().setDeltaMovement(0, 0, 5);
        assertTrue(apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, type)));
        assertEquals(5 * Math.sin(0.03), sample.flight.entity().getDeltaMovement().x, EPSILON);
    }

    /** 机头与速度分离时，同时验证实体/坐标包线入口和正式意图执行，覆盖误拒绝与误放行。 */
    @ParameterizedTest
    @EnumSource(value = RVP_EnumGuidanceType.class, names = {"IR", "AIR", "ARH", "SARH"})
    void seekerTrackAngleUsesBodyInsteadOfVelocity(RVP_EnumGuidanceType type) {
        var sample = sample("rvp:missile", type, PROJECTILE, "\"max_guidance_angle\":60", RVP_GuidancePhase.MAIN);
        var missile = sample.flight.entity();
        missile.markAutonomousSeekerCatch();
        missile.setAttackAngleState(new RVP_AttackAngleState(0, -30, 0, 0));
        Vec3 target = missile.position().add(100 * Math.sin(Math.toRadians(70)), 0,
                100 * Math.cos(Math.toRadians(70)));
        moveTarget(sample, target, Vec3.ZERO);
        assertTrue(RVP_GuidanceRuntimeGeometry.passesTrackLimits(missile, sample.target, sample.context.active()));
        assertTrue(RVP_GuidanceRuntimeGeometry.passesTrackLimits(missile, target, sample.context.active()));
        assertTrue(apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, type)));
        missile.setDeltaMovement(0, 0, 5);
        missile.setAttackAngleState(new RVP_AttackAngleState(0, -70, 0, 0));
        moveTarget(sample, missile.position().add(0, 0, 100), Vec3.ZERO);
        assertFalse(RVP_GuidanceRuntimeGeometry.passesTrackLimits(missile, sample.target, sample.context.active()));
        assertFalse(apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, type)));
    }

    /** 接管时间保存到正式运行态，重建后不重启；失锁清目标后再开始一次新的接管。 */
    @Test
    void handoverClockSurvivesRuntimeRestoreAndRestartsOnTargetLoss() {
        var sample = sample("rvp:missile", RVP_EnumGuidanceType.IR, PROJECTILE, "", RVP_GuidancePhase.MAIN, true);
        sample.flight.entity().tickCount = 20;
        apply(sample, RVP_GuidanceIntent.entity(sample.target, false, 1, RVP_EnumGuidanceType.IR));
        sample.flight.entity().tickCount = 25;
        var saved = sample.flight.entity().saveVirtualRuntimeData();
        var restored = sample("rvp:missile", RVP_EnumGuidanceType.IR, PROJECTILE, "", RVP_GuidancePhase.MAIN, true);
        restored.flight.entity().restoreVirtualRuntimeData(saved);
        assertEquals(5, restored.flight.entity().updatePPNHandoverTicks());
        assertEquals(5, restored.flight.entity().updatePPNHandoverTicks(), "同刻查询不得增加接管时间");
        restored.flight.entity().clearTarget();
        assertEquals(0, restored.flight.entity().updatePPNHandoverTicks());
    }

    /** 逐分量比较实体已提交速度，不能只检查理想数学结果。 */
    private static void assertVector(Vec3 expected, Vec3 actual) {
        assertEquals(expected.x, actual.x, EPSILON);
        assertEquals(expected.y, actual.y, EPSILON);
        assertEquals(expected.z, actual.z, EPSILON);
    }
}
