package org.ywzj.rvp.client.state;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.ywzj.rvp.client.firecontrol.RVP_LaserRangefinderClient;
import org.ywzj.rvp.client.firecontrol.RVP_BallisticLeadFireControlExecutor;
import org.ywzj.rvp.client.firecontrol.RVP_ManualRadarSelection;
import org.ywzj.rvp.ext.RadarUnitDataExt;
import org.ywzj.rvp.mixin.PartUnitAccessorMixin;
import org.ywzj.rvp.radar.RVP_ExternalRadarLinkHelper;
import org.ywzj.rvp.radar.RVP_RadarHmsMode;
import org.ywzj.rvp.radar.RVP_RadarRoleHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import org.ywzj.vehicle.custom.part.data.PartUnitData;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.rvp.client.lead.RVP_MachinegunLeadSolver;
import org.ywzj.rvp.config.RVP_RearDepressionBlockConfig;
import org.ywzj.rvp.config.RVP_SightFireDisguiseConfig;
import org.ywzj.rvp.config.RVP_ThermalImagerType;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationLevel;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.rvp.weapon.core.RVP_ProjectileWeapon;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.laser.RVP_LaserRangefinder;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData.FireControlSensorType;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.client.state.RVP_ClientSaclosGuidance.matchesOperator;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.*;

/** 用独立的本地操作者、另一名乘员及可测距的武器站验证两种 HUD 的边界。 */
class RVP_ScopeHudIsolationTest {
    private AbstractVehicle vehicle;
    private Station station;
    private Marker local;
    private Marker other;

    @BeforeAll static void bootstrap() { initialize(); }

    @BeforeEach void prepare() {
        prepareVehicle(environment(WheeledVehicle.class));
    }

    private void prepareVehicle(AbstractVehicle carrier) {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        local = new Marker(EntityType.MARKER, level);
        other = new Marker(EntityType.MARKER, level);
        vehicle = carrier;
        vehicle.setId(51925);
        write(Entity.class, vehicle, "level", level);
        station = environment(Station.class);
        write(PartUnit.class, station, "vehicle", vehicle);
        write(PartUnit.class, station, "data", environment(RangingData.class));
    }

    @Test void unknownOwnerPassengerAndPriorVehicleCannotClaimHud() {
        assertFalse(matchesOperator(local, vehicle, null, null));
        assertFalse(matchesOperator(local, vehicle, null, vehicle));
        assertFalse(matchesOperator(local, vehicle, vehicle, vehicle));
        assertFalse(matchesOperator(local, vehicle, other, vehicle));
        assertFalse(matchesOperator(local, vehicle, local, other));
        assertFalse(matchesOperator(local, null, local, null));
        assertTrue(matchesOperator(local, vehicle, local, null));
        assertTrue(matchesOperator(local, vehicle, local, vehicle));
    }

    @Test void remoteProxyMustKeepOriginalIdentity() {
        var flight = new RVP_ClientSaclosState.HudFlight(local.getId(), local.getUUID());
        other.setId(local.getId());
        assertFalse(flight.matches(other));
        other.setUUID(local.getUUID());
        assertTrue(flight.matches(other));
    }

    @ParameterizedTest
    @CsvSource({"SACLOS,false", "LH,true", "SALH,true", "LBR,true"})
    void onlyLaserSelectionsEnableLaserHint(String type, boolean supported) {
        select(RVP_EnumWeaponKind.MISSILE, type);
        assertEquals(supported, RVP_ClientSaclosState.supportsLaserHud(station.weapon));
        assertNull(RVP_MachinegunLeadState.displayWeapon(station));
    }

