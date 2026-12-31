package org.ywzj.rvp.entity.projectile;

import org.mockito.Mockito;
import org.ywzj.rvp.server.warn.RVP_MissileWarnService;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.client.state.RVP_ClientSaclosGuidance;
import org.ywzj.rvp.countermeasure.RVP_Decoy;
import org.ywzj.rvp.countermeasure.RVP_EnumCountermeasureType;
import org.ywzj.rvp.guidance.*;
import org.ywzj.rvp.guidance.runtime.RVP_RuntimeTerminalSeekerHandoff;
import org.ywzj.rvp.weapon.core.RVP_ProjectileWeapon;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.custom.sync.PartUnitSyncData;
import org.ywzj.vehicle.custom.weapon.VehicleWeaponIndex;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 真导弹、真主段及末段制导；仅用可指定方向的武器站替代操作手外部输入。 */
class RVP_TerminalSeekerHandoffTest {
    @BeforeAll static void initialize() { RVP_ProjectileSimulationBootstrap.initialize(); }

    /** 同一飞行刻反复查询，实体与 HUD 只读相同输入，搜索阶段仍可与实际操纵段不同。 */
    @ParameterizedTest
    @CsvSource({"MAIN,false,true,SALH", "TERMINAL,false,true,SALH",
            "TERMINAL,true,true,ARH", "TERMINAL,false,false,ARH"})
    void entityAndHudReadEffectiveStage(RVP_GuidancePhase search, boolean captured,
                                       boolean retainMain, RVP_EnumGuidanceType expected) {
        Fixture f = new Fixture("SALH", "ARH", ",\"retain_main_guidance_until_capture\":" + retainMain);
        f.m.tickCount = 40;
        // 搜索门此刻已经满足，只读查询本身不能推进 MAIN 或触发捕获。
        f.m.getGuidancePhaseState().restore(search);
        if (captured) f.m.markTerminalSeekerCaptured();
        for (int read = 0; read < 2; read++) {
            // 走弹体基类、导弹子类与实际 HUD 三个生产入口。
            assertEquals(expected, f.m.resolveEffectiveGuidanceType());
            assertEquals(expected, f.m.getActiveGuidanceType());
            assertEquals(expected == RVP_EnumGuidanceType.SALH, f.m.rvp$isInSaclosGuidanceStage());
            assertEquals(expected == RVP_EnumGuidanceType.SALH, RVP_ClientSaclosGuidance.isInSaclosPhase(f.m));
            // 搜索段与配置快照分别断言，能发现类型正确但返回了错误阶段的情况。
            var config = f.m.getGuidancePhaseState().resolveEffectiveConfig(f.data, captured);
            assertEquals(expected == RVP_EnumGuidanceType.SALH ? RVP_GuidancePhase.MAIN : RVP_GuidancePhase.TERMINAL,
                    config.phase());
            assertEquals(search, f.m.getGuidancePhaseState().phase());
            assertEquals(captured, f.m.hasTerminalSeekerCaptured());
        }
    }

    /** 给只有武器 ID 的显示实体提供真实索引条目，查询结束后还原原索引。 */
    @Test void indexedWeaponSuppliesHandoffPolicyToEntityAndHud() {
        Fixture f = new Fixture("SALH", "ARH", "");
        var id = f.data.getWeaponId();
        var proxy = new RVP_MissileEntity(RVP_Entities.RVP_MISSILE.get(), f.level, id);
        var manager = CommonAssetsManager.vehicleWeaponManager();
        var indexes = manager.getIndexes();
        try {
            RVP_ProjectileSimulationBootstrap.write(manager.getClass(), manager, "indexes",
                    Map.of(id, new VehicleWeaponIndex<>(id, null, f.data)));
            proxy.tickCount = 40;
            proxy.getGuidancePhaseState().restore(RVP_GuidancePhase.TERMINAL);
            assertNull(proxy.getRvpData());
            assertSame(f.data, RVP_ClientSaclosGuidance.resolveWeaponData(proxy));
            // 缺少发射期配置时，仍按索引中的等待规则和本地交接标志判断。
            assertAll(() -> assertTrue(proxy.rvp$isInSaclosGuidanceStage()),
                    () -> assertTrue(RVP_ClientSaclosGuidance.isInSaclosPhase(proxy)));
            proxy.markTerminalSeekerCaptured();
            assertFalse(proxy.rvp$isInSaclosGuidanceStage());
            assertFalse(RVP_ClientSaclosGuidance.isInSaclosPhase(proxy));
        } finally {
            RVP_ProjectileSimulationBootstrap.write(manager.getClass(), manager, "indexes", indexes);
        }
    }

