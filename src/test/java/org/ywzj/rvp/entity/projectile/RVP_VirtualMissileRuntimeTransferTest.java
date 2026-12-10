package org.ywzj.rvp.entity.projectile;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.ChunkEntities;
import net.minecraft.world.level.entity.EntityPersistentStorage;
import net.minecraft.world.level.entity.LevelCallback;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_GuidancePhase;
import org.ywzj.rvp.hitl.RVP_HitlLockSnapshot.Status;
import org.ywzj.rvp.virtualflight.common.RVP_VirtualFlightPhase;
import org.ywzj.rvp.virtualflight.server.RVP_EntityTrajectoryIntegrator;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileState;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** 验证真实原版索引移出/重入、全类型运行态交接、空目标和实际操控序号，不依赖游戏窗口。 */
class RVP_VirtualMissileRuntimeTransferTest {
    /** 内存测试配置的武器标识，与第 0 批固化样本一致。 */
    private static final ResourceLocation WEAPON_ID = ResourceLocation.tryParse("rvp:runtime_transfer_test");
    /** 两份基线存档中同一枚弹体的稳定身份。 */
    private static final UUID BASELINE_FLIGHT = UUID.fromString("00000000-0000-0000-0000-000000000042");
    /** 捕获刻及读档后重新加入场景的 Marker 身份。 */
    private static final UUID BASELINE_TARGET = UUID.fromString("00000000-0000-0000-0000-000000000043");

    /** 独立运行交接测试也先准备真实注册表元信息。 */
    @org.junit.jupiter.api.BeforeAll
    static void initialize() { RVP_ProjectileSimulationBootstrap.initialize(); }

    /** 显式实体 NBT 保留阶段和末段接管锁存；飞行龄、自主捕获和实时目标由新实体重新开始。 */
    @Test
    void baselineEntityNbtKeepsHandoffAndUsesTerminalSourceOnItsNextTick() throws Exception {
        // 复用无网络参考实体，调用原版 load 读入基线版本 saveWithoutId 写出的全部字段。
        var missile = baselineMissile();
        missile.load(readBaseline("entity-captured.snbt"));
        assertCapturedFlight(missile, 0, 16);
        assertFalse(missile.hasAutonomousSeekerCatch());
        assertNull(missile.getTargetEntity());
        assertNull(missile.getTargetPos());
        assertEquals(0, missile.getAutonomousSeekerLostTargetTick());

        // 按世界调度顺序推进一刻，完整实体 tick 自己选择制导源并结算失去目标的计时。
        missile.setOldPosAndRot();
        missile.tickCount++;
        ((RVP_ProjectileSimulationLevel) missile.level()).observeTick(5);
        missile.tick();
        assertCapturedFlight(missile, 1, 20);
        assertEquals(RVP_EnumGuidanceType.ARH, missile.getActiveSourceType());
        assertNull(missile.getTargetEntity());
        assertNull(missile.getTargetPos());
        assertFalse(missile.hasAutonomousSeekerCatch());
        assertEquals(1, missile.getAutonomousSeekerLostTargetTick());
    }

    /** 虚拟记录使用相同捕获刻，读回后仍按 UUID 绑定目标，并接续原有飞行龄。 */
    @Test
    void baselineVirtualStateRebindsCapturedTargetAndContinuesItsNextTick() throws Exception {
        var fixture = baselineMissile();
        // 调用虚拟记录读取和积分器重建入口；期望值直接来自固化样本，测试不重新保存输入。
        var saved = RVP_VirtualMissileState.load(readBaseline("virtual-captured.snbt")).orElseThrow();
        var missile = RVP_EntityTrajectoryIntegrator.getOrCreateEntity(
                fixture.level(), saved, fixture.getRvpData(), null, null);
        assertCapturedFlight(missile, 4, 16);
        assertTrackedBaselineTarget(missile);

        // 调用生产虚拟积分器推进第 5 刻，从实际分派结果核对制导源。
        ((RVP_ProjectileSimulationLevel) fixture.level()).observeTick(5);
        RVP_EntityTrajectoryIntegrator.step(fixture.level(), saved, fixture.getRvpData(), null, null);
        assertCapturedFlight(missile, 5, 20);
        assertTrackedBaselineTarget(missile);
        assertEquals(RVP_EnumGuidanceType.ARH, missile.getActiveSourceType());
    }

