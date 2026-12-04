package org.ywzj.rvp.entity.projectile;

import com.google.gson.JsonParser;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.ywzj.rvp.debug.RVP_ProjectileLifecycleDebug;
import org.ywzj.rvp.guidance.*;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AttackAngleState;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_TargetMotionState;
import org.ywzj.rvp.projectile.simulation.RVP_ProjectileSimulationScenario;
import org.ywzj.rvp.projectile.simulation.RVP_ProjectileSimulationWeapon;

import java.util.ArrayList;
import java.util.List;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** 固定公共意图入口的改前写入顺序；记录实体只旁观调用，全部计算与写入仍执行父类。 */
class RVP_GuidanceIntentExecutionTest {
    /** 独立配置文件交给现有只读解析夹具，不改变公共测试入口的可见性。 */
    @TempDir Path temporary;
    /** 与现有实体制导断言相同的向量精度。 */
    private static final double EPSILON = 1.0E-6;
    /** 区分旧制导点与旧记忆，避免拒绝路径误写被相同初值掩盖。 */
    private static final Vec3 OLD_POINT = new Vec3(-1, 90, -1), OLD_MEMORY = new Vec3(-2, 90, -2);
    /** 意图提供的真实观测点，与初始状态明确不同。 */
    private static final Vec3 TARGET = new Vec3(30, 100, 100);
    /** 无气动限制、无动力变化的共同执行器配置。 */
    private static final String PHYSICAL = "\"velocity\":5,\"has_rocket_engine\":false,"
            + "\"turning_factor\":{\"[[0,inf]]\":1}";
    /** 攻角路径必须实际提交独立姿态，不能靠关掉模式通过。 */
    private static final String ATTACK = ",\"rvp_aero_steering\":true,\"rvp_maxg\":20,"
            + "\"rvp_attack_angle_limit_deg\":60";
    /** 还原调试器的进程级开关及语言。 */
    private boolean debugEnabled;
    /** 原输出语言，避免影响其他测试。 */
    private RVP_ProjectileLifecycleDebug.OutputLanguage debugLanguage;

    @BeforeEach void enableDiagnostics() {
        // 调用现有仿真初始化，专项单跑时也须先准备 Forge 路径再加载诊断器。
        RVP_ProjectileSimulationBootstrap.initialize();
        debugEnabled = RVP_ProjectileLifecycleDebug.isEnabled();
        debugLanguage = RVP_ProjectileLifecycleDebug.getOutputLanguage();
        // 调用现有诊断出口，直接观察生产分支及其发送时点。
        RVP_ProjectileLifecycleDebug.setOutputLanguage(RVP_ProjectileLifecycleDebug.OutputLanguage.EN_US);
        RVP_ProjectileLifecycleDebug.setEnabled(true);
    }

    @AfterEach void restoreDiagnostics() {
        // 调用现有开关和语言入口，还原其他用例的环境。
        RVP_ProjectileLifecycleDebug.setEnabled(debugEnabled);
        RVP_ProjectileLifecycleDebug.setOutputLanguage(debugLanguage);
    }

    @Test void livingEntityUpdatesMemoryAndMotionBeforeEnvelopeRejection() {
        var s = sample(RVP_EnumGuidanceType.SALH, "", "\"guidance_target_distance_range\":\"[[0,10]]\"");
        assertFalse(apply(s, entityIntent(s)));
        assertSame(s.target, s.body.getTargetEntity());
        assertEquals(OLD_POINT, s.body.getTargetPos());
        assertEquals(TARGET, s.body.getLastGuidancePos());
        assertEquals(TARGET, s.body.getGuidanceTargetMotion().position());
        assertEquals(new Vec3(1, 0, 0), s.body.getGuidanceTargetMotion().velocity());
        assertEquals(List.of("memory", "sample"), s.body.writes);
        assertDecision("REJECTED", "TRACK_ENVELOPE");
    }

