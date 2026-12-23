package org.ywzj.rvp.virtualflight.server;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.guidance.RVP_GuidancePhase;
import org.ywzj.rvp.virtualflight.common.RVP_VirtualFlightPhase;
import org.ywzj.rvp.guidance.trajectorymath.virtualguidance.RVP_VirtualTrajectoryState;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_VirtualMissileStateCodecTest {
    /** 攻角姿态与速度独立；NBT 往返不可用速度方向重建机头角。 */
    @Test
    void attackAngleBodySurvivesNbtRoundTrip() {
        // 调用本项目状态构造与快照更新入口，建立速度向 Z、机头偏航 20 度的在途状态。
        RVP_VirtualMissileState original = state();
        RVP_VirtualTrajectoryState angled = new RVP_VirtualTrajectoryState(
                new Vec3(100, 120, -200), new Vec3(0, 0, 10), 0, -20,
                10, 1234.5, 210, 800, -1, 1.25, -2.5);
        original.updateTrajectory(angled);
        // 调用本项目 NBT 编解码器，验证既有姿态字段已经足够承载独立机头，无需新 schema。
        RVP_VirtualMissileState loaded = RVP_VirtualMissileState.load(original.save()).orElseThrow();
        assertEquals(angled, loaded.trajectory());
        assertEquals(-20, loaded.trajectory().yRot());
        assertEquals(1.25, loaded.trajectory().pitchRateDeg());
        assertEquals(-2.5, loaded.trajectory().yawRateDeg());
        assertEquals(new Vec3(0, 0, 10), loaded.trajectory().velocity());
    }

    @Test
    void nbtRoundTripPreservesCompleteRuntimeState() {
        RVP_VirtualMissileState original = state();
        RVP_VirtualMissileState loaded = RVP_VirtualMissileState.load(original.save()).orElseThrow();

        assertEquals(original.flightUuid, loaded.flightUuid);
        assertEquals(original.dimension, loaded.dimension);
        assertEquals(original.weaponId, loaded.weaponId);
        assertEquals(original.ownerUuid, loaded.ownerUuid);
        assertEquals(original.launchPosition, loaded.launchPosition);
        assertEquals(original.trajectory(), loaded.trajectory());
        assertEquals(original.kinematics, loaded.kinematics);
        assertTrue(loaded.kinematics.secondPulseExtinguished());
        assertEquals(List.of(1.5, 2.25), loaded.kinematics.secondPulseManeuverTurnSamples());
        assertEquals(RVP_GuidancePhase.TERMINAL, loaded.snapshot.guidancePhase());
        assertEquals(345, loaded.snapshot.motorBurnEndTick());
        assertEquals(42, loaded.snapshot.secondPulseBurnTimeTick());
        assertTrue(loaded.snapshot.activeRadarOn());
        assertTrue(loaded.snapshot.gpsCruiseVerticalResetApplied());
        assertEquals(new Vec3(1, 2, 3), loaded.snapshot.gpsTargetOffset());
        assertEquals(new Vec3(300, 160, 400), loaded.snapshot.topAttackApexPosition());
        assertEquals(RVP_EntityTrajectoryIntegrator.ID, loaded.trajectoryImplementationId);
        assertEquals(RVP_EntityTrajectoryIntegrator.VERSION, loaded.trajectoryStateVersion);
        assertEquals(RVP_VirtualFlightPhase.RESTORE_WAITING_CHUNKS, loaded.phase);
        assertEquals(2, loaded.restoreAttemptCount);
    }

    @Test
    void rejectsUnsupportedSchemaMissingFieldsAndNonFiniteCoordinates() {
        CompoundTag unsupported = state().save();
        unsupported.putInt("stateSchemaVersion", 999);
        assertTrue(RVP_VirtualMissileState.load(unsupported).isEmpty());

        CompoundTag oldSchema = state().save();
        oldSchema.putInt("stateSchemaVersion", 1);
        assertTrue(RVP_VirtualMissileState.load(oldSchema).isEmpty());

        CompoundTag missing = state().save();
        missing.remove("snapshot");
        assertTrue(RVP_VirtualMissileState.load(missing).isEmpty());

        CompoundTag nonFinite = state().save();
        nonFinite.getCompound("snapshot").getCompound("position").putDouble("x", Double.NaN);
        assertTrue(RVP_VirtualMissileState.load(nonFinite).isEmpty());

        CompoundTag badRate = state().save();
        badRate.getCompound("snapshot").putDouble("yawRateDeg", Double.NaN);
        assertTrue(RVP_VirtualMissileState.load(badRate).isEmpty());

        CompoundTag missingMemory = state().save();
        missingMemory.remove("kinematics");
        assertTrue(RVP_VirtualMissileState.load(missingMemory).isEmpty());
        CompoundTag badHistory = state().save();
        badHistory.getCompound("kinematics").putDouble("previousVerticalSpeed", Double.NaN);
        assertTrue(RVP_VirtualMissileState.load(badHistory).isEmpty());
        CompoundTag incompletePreset = state().save();
        incompletePreset.getCompound("kinematics").remove("presetLaunchPosition");
        assertTrue(RVP_VirtualMissileState.load(incompletePreset).isEmpty());
    }

    /** 缺失运行态角速度安全读零；积分器版本仍由管理器另行检查，不迁移武器 JSON。 */
    @Test
    void absentAngularRatesDefaultToRest() {
        CompoundTag saved = state().save();
        saved.getCompound("snapshot").remove("pitchRateDeg");
        saved.getCompound("snapshot").remove("yawRateDeg");
        var loaded = RVP_VirtualMissileState.load(saved).orElseThrow();
        assertEquals(0.0, loaded.trajectory().pitchRateDeg());
        assertEquals(0.0, loaded.trajectory().yawRateDeg());
    }

    @Test
    void savedDataRoundTripAndDuplicateProtection() {
        RVP_VirtualMissileSavedData data = new RVP_VirtualMissileSavedData();
        RVP_VirtualMissileState state = state();
        assertTrue(data.add(state));
        assertFalse(data.add(state));

        RVP_VirtualMissileSavedData loaded = RVP_VirtualMissileSavedData.load(data.save(new CompoundTag()));
        assertEquals(1, loaded.size());
        assertTrue(loaded.contains(state.flightUuid));
    }

    @Test
    void replacingTrajectoryDoesNotInventGuidanceOrMotorState() {
        RVP_VirtualMissileState state = state();
        RVP_VirtualMissileSnapshot original = state.snapshot;
        RVP_VirtualTrajectoryState advanced = new RVP_VirtualTrajectoryState(
                new Vec3(104, 120.2, -193), new Vec3(4, 0.2, 7), 1, -60,
                9.5, 1242.6, 211, 799, 190);

        state.updateTrajectory(advanced);

        assertEquals(advanced, state.trajectory());
        assertEquals(original.lastGuidancePosition(), state.snapshot.lastGuidancePosition());
        assertEquals(original.guidancePhase(), state.snapshot.guidancePhase());
        assertEquals(original.activeRadarOn(), state.snapshot.activeRadarOn());
        assertEquals(original.activeRadarCatch(), state.snapshot.activeRadarCatch());
        assertEquals(original.activeRadarLostTargetTick(), state.snapshot.activeRadarLostTargetTick());
        assertEquals(original.gpsCruiseVerticalResetApplied(), state.snapshot.gpsCruiseVerticalResetApplied());
        assertEquals(original.topAttackApexReached(), state.snapshot.topAttackApexReached());
        assertEquals(original.topAttackTriggerTick(), state.snapshot.topAttackTriggerTick());
        assertEquals(original.irSeekerGraceUntilTick(), state.snapshot.irSeekerGraceUntilTick());
        assertEquals(original.irSeekerLossGraceStarted(), state.snapshot.irSeekerLossGraceStarted());
    }

    private static RVP_VirtualMissileState state() {
        UUID flight = UUID.fromString("11111111-2222-3333-4444-555555555555");
        ResourceLocation dimension = new ResourceLocation("minecraft", "overworld");
        RVP_VirtualTrajectoryState trajectory = new RVP_VirtualTrajectoryState(
                new Vec3(100, 120, -200), new Vec3(4, 0.2, 7), 3, 25,
                9.5, 1234.5, 210, 800, 190);
        RVP_VirtualMissileSnapshot snapshot = new RVP_VirtualMissileSnapshot(
                trajectory, new Vec3(5000, 70, 6000), new Vec3(4990, 70, 5990), null,
                new Vec3(0.1, 0, -0.2), RVP_GuidancePhase.TERMINAL, 345, 42, true, false, 7, true,
                new Vec3(1, 2, 3), true, new Vec3(0, 80, 0), new Vec3(5000, 70, 6000),
                new Vec3(300, 160, 400), true, 88, 240, true);
        return new RVP_VirtualMissileState(
                flight, dimension, new ResourceLocation("rvp", "test_gps"),
                UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"), null,
                Vec3.ZERO, snapshot,
                // 调用运动记忆构造器，编码测试覆盖点火参考点、顶点历史、非默认风向与二段过载熄火状态。
                new RVP_VirtualMissileKinematics(8.1, 205, 1.2, true,
                        new Vec3(0, 90, 0), new Vec3(20, 300, 0), new Vec3(5000, 300, 6000),
                        true, true, new Vec3(1, 0, 0), new Vec3(0.2, 0, 0.1), new Vec3(0, 2, 0),
                        true, List.of(1.5, 2.25)),
                77, 10, 1000, 1050,
                RVP_EntityTrajectoryIntegrator.ID, RVP_EntityTrajectoryIntegrator.VERSION,
                RVP_VirtualFlightPhase.RESTORE_WAITING_CHUNKS, 50, 12, 2, 1038);
    }
}