    @ParameterizedTest
    @EnumSource(value = FireControlSensorType.class, names = {"EO", "RF"})
    void rangingAndLeadRemainAvailableTogether(FireControlSensorType sensor) {
        var previous = LocalVehiclePlayer.instance;
        var previousClient = Minecraft.getInstance();
        try {
            // 构造第一人称相机，直接验证生产测距模式已启用，不以配置开关替代。
            var client = environment(Minecraft.class);
            var options = environment(Options.class);
            options.setCameraType(CameraType.FIRST_PERSON);
            write(Minecraft.class, client, "options", options);
            write(Minecraft.class, null, "instance", client);
            client.player = environment(LocalPlayer.class);
            client.cameraEntity = client.player;
            var seat = environment(Seat.class);
            seat.current = station;
            seat.vehicle = vehicle;
            seat.viewType = LocalVehiclePlayer.ViewType.SCOPE;
            LocalVehiclePlayer.instance = seat;
            station.sensor = sensor;
            select(RVP_EnumWeaponKind.MACHINEGUN, "NONE");
            assertSame(station.weapon, RVP_LaserRangefinder.selectedWeapon(station));
            assertTrue(RVP_LaserRangefinderClient.usesMode(station));
            assertFalse(RVP_ClientSaclosState.supportsLaserHud(station.weapon));
            assertSame(station.weapon.getData(), RVP_MachinegunLeadState.displayWeapon(station));
            assertNull(RVP_MachinegunLeadSolver.resolveTrackedTarget(station));
            if (sensor == FireControlSensorType.EO) {
                station.lock = other;
            } else {
                station.radar = environment(RadarUnit.class);
                write(RadarUnit.class, station.radar, "lockedEntity", other);
            }
            assertSame(other, RVP_MachinegunLeadSolver.resolveTrackedTarget(station));
            assertTrue(RVP_LaserRangefinderClient.usesMode(station));
            assertSame(station.weapon.getData(), RVP_MachinegunLeadState.displayWeapon(station));
        } finally {
            LocalVehiclePlayer.instance = previous;
            write(Minecraft.class, null, "instance", previousClient);
        }
    }