    /** 保留双方自己的类型表，以及主段飞行刻范围的下界。 */
    @ParameterizedTest
    @CsvSource({"LH,true,true", "LBR,false,true", "HITL_TV,true,false", "SACLOS,false,false"})
    void entityAndHudKeepTheirOwnTypeAndFlightTickGates(String main, boolean entity, boolean hud) {
        Fixture f = new Fixture(main, "ARH", "");
        f.m.tickCount = 10;
        assertFalse(f.m.rvp$isInSaclosGuidanceStage());
        assertFalse(RVP_ClientSaclosGuidance.isInSaclosPhase(f.m));
        f.m.tickCount = 11;
        assertEquals(entity, f.m.rvp$isInSaclosGuidanceStage());
        assertEquals(hud, RVP_ClientSaclosGuidance.isInSaclosPhase(f.m));
    }

    @Test void infraredSearchStartsAtTwoSecondsAndDoesNotInterruptLiveCommandBeforeCapture() {
        Fixture f = new Fixture("SACLOS", "IR", "");
        Flare flare = f.flare(0, 500);
        f.guide(39);
        assertFalse(f.m.getGuidancePhaseState().isTerminal());
        assertSame(RVP_EnumGuidanceType.SACLOS, f.m.getActiveSourceType());
        f.guide(40);
        assertTrue(f.m.hasTerminalSeekerCaptured());
        assertSame(flare, f.m.getTargetEntity());
        assertSame(RVP_EnumGuidanceType.IR, f.m.getActiveSourceType());
    }

    @Test void pendingSearchKeepsTheRealSaclosSourceAndItsChangingOperatorDirection() {
        Fixture f = new Fixture("SACLOS", "IR", "");
        f.unit.direction = new Vec3(.1, 0, 1);
        f.guide(40);
        assertTrue(f.m.isTerminalSeekerHandoffPending());
        assertSame(RVP_EnumGuidanceType.SACLOS, f.m.getActiveSourceType());
        assertTrue(f.m.getTargetPos().x > 0);
        f.unit.direction = new Vec3(-.1, 0, 1);
        f.guide(41);
        assertTrue(f.m.getTargetPos().x < 0);
        assertSame(RVP_EnumGuidanceType.SACLOS, f.m.resolveEffectiveGuidanceType());
    }

    @Test void hudFollowsServerPoolAcrossInitialSnapshotOccupancyAndRelease() {
        var f = new Fixture("SACLOS", "IR", "", 128, 40, 100, 2);
        var source = f.vehicle(0, 0);
        var other = f.vehicle(10, 0);
        // 读数经本体同步表往返。接收端没有服务端世界，不能直接查询服务端的池。
        var client = RVP_ProjectileSimulationBootstrap.environment(VehicleTarget.class);
        var serverWeapon = new RVP_ProjectileWeapon(source, f.unit, 0, f.data, "test", RVP_Entities.RVP_MISSILE::get);
        var clientWeapon = new RVP_ProjectileWeapon(client, f.unit, 0, f.data, "test", RVP_Entities.RVP_MISSILE::get);
        var tx = new PartUnitSyncData(f.unit);
        var rx = new PartUnitSyncData(f.unit);
        serverWeapon.defineSyncData(tx);
        clientWeapon.defineSyncData(rx);
        tx.initialize();
        rx.initialize();
        assertEquals(-1, clientWeapon.getRemainingDatalinks());
        rx.onUpdateReceived(tx.packDirty(false));
        assertEquals(2, clientWeapon.getRemainingDatalinks());
        assertTrue(tx.packDirty(false).isEmpty());

        var second = new TestMissile(f.level);
        for (var missile : List.of(f.m, second)) {
            missile.initFromWeapon(f.data, RVP_EnumWeaponKind.MISSILE, source, null, Vec3.ZERO,
                    new RVP_BaseBullet.AimRot(0, 0), new Vec3(0, 0, 1));
            RVP_MissileDatalinks.registerLaunch(missile);
            rx.onUpdateReceived(tx.packDirty(false));
            assertEquals(missile == f.m ? 1 : 0, clientWeapon.getRemainingDatalinks());
        }
        assertEquals(2, RVP_MissileDatalinks.remaining(f.level, other.getUUID(), f.data));
        var alternate = new Fixture("SACLOS", "IR", "", 128, 40, 100, 2).data;
        alternate.setWeaponId(ResourceLocation.tryParse("rvp:other_slot"));
        assertEquals(2, RVP_MissileDatalinks.remaining(f.level, source.getUUID(), alternate));
        var unlimited = new Fixture("SACLOS", "IR", "").data;
        assertEquals(-1, RVP_MissileDatalinks.remaining(f.level, source.getUUID(), unlimited));

        // 释放一条后，迟到的旧快照不能把读数覆盖回 0。
        var stale = tx.packDirty(true);
        RVP_MissileDatalinks.releaseToSeeker(f.m);
        rx.onUpdateReceived(tx.packDirty(false));
        rx.onUpdateReceived(stale);
        assertEquals(1, clientWeapon.getRemainingDatalinks());
        RVP_MissileDatalinks.unregister(second);
        rx.onUpdateReceived(tx.packDirty(false));
        assertEquals(2, clientWeapon.getRemainingDatalinks());
    }