    @Test void coordinateEnvelopeRejectionDoesNotWriteMemoryOrReplaceMotionHistory() {
        var s = sample(RVP_EnumGuidanceType.GPS, "", "\"guidance_target_distance_range\":\"[[0,10]]\"");
        var previous = s.body.updateGuidanceTargetMotion(s.target, OLD_POINT);
        s.body.writes.clear();
        assertFalse(apply(s, pointIntent(s, false)));
        assertEquals(OLD_POINT, s.body.getTargetPos());
        assertEquals(OLD_MEMORY, s.body.getLastGuidancePos());
        assertEquals(previous, s.body.getGuidanceTargetMotion());
        assertTrue(s.body.writes.isEmpty());
        assertDecision("REJECTED", "TRACK_ENVELOPE");
    }

    @Test void angleRejectionHappensAfterTargetWritesAndSampling() {
        var s = sample(RVP_EnumGuidanceType.SALH, "", "\"max_guidance_angle\":1");
        assertFalse(apply(s, entityIntent(s)));
        assertEquals(TARGET, s.body.getTargetPos());
        assertEquals(TARGET, s.body.getLastGuidancePos());
        assertEquals(List.of("memory", "sample", "memory", "target"), s.body.writes);
        assertDecision("REJECTED", "GUIDANCE_ANGLE");
    }

    @Test void livingEntitySuccessSamplesOnceAndCommitsMotionOnce() {
        var s = sample(RVP_EnumGuidanceType.SALH, "", "");
        assertTrue(apply(s, entityIntent(s)));
        assertSame(s.target, s.body.getTargetEntity());
        assertEquals(List.of("memory", "sample", "memory", "target", "velocity", "pitch", "yaw"), s.body.writes);
        assertDecision("PIP", "NONE");
        assertCommittedOnce(s);
    }

    @Test void coordinateSuccessPreservesCurrentEntityAndItsPreviousMotionHistory() {
        var s = sample(RVP_EnumGuidanceType.GPS, "", "");
        var previous = s.body.updateGuidanceTargetMotion(s.target, OLD_POINT);
        s.body.writes.clear();
        assertTrue(apply(s, pointIntent(s, false)));
        assertSame(s.target, s.body.getTargetEntity());
        assertEquals(previous, s.body.getGuidanceTargetMotion());
        assertEquals(TARGET, s.body.getTargetPos());
        assertEquals(TARGET, s.body.getLastGuidancePos());
        assertDecision("PURSUIT", "NO_ENTITY_TARGET");
        assertCommittedOnce(s);
    }

    @Test void deadEntityWithPointRetainsEntityIntentButDoesNotSampleIt() {
        var s = sample(RVP_EnumGuidanceType.SALH, "", "");
        s.target.discard();
        s.body.writes.clear();
        assertTrue(apply(s, new RVP_GuidanceIntent(true, TARGET, s.target, false, 1, RVP_EnumGuidanceType.SALH)));
        assertSame(s.target, s.body.getTargetEntity());
        assertEquals(RVP_TargetMotionState.EMPTY, s.body.getGuidanceTargetMotion());
        assertEquals(List.of("memory", "target", "velocity", "pitch", "yaw"), s.body.writes);
        // 有引用仍可进入原 PIP 分支，不能把“实体失效”改成“没有实体意图”。
        assertDecision("PIP", "NONE");
        assertCommittedOnce(s);
    }

    @Test void noUsableTargetReturnsBeforeAnyWriteOrDiagnostic() {
        var s = sample(RVP_EnumGuidanceType.SALH, "", "");
        s.target.discard();
        s.body.writes.clear();
        assertFalse(apply(s, entityIntent(s)));
        assertSame(s.target, s.body.getTargetEntity());
        assertEquals(OLD_POINT, s.body.getTargetPos());
        assertEquals(OLD_MEMORY, s.body.getLastGuidancePos());
        assertTrue(s.body.writes.isEmpty());
        assertTrue(decisions().isEmpty());
    }