    @Test
    void originalObjectLeavesVanillaTrackingAndTickingThenRejoinsWithTheSameIdentity() {
        var missile = missile("HITL_CLOS_TV");
        missile.rvp$setHitlSteeringInput(12, -8, 4);
        var lifecycle = new Lifecycle();
        var manager = new PersistentEntitySectionManager<Entity>(Entity.class, lifecycle, new Storage());
        manager.updateChunkStatus(missile.chunkPosition(), Visibility.TICKING);
        assertTrue(manager.addNewEntityWithoutEvent(missile));
        assertSame(missile, manager.getEntityGetter().get(missile.getId()));
        assertEquals(1, lifecycle.ticking);
        assertEquals(1, lifecycle.tracking);
        var uuid = missile.getUUID();
        int id = missile.getId();

        // 调用生产交接，原版真实回调必须同步停止实体调度、追踪并移出空间索引。
        missile.detachForVirtualMidcourse();
        assertNull(manager.getEntityGetter().get(id));
        assertFalse(manager.isLoaded(uuid));
        assertEquals(0, lifecycle.ticking);
        assertEquals(0, lifecycle.tracking);
        assertEquals(0, lifecycle.destroyed, "转换不是击毁，不能触发原版销毁回调");
        assertTrue(missile.isAlive());
        assertTrue(missile.isVirtualMidcourseTarget());
        assertEquals(12, missile.rvp$getHitlInputYaw());

        missile.prepareVirtualMidcourseRestoration();
        assertTrue(manager.addNewEntityWithoutEvent(missile));
        assertSame(missile, manager.getEntityGetter().get(id));
        assertEquals(uuid, missile.getUUID());
        assertEquals(1, lifecycle.ticking);
        assertEquals(1, lifecycle.tracking);
        assertFalse(missile.isVirtualMidcourseTarget());
        assertEquals(-8, missile.rvp$getHitlInputPitch());
        assertTrue(missile.hasWorldDependentMidcourseMotion(), "恢复后的短暂冷却防止反复转换");
    }

    @Test
    void controlInputAndAntiRadiationCountermeasuresSurviveActualSavedDataRoundTrip() {
        var missile = missile("HITL_CLOS_TV");
        missile.rvp$setHitlSteeringInput(12, -8, 40);
        missile.saclosOffsetVec = new Vec3(1, 2, 3);
        missile.saclosVelVec = new Vec3(0.1, 0.2, 0.3);
        missile.antiRadiationMemoryLeftTick = 81;
        missile.antiRadiationSignalAcquired = true;
        missile.dircmJamRemainTick = 23;
        missile.dircmHitlTemporary = true;
        missile.ecmActiveJamRemainTick = 17;
        missile.airburstDist = 800;
        missile.airburstTravelled = 333;
        missile.selfDestructTravelled = 444;
        missile.bounceFuseCountdown = 5;
        missile.radarUplinkTargeting = true;
        missile.getGuidancePhaseState().restore(RVP_GuidancePhase.TERMINAL);
        var state = state(missile);
        CompoundTag before = missile.saveVirtualRuntimeData();

        // 调用生产存档和重建入口，而不是另写一份“看起来相同”的字段复制。
        var loaded = RVP_VirtualMissileState.load(state.save()).orElseThrow();
        assertTrue(loaded.radarUplinkTargeting);
        var rebuilt = RVP_EntityTrajectoryIntegrator.createEntity(missile.level(), loaded, missile.getRvpData(), null, null);
        assertEquals(before, rebuilt.saveVirtualRuntimeData());
        assertEquals(missile.createVirtualMidcourseSnapshot(), rebuilt.createVirtualMidcourseSnapshot());
        rebuilt.rvp$setHitlSteeringInput(-30, 30, 39);
        assertEquals(12, rebuilt.rvp$getHitlInputYaw(), "旧操控序号不能因恢复而重新生效");
        rebuilt.rvp$setHitlSteeringInput(-10, 5, 41);
        assertEquals(-10, rebuilt.rvp$getHitlInputYaw());
        assertEquals(5, rebuilt.rvp$getHitlInputPitch());
    }