    @Test void queuedCommandMissileCoastsAndCanStillCaptureWithItsTerminalSeeker() {
        var f = new Fixture("SACLOS", "IR", "", 128, 40, 100, 1);
        var owner = new Marker(EntityType.MARKER, f.level);
        f.m.setOwner(owner);
        RVP_MissileDatalinks.registerLaunch(f.m);
        var newer = new TestMissile(f.level);
        newer.initFromWeapon(f.data, RVP_EnumWeaponKind.MISSILE, null, null,
                f.m.position(), new RVP_BaseBullet.AimRot(0, 0), f.m.getDeltaMovement());
        newer.setOwner(owner);
        RVP_MissileDatalinks.registerLaunch(newer);
        assertTrue(f.m.datalinkFlight().isWaiting());

        f.unit.direction = new Vec3(.3, 0, 1);
        Vec3 velocity = f.m.getDeltaMovement();
        Vec3 memory = f.m.getTargetPos();
        f.guide(38);
        assertEquals(velocity, f.m.getDeltaMovement());
        assertEquals(memory, f.m.getTargetPos());

        var target = f.vehicle(0, 100);
        f.guide(40);
        assertTrue(f.m.hasTerminalSeekerCaptured());
        assertSame(target, f.m.getTargetEntity());
        assertFalse(f.m.datalinkFlight().isWaiting());
        assertFalse(f.m.datalinkFlight().allowsRelay());
        assertTrue(newer.datalinkFlight().allowsRelay());

        CompoundTag saved = f.m.saveVirtualRuntimeData();
        var restored = new TestMissile(f.level);
        restored.restoreVirtualRuntimeData(saved);
        assertFalse(restored.datalinkFlight().allowsRelay());
        RVP_MissileDatalinks.unregister(newer);
    }

    @Test void realVehicleIsAcquiredAutonomouslyWithNoRadarLockOrLaunchTarget() {
        Fixture f = new Fixture("SACLOS", "IR", "",128);
        var target = f.vehicle(0,100);
        assertNull(f.m.getTargetEntity());
        f.guide(39); assertFalse(f.m.hasTerminalSeekerCaptured());
        f.guide(40);
        assertSame(target,f.m.getTargetEntity());
        assertTrue(f.m.hasTerminalSeekerCaptured());
    }

    @Test void autonomousVehicleSearchHonors128BlockRangeWithoutRadar() {
        Fixture f = new Fixture("SACLOS", "IR", "",128);
        f.vehicle(0,150); f.guide(40);
        assertTrue(f.m.isTerminalSeekerHandoffPending());
        var near=f.vehicle(0,120); f.guide(42);
        assertSame(near,f.m.getTargetEntity());
    }

    @Test void obscuredBestCandidateCannotStarveAVisibleVehicleAtTheEdgeOfTheCone() {
        Fixture f = new Fixture("SACLOS", "IR", "",128);
        f.vehicle(0,100);
        var visible=f.vehicle(8,100);
        var obstruction=new Obstruction(f.level); obstruction.setPos(0,100,50);
        obstruction.setBoundingBox(new net.minecraft.world.phys.AABB(-1,98,49,1,102,51));
        f.level.addObserver(obstruction);
        assertFalse(org.ywzj.rvp.countermeasure.RVP_CountermeasureState.isOpticalTargetVisible(f.m,f.level.getEntity(900101)));
        assertTrue(org.ywzj.rvp.countermeasure.RVP_CountermeasureState.isOpticalTargetVisible(f.m,visible));
        f.guide(40);
        assertSame(visible,f.m.getTargetEntity(),"自由搜索不能反复选中锥心被挡目标而忽略可见载具");
        assertFalse(f.m.hasSmokeBreakLock(),"未捕获的被挡候选不能造成永久烟雾脱锁");
    }