    @Test void directMotionUsesWireEntryAndClampsInsteadOfRejectingAngle() {
        var s = sample(RVP_EnumGuidanceType.SACLOS, "", "\"max_guidance_angle\":1");
        assertTrue(apply(s, pointIntent(s, true)));
        assertTrue(s.body.rvp$guidanceWireDirectApplied());
        assertVector(new Vec3(5 * Math.sin(Math.toRadians(1)), 0, 5 * Math.cos(Math.toRadians(1))),
                s.body.getDeltaMovement());
        assertEquals(List.of("memory", "target", "yaw", "pitch", "velocity"), s.body.writes);
        assertTrue(decisions().isEmpty(), "原直控入口不补发公共追踪诊断");
        assertCommittedOnce(s);
    }

    @Test void presetBeforeIgnitionReturnsTrueWithMemoryButWithoutProfileOrNewVelocity() {
        var s = sample(RVP_EnumGuidanceType.GPS, ",\"has_rocket_engine\":true,\"ignition_delay_tick\":20",
                "\"preset_cruise_altitude\":200");
        Vec3 before = s.body.getDeltaMovement();
        assertTrue(apply(s, pointIntent(s, false)));
        assertEquals(TARGET, s.body.getTargetPos());
        assertEquals(TARGET, s.body.getLastGuidancePos());
        assertFalse(s.body.hasPresetProfileInitialized());
        assertNull(s.body.getPresetLaunchPos());
        assertFalse(s.body.hasPresetGuidanceMotionAppliedThisTick());
        assertEquals(before, s.body.getDeltaMovement());
        assertEquals(List.of("memory", "target"), s.body.writes);
        assertTrue(decisions().isEmpty());
    }

    @Test void presetWritesTakeoverBetweenVelocityAndFacing() {
        var s = sample(RVP_EnumGuidanceType.GPS, "", "\"preset_cruise_altitude\":200");
        assertTrue(apply(s, pointIntent(s, false)));
        assertTrue(s.body.hasPresetProfileInitialized());
        assertTrue(s.body.hasPresetGuidanceMotionAppliedThisTick());
        assertEquals(List.of("memory", "target", "velocity", "preset", "pitch", "yaw"), s.body.writes);
        assertTrue(decisions().isEmpty());
        assertCommittedOnce(s);
    }

    @Test void initializedPresetDuringColdLaunchWritesVelocityWithoutTakeoverOrFacing() {
        var s = sample(RVP_EnumGuidanceType.GPS, "", "\"preset_cruise_altitude\":200");
        s.body.coldLaunchTimeTick = 20;
        // 调用已有初始化入口，覆盖读回参考点后仍处于冷发射姿态锁定的特殊出口。
        s.body.initializePresetProfile(s.body.position(), new Vec3(0, 200, 50), new Vec3(30, 300, 100));
        assertTrue(RVP_ProjectileMotion.isPreIgnitionAttitudeLocked(s.body));
        Vec3 before = s.body.getDeltaMovement();
        assertTrue(apply(s, pointIntent(s, false)));
        assertEquals(before, s.body.getDeltaMovement());
        assertFalse(s.body.hasPresetGuidanceMotionAppliedThisTick());
        assertEquals(List.of("memory", "target", "velocity"), s.body.writes);
    }

    @Test void deadEntityReferenceStillReceivesTheOriginalIRGrace() {
        var s = sample(RVP_EnumGuidanceType.IR, "", "\"guidance_target_distance_range\":\"[[0,10]]\"");
        s.target.discard();
        // 调用原宽限入口；包线豁免只要求有实体引用，不能在提取时额外要求存活。
        s.body.beginIrSeekerGrace(5);
        assertTrue(apply(s, new RVP_GuidanceIntent(true, TARGET, s.target, false, 1, RVP_EnumGuidanceType.IR)));
        assertEquals(RVP_TargetMotionState.EMPTY, s.body.getGuidanceTargetMotion());
        assertDecision("PIP", "NONE");
        assertCommittedOnce(s);
    }