    /** 合并后的电视脱锁状态必须跨越完整存档/重建链，烟内点不能被再次随机改写。 */
    @Test
    void hitlFrozenPointAndBreakReasonSurviveVirtualSavedDataRebuild() {
        for (Status status : List.of(Status.POINT, Status.SMOKE, Status.OCCLUDED, Status.SPEED, Status.NONE)) {
            var missile = missile("HITL_TV");
            Vec3 frozen = status == Status.NONE ? null : new Vec3(80, 30, 160);
            // 调用实际脱锁入口，再走生产存档和重建，验证新增状态能接入本地虚拟弹生命周期。
            missile.rvp$freezeHitlTarget(frozen, status);
            var loaded = RVP_VirtualMissileState.load(state(missile).save()).orElseThrow();
            var rebuilt = RVP_EntityTrajectoryIntegrator.createEntity(missile.level(), loaded, missile.getRvpData(), null, null);
            assertEquals(status, rebuilt.rvp$getHitlPointStatus());
            assertEquals(frozen, rebuilt.getTargetPos());
            assertEquals(missile.rvp$getHitlLockSnapshot(), rebuilt.rvp$getHitlLockSnapshot());
        }
    }

    /** 真实弹与虚拟弹必须都能点锁地面表面，同时拒绝锁住地面背后的坐标。 */
    @Test
    void realAndVirtualTVDesignationShareSurfaceToleranceAndOcclusion() {
        for (boolean virtual : List.of(false, true)) {
            var missile = missile("HITL_TV");
            missile.setVirtualMidcourseTarget(virtual);
            Vec3 surface = new Vec3(8, 0, 16);
            // 调用实际电视指定入口，完整执行反制和只读地形射线，不能绕过服务端接纳门。
            missile.rvp$setHitlDesignatedTarget(surface);
            assertEquals(surface, missile.getTargetPos(), "可见地面表面应允许点锁");
            assertEquals(Status.POINT, missile.rvp$getHitlPointStatus());
            missile.rvp$setHitlDesignatedTarget(new Vec3(8, -4, 16));
            assertEquals(surface, missile.getTargetPos(), "遮挡后保留最后有效点");
            assertEquals(Status.OCCLUDED, missile.rvp$getHitlPointStatus());
            Vec3 end = missile.position().lerp(surface, 1.2);
            missile.rvp$setHitlDesignatedRayEnd(end);
            assertTrue(missile.getTargetPos().distanceToSqr(surface) < 1.0E-6,
                    "客户端缺少地形命中时应由服务端解析到地面表面");
            assertEquals(Status.POINT, missile.rvp$getHitlPointStatus());
        }
    }

    /** 跳弹余下的半刻位移只属于碰撞当刻，转虚拟后应继续按完整一刻的速度飞行。 */
    @Test
    void virtualFlightAfterRicochetMatchesRebuiltRuntime() {
        // 数值环境没有网络接收者，通过正式视觉字段关闭火花广播，碰撞和反射仍执行生产实现。
        var missile = missile("NONE", "\"collision_data\":{\"bounce\":1,\"bounce_strength\":1,\"bounce_min_block_hardness\":0},"
                + "\"effects_data\":{\"vehicle_impact_sparks\":false,\"impact_particle\":\"none\"}");
        missile.setPos(0.25, 1, 0.25);
        missile.setDeltaMovement(new Vec3(2, -2, 0));
        missile.updateCount = 20;
        // 调用真实碰撞扫掠和运动方法，建立一次地面跳弹及其仅供当刻使用的剩余位移。
        missile.performAmmoEntityTickHit(missile.position(), missile.position().add(missile.getDeltaMovement()));
        assertEquals(1, missile.bouncesConsumed, "场景必须确实触发一次跳弹");
        assertTrue(missile.motionDisplacement(missile.getDeltaMovement()).lengthSqr()
                < missile.getDeltaMovement().lengthSqr(), "碰撞刻应只推进反弹后的剩余时长");
        missile.tickMotion();
        var loaded = RVP_VirtualMissileState.load(state(missile).save()).orElseThrow();
        // 调用生产重建得到相同持久状态，原对象交接必须与重建后的下一刻结果一致。
        var rebuilt = RVP_EntityTrajectoryIntegrator.createEntity(missile.level(), loaded, missile.getRvpData(), null, null);
        missile.setVirtualMidcourseTarget(true);
        missile.tickVirtualMidcourseFlight();
        rebuilt.tickVirtualMidcourseFlight();
        assertEquals(rebuilt.position(), missile.position());
        assertEquals(rebuilt.getDeltaMovement(), missile.getDeltaMovement());
        assertEquals(rebuilt.flightDistance, missile.flightDistance, 1.0e-9);
    }