    @Test void destroyedBestCandidateCannotStarveALiveVehicle() {
        Fixture f = new Fixture("SACLOS", "IR", "",128);
        f.vehicle(0,100).destroyed=true;
        var live=f.vehicle(5,100); f.guide(40);
        assertSame(live,f.m.getTargetEntity());
    }

    @Test void friendlyDesignatedMissileCannotBeCapturedOrRetainedThroughIrGrace() {
        Fixture f=new Fixture("GPS","IR","");
        Marker shooter=f.target(0,-10);
        f.m.setOwner(shooter);
        TestMissile ammo=new TestMissile(f.level); ammo.setPos(0,100,100); ammo.setOwner(shooter);
        f.m.setTargetEntity(ammo); f.guide(40);
        assertFalse(f.m.hasTerminalSeekerCaptured());
        assertTrue(f.m.isTerminalSeekerHandoffPending());
        // 已经接管后的旧错误目标也必须立即停止实体追踪，不能再享受正常脱锁宽限。
        f.m.markTerminalSeekerCaptured();
        f.m.setTargetEntity(ammo); f.guide(42);
        assertNotSame(ammo,f.m.getTargetEntity());
    }

    @Test void inheritedTargetMustPassTheNarrowCaptureConeAndSeparateSearchRange() {
        Fixture f = new Fixture("GPS", "IR", "");
        Marker target = f.target(0, 1000);
        f.m.setTargetEntity(target);
        f.guide(40);
        assertFalse(f.m.hasTerminalSeekerCaptured(), "目标在跟踪范围内但在搜索范围外，不得套锁");
        target.setPos(500 * Math.tan(Math.toRadians(10)), 100, 500);
        f.guide(42);
        assertFalse(f.m.hasTerminalSeekerCaptured(), "15度全锥角的半角只有7.5度");
        target.setPos(0, 100, 500);
        f.guide(44);
        assertTrue(f.m.hasTerminalSeekerCaptured());
    }

    @Test void capturedSaclosInfraredTargetSurvivesFullParentTickAndUsesWideTrackingEnvelope() {
        Fixture f = new Fixture("SACLOS", "IR", "");
        Flare flare = f.flare(0, 500);
        f.guide(40);
        flare.setPos(1000 * Math.sin(Math.toRadians(20)), 100, 1000 * Math.cos(Math.toRadians(20)));
        // 搜索只到900格/7.5度，但跟踪仍到1800格/50度。
        f.guide(41);
        assertSame(flare, f.m.getTargetEntity());
        assertSame(RVP_EnumGuidanceType.IR, f.m.getActiveSourceType());
        assertTrue(RVP_GuidanceRuntimeGeometry.passesTrackLimits(f.m, flare, f.terminal()));
        assertFalse(RVP_GuidanceRuntimeGeometry.passesAcquireLimits(f.m, flare, f.terminal()));
        f.guide(42);
        assertSame(flare, f.m.getTargetEntity(), "主段SACLOS不得在每刻清掉已接管末段的目标");
    }

    @Test void losingCapturedTargetNeverReturnsToCommandGuidanceAndBothSavePathsKeepHandoff() {
        Fixture f = new Fixture("SACLOS", "IR", "");
        Flare flare = f.flare(0, 500); f.guide(40);
        flare.discard(); f.guide(42);
        assertTrue(f.m.hasTerminalSeekerCaptured());
        assertFalse(f.m.isTerminalSeekerHandoffPending());
        assertSame(RVP_EnumGuidanceType.IR, f.m.getActiveSourceType());
        Fixture restored = new Fixture("SACLOS", "IR", "");
        restored.m.getGuidancePhaseState().restore(RVP_GuidancePhase.TERMINAL);
        restored.m.restoreVirtualRuntimeData(f.m.saveVirtualRuntimeData());
        assertTrue(restored.m.hasTerminalSeekerCaptured());
        CompoundTag tag = new CompoundTag(); f.m.saveAdditional(tag);
        Fixture fromNbt = new Fixture("SACLOS", "IR", ""); fromNbt.m.readAdditional(tag);
        assertTrue(fromNbt.m.getGuidancePhaseState().isTerminal());
        assertFalse(fromNbt.m.isTerminalSeekerHandoffPending());
    }