    @Test void GPSCruiseConsumesVerticalResetOnlyAfterGatesAndOnlyOnce() {
        var s = sample(RVP_EnumGuidanceType.GPS, "", "\"cruise_start_tick\":0,\"cruise_end_horizontal_dist\":1");
        s.body.setDeltaMovement(0, -1, 5);
        assertTrue(apply(s, pointIntent(s, false)));
        assertEquals(0, s.body.getDeltaMovement().y, EPSILON);
        assertEquals(List.of(true), s.body.resets);
        assertEquals(1, s.body.writes.stream().filter("velocity"::equals).count());
        assertDecision("GPS_CRUISE", "NO_ENTITY_TARGET");
        assertCommittedOnce(s);
        s.body.setDeltaMovement(0, -1, 5);
        assertTrue(apply(s, pointIntent(s, false)));
        assertEquals(List.of(true, false), s.body.resets);
        assertTrue(s.body.getDeltaMovement().y < 0, "第二次进入不再清零垂直速度");
        assertCommittedOnce(s);
        var rejected = sample(RVP_EnumGuidanceType.GPS, "", "\"cruise_start_tick\":0,\"max_guidance_angle\":1");
        assertFalse(apply(rejected, pointIntent(rejected, false)));
        assertTrue(rejected.body.resets.isEmpty(), "角度拒绝时尚未消费巡航重置");
    }

    @Test void entityPPNAndUnreachablePIPKeepTheirBranches() {
        var ppn = sample(RVP_EnumGuidanceType.IR, "", "");
        assertTrue(apply(ppn, entityIntent(ppn)));
        assertDecision("PPN", "NONE");
        assertCommittedOnce(ppn);
        var fallback = sample(RVP_EnumGuidanceType.SALH, "", "");
        fallback.target.setDeltaMovement(0, 0, 10);
        assertTrue(apply(fallback, entityIntent(fallback)));
        assertDecision("PIP_FALLBACK_PURSUIT", "NONE");
        assertCommittedOnce(fallback);
    }

    @Test void precomputedAttackAngleCommitsItsStateOnceAndFacingDoesNotOverwriteIt() {
        var s = sample(RVP_EnumGuidanceType.IR, ATTACK, "");
        assertTrue(apply(s, entityIntent(s)));
        assertTrue(s.body.hasAttackAngleApplied());
        assertEquals(1, s.body.writes.stream().filter("attack"::equals).count());
        assertDecision("PPN_ATTACK_ANGLE", "NONE");
        assertCommittedOnce(s);
        assertEquals(1, s.body.writes.stream().filter("load"::equals).count());
        // 已提交结果必须保持到公共出口，finish 也不能二次积分。
        var state = s.body.getAttackAngleState();
        var writes = List.copyOf(s.body.writes);
        RVP_ProjectileMotion.finishAttackAngleGuidance(s.body);
        assertEquals(state, s.body.getAttackAngleState());
        assertEquals(writes, s.body.writes);
    }

    @Test void overheadApproachAndDiveCommitOnceWithOriginalDiagnosticNames() {
        var s = sample(RVP_EnumGuidanceType.IR, "", "\"loft_height_above_target\":30,"
                + "\"loft_overhead_min_launch_distance\":10,\"loft_end_distance\":20");
        assertTrue(apply(s, entityIntent(s)));
        assertEquals(RVP_BaseBullet.OverheadLoftStage.APPROACH, s.body.getOverheadLoftStage());
        assertDecision("OVERHEAD_APPROACH", "null");
        assertCommittedOnce(s);
        s.body.setOverheadLoftStage(RVP_BaseBullet.OverheadLoftStage.DIVE);
        assertTrue(apply(s, entityIntent(s)));
        assertDecision("OVERHEAD_DIVE", "null");
        assertCommittedOnce(s);
    }

    @Test void disabledDiagnosticDoesNotEvaluateItsLazyContext() throws Exception {
        // 调用原诊断私有出口验证关闭时在读取上下文、格式化和试算前返回。
        RVP_ProjectileLifecycleDebug.setEnabled(false);
        var method = RVP_GuidanceRuntimeMath.class.getDeclaredMethod("noteGuidanceDecision",
                RVP_GuidanceRuntimeContext.class, String.class, String.class, Vec3.class,
                org.ywzj.rvp.guidance.trajectorymath.util.RVP_PredictiveInterceptMath.Solution.class,
                org.ywzj.rvp.guidance.trajectorymath.util.RVP_PIPAttackAngleController.Result.class);
        method.setAccessible(true);
        assertDoesNotThrow(() -> method.invoke(null, null, "PURSUIT", "NO_ENTITY_TARGET", null, null, null));
        assertTrue(decisions().isEmpty());
    }