    @ParameterizedTest
    @CsvSource({"SCOPE,true,MISSILE", "THIRD_PERSON,true,MISSILE",
            "SCOPE,false,MACHINEGUN", "THIRD_PERSON,false,MACHINEGUN"})
    void explicitSelectionSurvivesUntilConfirmed(LocalVehiclePlayer.ViewType view, boolean external,
                                                  RVP_EnumWeaponKind kind) {
        if (external) prepareVehicle(environment(TrackedVehicle.class));
        var previous = LocalVehiclePlayer.instance;
        var previousClient = Minecraft.getInstance();
        try {
            var client = environment(Minecraft.class);
            var options = environment(Options.class);
            options.setCameraType(CameraType.FIRST_PERSON);
            write(Minecraft.class, client, "options", options);
            write(Minecraft.class, null, "instance", client);
            client.player = environment(LocalPlayer.class);
            client.cameraEntity = client.player;
            var seat = environment(Seat.class);
            seat.current = station;
            seat.vehicle = vehicle;
            seat.viewType = view;
            LocalVehiclePlayer.instance = seat;
            station.sensor = FireControlSensorType.RF;
            var data = (RangingData) station.getData();
            data.mode = "rvp_rf";
            select(kind, external ? "SARH" : "NONE");
            other.setPos(18, 26, 35);
            station.radar = radar(false);
            station.search = external ? null : radar(true);
            var contact = new RadarUnit.DetectedObject();
            contact.entity = other;
            if (station.search != null) station.search.getDetectedEntities().put(other.getId(), contact);
            RVP_ManualRadarSelection.endTick();
            assertNull(station.lastAim);
            assertEquals(RVP_FireControlStabilizerState.Mode.SEMI_AUTO, RVP_FireControlStabilizerState.getMode(station));
            boolean range = !external && view == LocalVehiclePlayer.ViewType.SCOPE;
            assertEquals(range, RVP_LaserRangefinderClient.controlsSight(station));
            // 按键首次请求与地图重复点选必须走同一个等待流程。
            for (int i = 0; i < 2; i++) {
                assertTrue(external ? RVP_ExternalRadarLinkHelper.applyClientLockRequest(station, other)
                        : RVP_RadarRoleHelper.applyRequestedLock(station, other));
                assertEquals(other.getId(), RVP_WeaponLockStateTable.getPendingRadarLockEntityId(station));
                assertEquals(Integer.MIN_VALUE, RVP_WeaponLockStateTable.getExternalRadarRequestedEntityId(station));
                assertTrue(RVP_BallisticLeadFireControlExecutor.tryApply(station, Vec3.ZERO));
                assertNull(station.lastAim);
                // 模拟本体先清空实体，远距搜索标记仍在；第二刻实体正式进入客户端。
                station.setLockedEntity(null);
                if (i == 1) ((RVP_ProjectileSimulationLevel) vehicle.level()).addObserver(other);
                RVP_RadarRoleHelper.tickPendingRadarLock(station);
                if (view == LocalVehiclePlayer.ViewType.THIRD_PERSON) station.aim(Vec3.ZERO);
                RVP_ManualRadarSelection.endTick();
                assertEquals(other.getBoundingBox().getCenter(), station.lastAim);
                assertNull(station.getFocusLockPos());
                assertNull(RVP_RadarRoleHelper.getLockedRadarEntity(station));
                assertEquals(range, RVP_LaserRangefinderClient.usesMode(station));
                assertFalse(RVP_LaserRangefinderClient.controlsSight(station));
                station.lastAim = null;
                if (i == 0) {
                    // 目标一直未加载时，原等待期结束即停止转动，也不能留下固定焦点。
                    ((RVP_ProjectileSimulationLevel) vehicle.level()).observeTick(RVP_RadarRoleHelper.PENDING_RADAR_LOCK_GRACE_TICKS);
                    RVP_RadarRoleHelper.tickPendingRadarLock(station);
                    RVP_ManualRadarSelection.endTick();
                    assertNull(station.lastAim);
                    assertNull(station.getFocusLockPos());
                    assertNull(RVP_WeaponLockStateTable.getPendingRadarLockGrace(station));
                }
            }
            data.modes = List.of("manual");
            RVP_ManualRadarSelection.endTick();
            assertNull(station.lastAim);
            data.modes = List.of("auto");
            RVP_ManualRadarSelection.endTick();
            assertNotNull(station.lastAim);
            station.lastAim = null;
            seat.current = null;
            RVP_ManualRadarSelection.endTick();
            assertNull(station.lastAim);
            seat.current = station;
            RVP_RadarRoleHelper.clearPendingRadarLock(station);
            RVP_ManualRadarSelection.endTick();
            assertNull(station.lastAim);
            assertEquals(range, RVP_LaserRangefinderClient.controlsSight(station));
            assertTrue(RVP_RadarRoleHelper.applyRequestedLock(station, other));
            station.radar.getDetectedEntities().put(other.getId(), contact);
            RVP_RadarRoleHelper.tickPendingRadarLock(station);
            assertSame(other, station.radar.getLockedEntity());
            assertEquals(Integer.MIN_VALUE, RVP_WeaponLockStateTable.getPendingRadarLockEntityId(station));
            assertFalse(RVP_LaserRangefinderClient.controlsSight(station));
            assertTrue(RVP_BallisticLeadFireControlExecutor.tryApply(station, other.getBoundingBox().getCenter()));
            if (view == LocalVehiclePlayer.ViewType.THIRD_PERSON) {
                assertNull(station.lastAim, "第三人称只在自由视角更新后执行");
                station.aim(Vec3.ZERO);
            }
            RVP_ManualRadarSelection.endTick();
            assertEquals(other.getBoundingBox().getCenter(), station.lastAim);
            data.modes = List.of("manual");
            station.lastAim = null;
            RVP_BallisticLeadFireControlExecutor.tryApply(station, other.getBoundingBox().getCenter());
            RVP_ManualRadarSelection.endTick();
            assertNull(station.lastAim, "正式锁定也必须尊重关闭模式");
        } finally {
            RVP_RadarRoleHelper.clearPendingRadarLock(station);
            LocalVehiclePlayer.instance = previous;
            write(Minecraft.class, null, "instance", previousClient);
        }
    }

    private TestRadar radar(boolean search) {
        var radar = environment(TestRadar.class);
        write(PartUnit.class, radar, "vehicle", vehicle);
        write(PartUnit.class, radar, "data", search ? environment(SearchData.class) : environment(RadarUnitData.class));
        write(RadarUnit.class, radar, "on", true);
        write(RadarUnit.class, radar, "detectedObjects", new java.util.HashMap<>());
        return radar;
    }

    private static final class TestRadar extends RadarUnit implements PartUnitAccessorMixin {
        private TestRadar() { super(0, null, null); }
        @Override public PartUnitData ywzj_rvp$getData() { return getData(); }
    }