    @Test void defaultIsEnabledAndExplicitFalseKeepsImmediateTerminalTakeover() {
        Fixture enabled = new Fixture("SACLOS", "IR", ""); enabled.guide(40);
        assertTrue(enabled.m.isTerminalSeekerHandoffPending());
        Fixture disabled = new Fixture("SACLOS", "IR", ",\"retain_main_guidance_until_capture\":false"); disabled.guide(40);
        assertFalse(disabled.m.usesTerminalSeekerHandoff());
        assertSame(RVP_EnumGuidanceType.IR, disabled.m.getActiveSourceType());
    }

    @Test void radarPendingSearchDoesNotStartNoTargetSelfDestructionAndCapturesOnlyInsideActivationDistance() {
        Fixture empty = new Fixture("GPS", "ARH", "");
        for (int tick = 40; tick < 140; tick++) empty.guide(tick);
        assertTrue(empty.m.isTerminalSeekerHandoffPending()); assertTrue(empty.m.lifeLeft() > 0);
        assertEquals(0, empty.m.getAutonomousSeekerLostTargetTick());
        Fixture f = new Fixture("GPS", "ARH", "");
        Marker t = f.target(0, 200); f.m.setTargetEntity(t); f.guide(40);
        assertFalse(f.m.hasTerminalSeekerCaptured());
        t.setPos(0, 100, 50);
        // 当前刻捕获即触发网络告警，L1 只隔离发包，保留真实制导和目标断言。
        try (var warnings = Mockito.mockStatic(RVP_MissileWarnService.class)) {
            f.guide(42);
        }
        assertTrue(f.m.hasTerminalSeekerCaptured()); assertTrue(f.m.hasAutonomousSeekerCatch());
    }

    @Test void commandToRadarCanSwitchAtOneSecondWithIndependentSearchAltitudeAndRange() {
        Fixture f = new Fixture("SACLOS", "ARH", """
                ,"retain_main_guidance_until_capture":false,"guidance_altitude_range":"[[0,25]]"
                """, 50, 20, 0);
        f.m.setPos(0, 24, 0);
        f.vehicle(0, 24, 70);
        f.vehicle(0, 28, 34);

        // 调用实际制导 Tick，20 刻时即使没有合格目标也应切换到雷达搜索。
        f.guide(19);
        assertSame(RVP_EnumGuidanceType.SACLOS, f.m.getActiveSourceType());
        f.guide(20);
        assertSame(RVP_EnumGuidanceType.ARH, f.m.getActiveSourceType());
        assertTrue(f.m.isAutonomousSeekerOn());
        assertNull(f.m.getTargetEntity());

        var low = f.vehicle(0, 20, 39);
        // 当前刻捕获即触发网络告警，L1 只隔离发包，保留真实制导和目标断言。
        try (var warnings = Mockito.mockStatic(RVP_MissileWarnService.class)) {
            f.guide(22);
        }
        assertSame(low, f.m.getTargetEntity());
        assertTrue(f.m.hasAutonomousSeekerCatch());
    }

    @Test void radiationMemoryIsNotAFreshEmitterCapture() {
        Fixture f = new Fixture("SACLOS", "ARM", "");
        f.m.setAntiRadiationSignalAcquired(true); f.m.setAntiRadiationMemoryLeftTick(100);
        f.guide(40);
        assertTrue(f.m.isTerminalSeekerHandoffPending());
        assertSame(RVP_EnumGuidanceType.SACLOS, f.m.getActiveSourceType());
    }