    @Test
    void liveTargetUuidRebindsAndAnUnguidedMissileMayHaveNoTarget() {
        var missile = missile("IR");
        var level = (RVP_ProjectileSimulationLevel) missile.level();
        var target = new Marker(EntityType.MARKER, level);
        target.setPos(500, 100, 200);
        level.addObserver(target);
        missile.setTargetEntity(target);
        var loaded = RVP_VirtualMissileState.load(state(missile).save()).orElseThrow();
        var restored = RVP_EntityTrajectoryIntegrator.createEntity(level, loaded, missile.getRvpData(), null, null);
        assertSame(target, restored.getTargetEntity());

        var unguided = missile("NONE");
        unguided.clearTarget();
        var noTarget = RVP_VirtualMissileState.load(state(unguided).save()).orElseThrow();
        assertNull(noTarget.snapshot.targetPosition());
        var free = RVP_EntityTrajectoryIntegrator.createEntity(unguided.level(), noTarget, unguided.getRvpData(), null, null);
        free.tickVirtualMidcourseFlight();
        assertTrue(free.isAlive());
        assertEquals(unguided.getFlightTickCount() + 1, free.getFlightTickCount());
    }

    @Test
    void lostAirCatchKeepsDesignationMemoryAndHandoffAcrossRebuild() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var missile = initializeMissile(new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), level, WEAPON_ID), """
                {"life":100,"projectile_data":{"velocity":4,"gravity":0},
                 "guidance_data":{"guidance_type":"AIR","scan_interval_tick":1,"active_radar_activation_range":100,
                  "guidance_target_distance_range":"[[0,100]]","enable_inertial_guidance":true}}
                """);
        var target = new Marker(EntityType.MARKER, level);
        target.setPos(0, 100, 50);
        level.addObserver(target);
        // 单独置入已有的末段锁存，区分它与下一刻由主段 AIR 实际获得的本次捕获。
        var runtime = missile.saveVirtualRuntimeData();
        runtime.putBoolean("terminalSeekerCaptured", true);
        missile.restoreVirtualRuntimeData(runtime);
        // 由实际制导刻捕获一个失锁后仍可按 UUID 解析的指定目标。
        missile.rvp$setActiveSeekerDesignatedTarget(target);
        missile.setTargetPos(target.position());
        missile.tickVirtualMidcourseFlight();
        assertSame(target, missile.getTargetEntity());
        assertTrue(missile.hasAutonomousSeekerCatch());
        assertTrue(missile.hasTerminalSeekerCaptured());
        assertEquals(target.position(), missile.getTargetPos());
        // 失锁当刻父类先采样仍存活的当前目标，随后 AIR 才清捕获；下刻不再读取目标的新位置。
        Vec3 memory = new Vec3(500, 100, 200);
        target.setPos(memory);
        missile.tickVirtualMidcourseFlight();
        assertLostAirState(missile, target, memory);
        target.setPos(650, 100, 200);

        // 用生产存读档及积分器重绑同一指定身份，复验下一刻不会恢复已丢失的捕获。
        var loaded = RVP_VirtualMissileState.load(state(missile).save()).orElseThrow();
        var restored = RVP_EntityTrajectoryIntegrator.getOrCreateEntity(level, loaded, missile.getRvpData(), null, null);
        assertLostAirState(restored, target, memory);
        RVP_EntityTrajectoryIntegrator.step(level, loaded, missile.getRvpData(), null, null);
        assertEquals(3, restored.getFlightTickCount());
        assertLostAirState(restored, target, memory);
    }

    private static void assertLostAirState(RVP_MissileEntity missile, Entity designated, Vec3 memory) {
        assertNull(missile.getTargetEntity());
        assertSame(designated, missile.rvp$getActiveSeekerDesignatedTargetEntity());
        assertEquals(memory, missile.getTargetPos());
        assertEquals(memory, missile.getLastGuidancePos());
        assertFalse(missile.hasAutonomousSeekerCatch());
        assertTrue(missile.hasTerminalSeekerCaptured());
    }

    @Test
    void virtualRightClickDetonationWaitsForRealWorldRestoration() {
        var missile = missile("HITL_CLOS_TV");
        missile.setVirtualMidcourseTarget(true);
        missile.rvp$hitlDetonate();
        assertTrue(missile.hasVirtualHitlDetonationPending());
        assertTrue(missile.isAlive());
        assertTrue(missile.needsVirtualWorldRestoration());
    }

    @Test
    void pausedDesignationAndPendingUplinkSurviveSaveAndConfigurationRebuild() {
        var missile = missile("HITL_TV", "\"submunition_data\":{\"gps_release_max_distance\":10}");
        var state = state(missile);
        var cached = RVP_EntityTrajectoryIntegrator.getOrCreateEntity(
                missile.level(), state, missile.getRvpData(), null, null);
        state.phase = RVP_VirtualFlightPhase.RESTORE_WAITING_CHUNKS;
        Vec3 designated = new Vec3(500, 200, 700);
        cached.setGuidanceTargetPos(designated);
        cached.setSubmunitionGPSTarget(designated);
        // 等待期间没有任何飞行 Tick，新的指定点也必须进入实际存档和配置重建。
        var saved = RVP_VirtualMissileState.load(state.save()).orElseThrow();
        assertEquals(designated, saved.snapshot.targetPosition());
        var rebuilt = RVP_EntityTrajectoryIntegrator.createEntity(
                missile.level(), state, missile.getRvpData(), null, null);
        assertEquals(designated, rebuilt.getTargetPos());

        Vec3 uplink = new Vec3(-100, 180, 900);
        state.updateTargetPosition(uplink);
        // 调用真实存读档，保留已排队的坐标和待消费标志，原计算对象仍停在上一帧。
        var queued = state.save();
        var pending = RVP_VirtualMissileState.load(queued).orElseThrow();
        assertTrue(pending.save().getBoolean("guidanceTargetOverridePending"));
        assertEquals(uplink, pending.snapshot.targetPosition());
        assertEquals(uplink, pending.snapshot.lastGuidancePosition());
        assertUplinkTargets(cached, designated);

        // 用有效但不同的记忆点辨别重建写入：若在补子弹药点时也重写制导点，会覆盖这份记忆。
        var probe = queued.copy();
        probe.getCompound("snapshot").getCompound("lastGuidancePosition").putDouble("y", 181);
        var distinct = RVP_VirtualMissileState.load(probe).orElseThrow();
        var restored = RVP_EntityTrajectoryIntegrator.createEntity(missile.level(), distinct, missile.getRvpData(), null, null);
        assertUplinkTargets(restored, uplink);
        assertEquals(new Vec3(-100, 181, 900), restored.getLastGuidancePos());
        assertTrue(distinct.save().getBoolean("guidanceTargetOverridePending"));

        // 调用生产重建后先写一个不同的点，下一刻只有消费了待更新坐标才会回到 uplink。
        var resumed = RVP_EntityTrajectoryIntegrator.getOrCreateEntity(
                missile.level(), pending, missile.getRvpData(), null, null);
        assertUplinkTargets(resumed, uplink);
        assertTrue(pending.save().getBoolean("guidanceTargetOverridePending"));
        resumed.setGuidanceTargetPos(designated);
        resumed.setSubmunitionGPSTarget(designated);
        RVP_EntityTrajectoryIntegrator.step(missile.level(), pending, missile.getRvpData(), null, null);
        assertFalse(pending.save().getBoolean("guidanceTargetOverridePending"));
        assertUplinkTargets(resumed, uplink);
        // 调用相同飞行入口再推进一刻，已消费的上行不能覆盖后到的指定点。
        resumed.setGuidanceTargetPos(designated);
        resumed.setSubmunitionGPSTarget(designated);
        RVP_EntityTrajectoryIntegrator.step(missile.level(), pending, missile.getRvpData(), null, null);
        assertUplinkTargets(resumed, designated);
    }

    /** 从实际制导点和虚拟运行态中的子弹药 GPS 点，分别检查本刻消费的坐标。 */
    private static void assertUplinkTargets(RVP_MissileEntity missile, Vec3 expected) {
        assertEquals(expected, missile.getTargetPos());
        var gps = missile.saveVirtualRuntimeData().getCompound("submunitionGpsTarget");
        assertEquals(expected, new Vec3(gps.getDouble("x"), gps.getDouble("y"), gps.getDouble("z")));
    }

    @Test
    void knownCollisionAndPayloadDeadlinesRequireRestorationBeforeWorldEffects() {
        var missile = missile("NONE");
        assertFalse(missile.needsVirtualWorldRestoration());
        missile.setDeltaMovement(new Vec3(0, -60, 0));
        assertTrue(missile.needsVirtualWorldRestoration(), "已知地面应在运动穿越之前要求恢复");

        var nearby = missile("NONE");
        var target = new Marker(EntityType.MARKER, nearby.level());
        target.setPos(0, 100, 6);
        ((RVP_ProjectileSimulationLevel) nearby.level()).addObserver(target);
        assertTrue(nearby.needsVirtualWorldRestoration(), "已加载实体的近场不能跳过真实碰撞链");

        var carrier = missile("NONE", """
                "submunition_data":{"releases":[{"delay_tick":7,"release_events":3,
                  "payloads":[{"weapon_id":"rvp:test_payload","count":1}]}]}
                """);
        carrier.setVirtualMidcourseTarget(true);
        int ticks = 0;
        while (!carrier.needsVirtualWorldRestoration() && ticks < 20) {
            carrier.tickVirtualMidcourseFlight(); ticks++;
        }
        assertEquals(5, ticks, "提前两刻恢复，虚拟段只推进未到期的布撒计时");
        var runnerState = carrier.submunitionRunner.saveVirtualState();
        assertEquals(3, runnerState.getList("waves", 10).getCompound(0).getInt("remaining"),
                "虚拟段不得消耗波次或生成子体");
        var rebuilt = RVP_EntityTrajectoryIntegrator.createEntity(carrier.level(),
                RVP_VirtualMissileState.load(state(carrier).save()).orElseThrow(), carrier.getRvpData(), null, null);
        assertEquals(runnerState, rebuilt.submunitionRunner.saveVirtualState());
        assertTrue(rebuilt.needsVirtualWorldRestoration());
    }

    @Test
    void sourceAndHitHistoryUseUuidsWhenRuntimeEntityIdsChangeAfterRestart() {
        var missile = missile("ARM");
        var emitter = new Marker(EntityType.MARKER, missile.level());
        ((RVP_ProjectileSimulationLevel) missile.level()).addObserver(emitter);
        missile.preselectedVehicleId = emitter.getId();
        missile.dircmSourceVehicleId = emitter.getId();
        missile.jammingSourceVehicleId = emitter.getId();
        missile.directHitIds.add(emitter.getId());
        missile.radiationPulseTickMap.put(((long) emitter.getId() << 32) | 2, 7);
        var saved = RVP_VirtualMissileState.load(state(missile).save()).orElseThrow();

        var restarted = RVP_ProjectileSimulationLevel.create(0, null);
        var sameEmitter = new Marker(EntityType.MARKER, restarted);
        sameEmitter.setUUID(emitter.getUUID());
        restarted.addObserver(sameEmitter);
        assertNotEquals(emitter.getId(), sameEmitter.getId());
        var restored = RVP_EntityTrajectoryIntegrator.createEntity(restarted, saved, missile.getRvpData(), null, null);
        assertEquals(sameEmitter.getId(), restored.preselectedVehicleId);
        assertEquals(sameEmitter.getId(), restored.dircmSourceVehicleId);
        assertEquals(sameEmitter.getId(), restored.jammingSourceVehicleId);
        assertEquals(java.util.Set.of(sameEmitter.getId()), restored.directHitIds);
        assertEquals(java.util.Map.of(((long) sameEmitter.getId() << 32) | 2, 7), restored.radiationPulseTickMap);
    }

    @Test
    void virtualInterceptorSavesDesignationAndCanRebindAfterItsTargetIsRebuiltLater() {
        var interceptor = missile("ARH");
        var payload = missile("NONE");
        var level = (RVP_ProjectileSimulationLevel) interceptor.level();
        var payloadState = state(payload);
        var target = RVP_EntityTrajectoryIntegrator.getOrCreateEntity(level, payloadState, payload.getRvpData(), null, null);
        org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileSavedData.get(level).add(payloadState);
        interceptor.rvp$setActiveSeekerDesignatedTarget(target);
        var interceptorState = RVP_VirtualMissileState.load(state(interceptor).save()).orElseThrow();
        assertEquals(target.getUUID(), interceptorState.runtimeData.getUUID("activeSeekerDesignatedUuid"));

        var restarted = RVP_ProjectileSimulationLevel.create(0, null);
        var loadedPayload = RVP_VirtualMissileState.load(payloadState.save()).orElseThrow();
        var saved = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileSavedData.get(restarted);
        saved.add(interceptorState); saved.add(loadedPayload);
        // 调用正式重建入口，刻意让拦截弹先于被拦截弹创建，覆盖读档中的引用顺序。
        var rebuiltInterceptor = RVP_EntityTrajectoryIntegrator.getOrCreateEntity(
                restarted, interceptorState, interceptor.getRvpData(), null, null);
        assertNull(rebuiltInterceptor.rvp$getActiveSeekerDesignatedTargetEntity());
        var rebuiltTarget = RVP_EntityTrajectoryIntegrator.getOrCreateEntity(
                restarted, loadedPayload, payload.getRvpData(), null, null);
        // 与管理器第二遍相同，全部身份建立后再用原运行态重绑，不用旧整数编号猜测目标。
        rebuiltInterceptor.restoreVirtualRuntimeData(interceptorState.runtimeData);
        assertSame(rebuiltTarget, rebuiltInterceptor.rvp$getActiveSeekerDesignatedTargetEntity());
        assertSame(rebuiltTarget, rebuiltInterceptor.getTargetEntity());
    }

    @Test
    void corruptedRuntimeSteeringAndMissingOptionalGPSExtensionAreHandled() {
        var missile = missile("HITL_CLOS_TV");
        var saved = state(missile).save();
        saved.getCompound("runtimeData").putFloat("hitlInputYaw", Float.NaN);
        assertTrue(RVP_VirtualMissileState.load(saved).isEmpty());
        var invalidLock = state(missile).save();
        invalidLock.getCompound("runtimeData").putString("hitlPointStatus", "INVALID");
        assertTrue(RVP_VirtualMissileState.load(invalidLock).isEmpty(), "坏脱锁状态不能进入弹体重建");
        var gps = state(missile("GPS")).save();
        gps.remove("runtimeData");
        assertTrue(RVP_VirtualMissileState.load(gps).isPresent(), "原有 GPS 存档无需迁移即可继续读取");
    }

    /** 直接读固定 SNBT，由原版解析器保留整数、字节、数组及浮点类型。 */
    private static CompoundTag readBaseline(String file) throws Exception {
        try (var input = RVP_VirtualMissileRuntimeTransferTest.class.getResourceAsStream("/guidance/baseline/" + file)) {
            assertNotNull(input, file);
            return TagParser.parseTag(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /** 两种存档共享第 4 刻的 GPS/ARH 配置，世界只提供该刻已移动至 z=65 的原目标。 */
    private static RVP_MissileEntity baselineMissile() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var target = new Marker(EntityType.MARKER, level);
        target.setUUID(BASELINE_TARGET);
        target.setPos(0, 100, 65);
        // 提供同 UUID 的目标，真实读档逻辑决定是否按身份重绑。
        level.addObserver(target);
        var missile = new RVP_VirtualEntityTrajectoryParityTest.ReferenceMissile(RVP_Entities.RVP_MISSILE.get(), level, WEAPON_ID);
        return initializeMissile(missile, """
                {"type":"rvp:missile","life":10000,"projectile_data":{"velocity":4,"gravity":0},
                 "guidance_data":{"guidance_type":"GPS","terminal_guidance":{"guidance_type":"ARH",
                   "guidance_start_tick":2,"scan_interval_tick":2,"active_radar_activation_range":100}},
                 "virtual_midcourse_data":{"enabled":true}}
                """);
    }

    /** 核对两条路径都保存的状态；实际分派记录要等恢复后执行制导才会产生。 */
    private static void assertCapturedFlight(RVP_MissileEntity missile, int tick, int z) {
        assertEquals(BASELINE_FLIGHT, missile.getUUID());
        assertEquals(RVP_GuidancePhase.TERMINAL, missile.getGuidancePhaseState().phase());
        assertTrue(missile.hasTerminalSeekerCaptured());
        assertEquals(RVP_EnumGuidanceType.ARH, missile.getActiveGuidanceType());
        assertEquals(tick, missile.getFlightTickCount());
        assertEquals(new Vec3(0, 100, z), missile.position());
        assertEquals(new Vec3(0, 0, 4), missile.getDeltaMovement());
    }

    /** 虚拟记录恢复捕获标志、目标身份与末次坐标，丢失计时仍为零。 */
    private static void assertTrackedBaselineTarget(RVP_MissileEntity missile) {
        assertTrue(missile.hasAutonomousSeekerCatch());
        assertNotNull(missile.getTargetEntity());
        assertEquals(BASELINE_TARGET, missile.getTargetEntity().getUUID());
        assertEquals(new Vec3(0, 100, 65), missile.getTargetPos());
        assertEquals(0, missile.getAutonomousSeekerLostTargetTick());
    }

    /** 当前 schema 的真实配置，所有武器只存在测试内存，不修改权威载具包。 */
    private static RVP_MissileEntity missile(String guidance) {
        return missile(guidance, "");
    }

    /** 可附加真实引信/布撒配置，让恢复预检实际读取正式数据而非测试开关。 */
    private static RVP_MissileEntity missile(String guidance, String extra) {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var missile = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), level, WEAPON_ID);
        return initializeMissile(missile, """
                {"type":"rvp:missile","life":10000,
                 "projectile_data":{"velocity":4,"gravity":0},
                 "guidance_data":{"guidance_type":"%s","hitl_right_click_detonate":true},
                 %s
                 "virtual_midcourse_data":{"enabled":true}}
                """.formatted(guidance, extra.isBlank() ? "" : extra + ","));
    }

    /** 用正式配置解析与发射初始化，为读档前的新对象建立相同的武器配置和初值。 */
    private static RVP_MissileEntity initializeMissile(RVP_MissileEntity missile, String json) {
        var data = GsonUtil.GSON.fromJson(json, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        data.setWeaponId(WEAPON_ID);
        missile.initFromWeapon(data, RVP_EnumWeaponKind.MISSILE, null, null, new Vec3(0, 100, 0),
                new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 4));
        return missile;
    }

    /** 与生产容器一致，用完整基础快照和额外运行态建立独立存档。 */
    private static RVP_VirtualMissileState state(RVP_MissileEntity missile) {
        var state = new RVP_VirtualMissileState(missile.getUUID(), missile.level().dimension().location(),
                missile.getWeaponId(), null, null, missile.position(), missile.createVirtualMidcourseSnapshot(),
                missile.createVirtualMidcourseKinematics(), missile.getId(), 0, 0, 0,
                RVP_EntityTrajectoryIntegrator.ID, RVP_EntityTrajectoryIntegrator.VERSION,
                RVP_VirtualFlightPhase.VIRTUAL_CRUISE, 0, 0, 0, 0);
        state.runtimeData = missile.saveVirtualRuntimeData();
        return state;
    }

    /** 只观测原版生命周期，不替代原版索引的增删实现。 */
    private static final class Lifecycle implements LevelCallback<Entity> {
        /** 正被世界逐刻调度的实体数。 */ private int ticking;
        /** 正被世界追踪的实体数。 */ private int tracking;
        /** 原版认为已经销毁的次数，转换时应为零。 */ private int destroyed;
        @Override public void onCreated(Entity entity) { }
        @Override public void onDestroyed(Entity entity) { destroyed++; }
        @Override public void onTickingStart(Entity entity) { ticking++; }
        @Override public void onTickingEnd(Entity entity) { ticking--; }
        @Override public void onTrackingStart(Entity entity) { tracking++; }
        @Override public void onTrackingEnd(Entity entity) { tracking--; }
        @Override public void onSectionChange(Entity entity) { }
    }

    /** 测试持久化边界不读写真实世界，仍使用原版区块实体容器。 */
    private static final class Storage implements EntityPersistentStorage<Entity> {
        @Override public CompletableFuture<ChunkEntities<Entity>> loadEntities(ChunkPos position) {
            return CompletableFuture.completedFuture(new ChunkEntities<>(position, List.of()));
        }
        @Override public void storeEntities(ChunkEntities<Entity> entities) { }
        @Override public void flush(boolean force) { }
    }
}