    private static final class SearchData extends RadarUnitData implements RadarUnitDataExt {
        private SearchData() { super("radar"); }
        public String ywzj_rvp$getRadarRole() { return "search"; }
        public String ywzj_rvp$getScanAnimationMode() { return "mechanical"; }
        public String ywzj_rvp$getNctrMode() { return "NONE"; }
        public int ywzj_rvp$getScanPeriodTick() { return 30; }
        public boolean ywzj_rvp$isScanLineWhenLocked() { return false; }
        public int ywzj_rvp$getContactHoldTick() { return 0; }
        public RVP_RadarHmsMode ywzj_rvp$getHmsMode() { return RVP_RadarHmsMode.FULL; }
        public float ywzj_rvp$getScanMinHeight() { return 0; }
        public float ywzj_rvp$getScanMaxHeight() { return 10000; }
        public float ywzj_rvp$getChaffResistance() { return 0.5F; }
        public boolean ywzj_rvp$isScanVehicleOnly() { return false; }
        public boolean ywzj_rvp$isScanSea() { return false; }
    }

    private void select(RVP_EnumWeaponKind kind, String type) {
        var data = GsonUtil.GSON.fromJson("""
                {"guidance_data":{"guidance_type":"%s"}}
                """.formatted(type), RVP_WeaponData.class);
        data.setWeaponKind(kind);
        station.weapon = new RVP_ProjectileWeapon(vehicle, station, 0, data, "hud_probe", null);
    }

    private static final class Seat extends LocalVehiclePlayer {
        private WeaponUnit current;
        @Override public WeaponUnit getWeaponUnit() { return current; }
    }

    private static final class Station extends WeaponUnit {
        private RVP_ProjectileWeapon weapon;
        private Entity lock;
        private RadarUnit radar;
        /** 仅提供搜索标记的副站。 */ private RadarUnit search;
        /** 截获本体方向写入，测试不发网络包。 */ private Vec3 lastAim;
        private FireControlSensorType sensor;
        private Station() { super(0, null, null); }
        @Override public Optional<AbstractVehicleWeapon<?>> getCurrentWeapon() { return Optional.of(weapon); }
        @Override public Entity getLockedEntity() { return lock; }
        @Override public void setLockedEntity(Entity entity) { lock = entity; }
        @Override public void aim(Vec3 position) { lastAim = position; }
        @Override public Vec3 worldPivotPosition() { return Vec3.ZERO; }
        @Override public List<RadarUnit> getRadarUnits() { return search == null ? List.of(radar) : List.of(search, radar); }
        @Override public RadarUnit getMainRadarUnit() { return radar; }
        @Override public FireControlSensorType getFireControlSensorType() { return sensor; }
    }

    /** 测试环境不启动 Mixin，直接声明已开启测距的站点。 */
    private static final class RangingData extends WeaponUnitData implements WeaponUnitDataExt {
        private RangingData() { super("hud"); }
        public boolean ywzj_rvp$usesLaserRangefinder() { return true; }
        /** 测试站点配置。 */ private String mode;
        /** 开放模式子集。 */ private List<String> modes;
        public String ywzj_rvp$getFireControlMode() { return mode; }
        public List<String> ywzj_rvp$getFireControlModes() { return modes; }
        public float ywzj_rvp$getRfOffAxisDeg() { return 0; }
        public float ywzj_rvp$getFireControlOffAxisDeg() { return 0; }
        public boolean ywzj_rvp$disableCrtEffect() { return false; }
        public boolean ywzj_rvp$opticalSightFollowPitch() { return false; }
        public List<String> ywzj_rvp$getFollowParentOnlyPartUnitIds() { return List.of(); }
        public List<String> ywzj_rvp$getStructureBoltBones() { return List.of(); }
        public Vec3 ywzj_rvp$getOpticalSightPivot() { return null; }
        public RVP_SightFireDisguiseConfig ywzj_rvp$getSightFireDisguise() { return null; }
        public RVP_RearDepressionBlockConfig ywzj_rvp$getRearDepressionBlock() { return null; }
        public boolean ywzj_rvp$withNightVision() { return false; }
        public RVP_ThermalImagerType ywzj_rvp$getThermalImagerType() { return RVP_ThermalImagerType.DEFAULT; }
        public float ywzj_rvp$getFocusLockSnapRadius() { return 0; }
    }
}