    /** 普通制导和末段试探应调用同一个 ARM 注册项，试探的临时目标不能留给主段。 */
    @Test void registeredArmHandlesMainAndPendingTerminalSearch() {
        var main = new Fixture("ARM", "IR", "");
        var terminal = new Fixture("GPS", "ARM", "");
        // 给主段两个可区分的值，检查失败后恢复的是原实体和原坐标。
        Marker target = terminal.target(0, 75);
        terminal.m.setTargetEntity(target);
        Vec3 point = terminal.m.getTargetPos();
        List<RVP_GuidancePhase> calls = new ArrayList<>();
        var original = RVP_RuntimeGuidanceSourceRegistry.get(RVP_EnumGuidanceType.ARM);
        assertNotNull(original);
        try {
            // 仅替换生产注册项，两次调用都由实体控制器选择当前阶段。
            RVP_RuntimeGuidanceSourceRegistry.register(new RVP_RuntimeGuidanceSource() {
                @Override public RVP_EnumGuidanceType type() { return RVP_EnumGuidanceType.ARM; }

                @Override public RVP_GuidanceIntent evaluate(RVP_GuidanceRuntimeContext context) {
                    calls.add(context.active().phase());
                    var projectile = context.projectile();
                    if (projectile.isTerminalSeekerHandoffPending()) {
                        // 模拟失败试探写过的目标和已开始的反制计时。
                        projectile.setTargetEntity(null);
                        projectile.setGuidanceTargetPos(Vec3.ZERO);
                        projectile.markJamGracePeriod();
                    }
                    return RVP_GuidanceIntent.failed(RVP_EnumGuidanceType.ARM);
                }
            });
            // 39 刻仍在主段，40 刻另一枚弹刚进入末段搜索。
            main.m.tickCount = 39;
            RVP_GuidanceRuntimeController.tick(main.m);
            assertEquals(List.of(RVP_GuidancePhase.MAIN), calls);
            terminal.m.tickCount = 40;
            RVP_GuidanceRuntimeController.tick(terminal.m);
            assertEquals(List.of(RVP_GuidancePhase.MAIN, RVP_GuidancePhase.TERMINAL), calls);
            // 控制器恢复主段的两个目标字段，保留末段试探推进的计时。
            assertTrue(terminal.m.isTerminalSeekerHandoffPending());
            assertSame(RVP_EnumGuidanceType.GPS, terminal.m.getActiveSourceType());
            assertSame(target, terminal.m.getTargetEntity());
            assertEquals(point, terminal.m.getTargetPos());
            assertTrue(terminal.m.isJamGracePeriodActive());
        } finally {
            // 即使断言失败，也把共享注册表恢复为本用例进入时的实现。
            RVP_RuntimeGuidanceSourceRegistry.register(original);
        }
    }

    @Test void failedTerminalSearchDoesNotApplyGPSDispersionAgainEveryTick() {
        Fixture f = new Fixture("GPS", "IR", "");
        // 仅给环境中的主段配置正常GPS散布，生产入口生成且保存唯一一次偏移。
        RVP_ProjectileSimulationBootstrap.write(org.ywzj.rvp.weapon.data.RVP_GuidanceDataGPS.class,
                f.data.getGuidanceData(), "gpsSpreadRadius", 10f);
        f.m.setTargetPos(new Vec3(0,100,1500));
        Vec3 point = f.m.getTargetPos();
        for (int tick=40; tick<50; tick++) {
            f.guide(tick);
            assertEquals(point, f.m.getTargetPos());
        }
    }

    @Test void chaffCannotBecomeTheTerminalInfraredTargetAndAirAliasUsesSameRoute() {
        Fixture f = new Fixture("GPS", "AIR", "");
        Decoy chaff = new Decoy(f.level, RVP_EnumCountermeasureType.CHAFF);
        chaff.setPos(0, 100, 100); f.level.addObserver(chaff); f.m.setTargetEntity(chaff); f.guide(40);
        assertTrue(f.m.isTerminalSeekerHandoffPending());
        Flare flare = f.flare(0, 500); f.guide(42);
        assertSame(flare, f.m.getTargetEntity()); assertSame(RVP_EnumGuidanceType.IR, f.m.getActiveSourceType());
        assertEquals("message.ywzj_rvp.seeker_captured_ir", RVP_RuntimeTerminalSeekerHandoff.captureMessageKey(RVP_EnumGuidanceType.IR));
        assertEquals("message.ywzj_rvp.seeker_captured_radar", RVP_RuntimeTerminalSeekerHandoff.captureMessageKey(RVP_EnumGuidanceType.ARH));
        assertEquals("message.ywzj_rvp.seeker_captured_arm", RVP_RuntimeTerminalSeekerHandoff.captureMessageKey(RVP_EnumGuidanceType.ARM));
    }