    /** 共同初态固定在第 10 飞行刻，只改变用例明确列出的配置及观测。 */
    private Sample sample(RVP_EnumGuidanceType type, String physical, String guidance) {
        var raw = JsonParser.parseString("{\"type\":\"rvp:missile\",\"projectile_data\":{" + PHYSICAL + physical
                + "},\"guidance_data\":{\"guidance_type\":\"" + type + "\",\"max_guidance_angle\":180,"
                + "\"predict_target_pos\":true,\"predict_target_pos_start_tick\":0,\"ppn_lead_feedforward_ticks\":0"
                + (guidance.isEmpty() ? "" : "," + guidance) + "}}").getAsJsonObject();
        // 调用生产解析器与实体构造器；只用子类旁观原写入入口。
        RVP_ProjectileSimulationWeapon weapon;
        try {
            Files.writeString(temporary.resolve("intent_probe.json"), raw.toString());
            weapon = RVP_ProjectileSimulationWeapon.read(temporary, "rvp:intent_probe");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        var scene = new RVP_ProjectileSimulationScenario();
        scene.id = "intent-execution"; scene.name = "意图写入时点"; scene.weapon = "rvp:intent_probe";
        scene.position = new double[]{0, 100, 0};
        var flight = new RVP_ProjectileEntitySimulation(weapon.data(), weapon.kind(), scene, RecordingMissile::new);
        var body = (RecordingMissile) flight.entity();
        var target = new Marker(EntityType.MARKER, body.level());
        target.setPos(TARGET); target.setBoundingBox(new AABB(TARGET, TARGET)); target.setDeltaMovement(1, 0, 0);
        body.setTargetEntity(target); body.setGuidanceTargetPos(OLD_POINT); body.rememberGuidancePos(OLD_MEMORY);
        body.tickCount = 10;
        var context = new RVP_GuidanceRuntimeContext(body, weapon.data(),
                RVP_GuidanceModelResolver.resolveActive(weapon.data(), RVP_GuidancePhase.MAIN));
        body.writes.clear();
        return new Sample(body, target, context);
    }

    /** 按原入口准备单刻状态，随后只执行一次公共意图方法。 */
    private static boolean apply(Sample s, RVP_GuidanceIntent intent) {
        s.body.prepareKinematicGuidanceTick();
        s.body.writes.clear();
        boolean result = RVP_GuidanceRuntimeMath.applyIntent(s.context, intent);
        // 输出完整可比状态，报告保留实际返回值与写入时点，改后仍使用完全相同的输入。
        System.out.println("intent-state tick=" + s.body.getFlightTickCount() + " source=" + intent.sourceType()
                + " entity=" + (intent.aimEntity() != null) + " alive=" + (intent.aimEntity() != null && intent.aimEntity().isAlive())
                + " direct=" + intent.directMotion() + " result=" + result + " writes=" + s.body.writes
                + " target=" + s.body.getTargetPos() + " memory=" + s.body.getLastGuidancePos()
                + " motion=" + s.body.getGuidanceTargetMotion() + " velocity=" + s.body.getDeltaMovement()
                + " pitch=" + s.body.getXRot() + " yaw=" + s.body.getYRot()
                + " presetInitialized=" + s.body.hasPresetProfileInitialized()
                + " presetApplied=" + s.body.hasPresetGuidanceMotionAppliedThisTick());
        return result;
    }

    /** 调用生产意图工厂，保留实体引用与实体存活两种条件。 */
    private static RVP_GuidanceIntent entityIntent(Sample s) {
        return RVP_GuidanceIntent.entity(s.target, false, 1, s.context.active().guidanceType());
    }

    /** 调用生产意图工厂，坐标路径不隐式替换当前实体。 */
    private static RVP_GuidanceIntent pointIntent(Sample s, boolean direct) {
        return RVP_GuidanceIntent.point(TARGET, direct, 1, s.context.active().guidanceType());
    }

    /** 诊断来自真实监测器的内存历史，不在测试中复制分派逻辑。 */
    private static List<String> decisions() {
        return RVP_ProjectileLifecycleDebug.dumpSnapshot(null).lines().filter(line -> line.contains("event=GUIDANCE")).toList();
    }

    /** 对照实际分支、原因，并保留全部诊断到 JUnit 输出供改前改后比较。 */
    private static void assertDecision(String branch, String reason) {
        var lines = decisions();
        assertFalse(lines.isEmpty());
        assertTrue(lines.get(lines.size() - 1).contains("branch=" + branch + " reason=" + reason), lines.toString());
        System.out.println("intent-decision " + lines.get(lines.size() - 1));
    }

    /** 每次有效写回恰好提交一次速度和两轴姿态，并检查诊断发生在提交之后。 */
    private static void assertCommittedOnce(Sample s) {
        for (String field : List.of("velocity", "pitch", "yaw")) {
            assertEquals(1, s.body.writes.stream().filter(field::equals).count(), field + " " + s.body.writes);
        }
        if (!decisions().isEmpty()) {
            assertEquals(s.body.decisionsAtVelocity, decisions().size() - 1, "公共诊断在速度写回后发送");
        }
    }

    /** 按现有实体制导精度逐分量对照。 */
    private static void assertVector(Vec3 expected, Vec3 actual) {
        assertEquals(expected.x, actual.x, EPSILON);
        assertEquals(expected.y, actual.y, EPSILON);
        assertEquals(expected.z, actual.z, EPSILON);
    }

    private record Sample(/** 只旁观写入的真实导弹。 */ RecordingMissile body,
                          /** 由用例提供当前观测的实体。 */ Marker target,
                          /** 生产解析的活动阶段上下文。 */ RVP_GuidanceRuntimeContext context) {}

    /** 所有覆盖方法都调用父类，只记录调用次数和先后，不替代数学或运动实现。 */
    private static final class RecordingMissile extends RVP_MissileEntity {
        /** 本次意图执行的写入顺序；构造父类时尚未初始化。 */
        private final List<String> writes = new ArrayList<>();
        /** 巡航重置每次消费的真实返回值。 */
        private final List<Boolean> resets = new ArrayList<>();
        /** 提交速度时已有诊断条数，用于确认日志仍在出口之后。 */
        private int decisionsAtVelocity;

        private RecordingMissile(EntityType<? extends Projectile> type, Level level) { super(type, level); }
        /** 父类构造阶段也会设置速度和姿态，此时不采样。 */
        private void note(String field) { if (writes != null) writes.add(field); }
        @Override public void setDeltaMovement(Vec3 velocity) {
            note("velocity");
            if (writes != null) decisionsAtVelocity = decisions().size();
            super.setDeltaMovement(velocity);
        }
        @Override public void setXRot(float pitch) { note("pitch"); super.setXRot(pitch); }
        @Override public void setYRot(float yaw) { note("yaw"); super.setYRot(yaw); }
        @Override public void rememberGuidancePos(Vec3 point) { note("memory"); super.rememberGuidancePos(point); }
        @Override public void setGuidanceTargetPos(Vec3 point) { note("target"); super.setGuidanceTargetPos(point); }
        @Override public RVP_TargetMotionState updateGuidanceTargetMotion(Entity entity, Vec3 point) {
            note("sample"); return super.updateGuidanceTargetMotion(entity, point);
        }
        @Override public void markPresetGuidanceMotionAppliedThisTick() { note("preset"); super.markPresetGuidanceMotionAppliedThisTick(); }
        @Override public void setAttackAngleState(RVP_AttackAngleState state) { note("attack"); super.setAttackAngleState(state); }
        @Override public void recordAeroLoadFactor(double load) { note("load"); super.recordAeroLoadFactor(load); }
        @Override public boolean consumeGPSCruiseVerticalResetPending() {
            boolean pending = super.consumeGPSCruiseVerticalResetPending(); resets.add(pending); return pending;
        }
    }
}