    @Test void bothHq13GuidanceLayoutsCanActuallyIgniteTheConfiguredFiveSecondSecondPulse() {
        for (String type : new String[]{"AIR", "SACLOS"}) {
            Fixture f = new Fixture(type, "IR", "");
            f.m.tickCount = 61; RVP_ProjectileMotion.tickMissileMove(f.m);
            assertEquals(61, f.m.getSecondPulseStartTick());
            assertTrue(RVP_ProjectileMotion.resolvePIPMotorState(f.m).burning());
            assertEquals(100f, f.data.getProjectileData().getResolvedSecondPulseBurnTime());
        }
    }

    @Test void armFuseRequiresHardwareEvenAfterSeekerCapture() {
        Fixture f = new Fixture("ARM", "ARH", ",\"retain_main_guidance_until_capture\":true");
        var target = f.vehicle(0, 80);
        f.m.setTargetEntity(target);
        f.m.getGuidancePhaseState().restore(RVP_GuidancePhase.TERMINAL);
        f.m.setAutonomousSeekerOn(true);
        f.m.markTerminalSeekerCaptured();
        assertFalse(RVP_BaseBullet.hasArmFuseHardware(target));
        target.radar = RVP_ProjectileSimulationBootstrap.environment(org.ywzj.vehicle.vehicle.part.RadarUnit.class);
        assertTrue(RVP_BaseBullet.hasArmFuseHardware(target));
    }

    private static final class Fixture {
        final RVP_ProjectileSimulationLevel level = RVP_ProjectileSimulationLevel.create(0, null);
        final TestUnit unit = RVP_ProjectileSimulationBootstrap.environment(TestUnit.class);
        final RVP_WeaponData data;
        final TestMissile m = new TestMissile(level);
        Fixture(String main, String terminal, String options) {
            this(main,terminal,options,900);
        }
        Fixture(String main, String terminal, String options, int searchRange) {
            this(main, terminal, options, searchRange, 40, 100);
        }
        Fixture(String main, String terminal, String options, int searchRange, int startTick, int radarActivationRange) {
            this(main, terminal, options, searchRange, startTick, radarActivationRange, 0);
        }
        Fixture(String main, String terminal, String options, int searchRange, int startTick,
                int radarActivationRange, int datalinkLimit) {
            data = GsonUtil.GSON.fromJson("""
                {"type":"rvp:missile","life":1200,
                 "projectile_data":{"velocity":1,"max_speed":5,"has_rocket_engine":true,"mass":100,"fuel_mass":10,
                    "thrust":20,"motor_burn_time":60,"second_pulse":true,"second_pulse_trigger_speed":10,
                    "second_pulse_burn_time":100,"second_pulse_thrust":10},
                 "guidance_data":{"guidance_type":"%s","datalink_limit":%d,"guidance_tick_range":"[[11,inf]]",
                    "guidance_target_distance_range":"[[0,4500]]","max_guidance_angle":80,"enable_inertial_guidance":true,
                    "terminal_guidance":{"guidance_type":"%s","guidance_start_tick":%d,
                      "max_lock_angle":15,"max_guidance_angle":50,"scan_interval_tick":2,
                      "seeker_search_distance_range":"[[0,%d]]","guidance_target_distance_range":"[[0,1800]]",
                      "active_radar_activation_range":%d,"enable_inertial_guidance":true%s}}}
                """.formatted(main, datalinkLimit, terminal, startTick, searchRange, radarActivationRange, options),
                    RVP_WeaponData.class);
            data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
            data.setWeaponId(ResourceLocation.tryParse("rvp:terminal_handoff_probe"));
            m.initFromWeapon(data, RVP_EnumWeaponKind.MISSILE, null, null,
                    new Vec3(0,100,0), new RVP_BaseBullet.AimRot(0,0), new Vec3(0,0,1));
            unit.direction = new Vec3(0,0,1); unit.testData = new WeaponUnitData("test_unit"); m.unit = unit;
            m.setTargetPos(new Vec3(0,100,1500));
        }
        void guide(int tick) { m.tickCount = tick; level.observeTick(tick); m.guide(); }
        RVP_GuidanceActiveConfig terminal() { return RVP_GuidanceModelResolver.resolveActive(data, RVP_GuidancePhase.TERMINAL); }
        Marker target(double x, double z) { Marker t = new Marker(EntityType.MARKER,level); t.setPos(x,100,z); level.addObserver(t); return t; }
        Flare flare(double x, double z) { Flare t = new Flare(level); t.setPos(x,100,z); level.addObserver(t); return t; }
        /** 外部世界提供真实载具候选；不提供雷达列表或发射前锁定。 */
        VehicleTarget vehicle(double x,double z) {
            return vehicle(x, 100, z);
        }
        VehicleTarget vehicle(double x, double y, double z) {
            var t=RVP_ProjectileSimulationBootstrap.environment(VehicleTarget.class);
            RVP_ProjectileSimulationBootstrap.write(net.minecraft.world.entity.Entity.class,t,"level",level);
            RVP_ProjectileSimulationBootstrap.write(net.minecraft.world.entity.Entity.class,t,"position",new Vec3(x,y,z));
            RVP_ProjectileSimulationBootstrap.write(net.minecraft.world.entity.Entity.class,t,"bb",new net.minecraft.world.phys.AABB(x-2,y-1,z-4,x+2,y+1,z+4));
            RVP_ProjectileSimulationBootstrap.write(net.minecraft.world.entity.Entity.class,t,"dimensions",net.minecraft.world.entity.EntityDimensions.scalable(4,2));
            RVP_ProjectileSimulationBootstrap.write(net.minecraft.world.entity.Entity.class,t,"deltaMovement",Vec3.ZERO);
            t.setUUID(java.util.UUID.randomUUID()); t.setId(900001+(int)x+(int)z); level.addObserver(t); return t;
        }
    }
    private static final class TestMissile extends RVP_MissileEntity {
        WeaponUnit unit;
        TestMissile(RVP_ProjectileSimulationLevel level) { super(RVP_Entities.RVP_MISSILE.get(), level); }
        void guide() { super.tickGuidance(); }
        int lifeLeft() { return life; }
        void saveAdditional(CompoundTag tag) { super.addAdditionalSaveData(tag); }
        void readAdditional(CompoundTag tag) { super.readAdditionalSaveData(tag); }
        @Override public WeaponUnit getShooterWeaponUnit() { return unit; }
    }
    /** 外部输入只提供真实武器站接口上的方向，不替换 SACLOS 制导或弹体转向算法。 */
    private static final class TestUnit extends WeaponUnit {
        Vec3 direction;
        WeaponUnitData testData;
        private TestUnit() { super(0,null,null); }
        @Override public boolean isParentWeaponUnitAim() { return false; }
        @Override public Vec3 worldVec() { return direction; }
        @Override public Vec3 worldPivotPosition() { return new Vec3(0,100,0); }
        @Override public WeaponUnitData getData() { return testData; }
    }
    private static class Decoy extends Marker implements RVP_Decoy {
        final RVP_EnumCountermeasureType type;
        Decoy(RVP_ProjectileSimulationLevel level, RVP_EnumCountermeasureType type) { super(EntityType.MARKER,level); this.type=type; }
        @Override public RVP_EnumCountermeasureType rvp$decoyType() { return type; }
    }
    private static final class Flare extends Decoy {
        Flare(RVP_ProjectileSimulationLevel level) { super(level,RVP_EnumCountermeasureType.FLARE); }
    }
    /** 真实载具候选的环境边界：没有雷达、乘员、OBB资源或网络连接，仍走生产目标搜索。 */
    private static final class VehicleTarget extends org.ywzj.vehicle.entity.vehicle.WheeledVehicle {
        /** 世界中可存在尚未移除的残骸，必须排除。 */ boolean destroyed;
        private VehicleTarget() { super(null,null); }
        @Override public boolean isAlive() { return true; }
        @Override public boolean isDestroyed() { return destroyed; }
        @Override public ResourceLocation getVehicleId() { return ResourceLocation.tryParse("rvp:terminal_vehicle_probe"); }
        org.ywzj.vehicle.vehicle.part.RadarUnit radar;
        @Override public java.util.List<org.ywzj.vehicle.vehicle.part.PartUnit<?>> getPartUnits() {
            return radar == null ? java.util.List.of() : java.util.List.of(radar);
        }
        @Override public java.util.List<org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB> getVehicleCubeOBBs() { return java.util.List.of(); }
    }
    /** 光学遮挡环境边界；直接复用本体的遮挡接口和生产射线检测。 */
    private static final class Obstruction extends Marker implements org.ywzj.vehicle.api.entity.SightObstruction {
        Obstruction(RVP_ProjectileSimulationLevel level) { super(EntityType.MARKER,level); }
    }
}
