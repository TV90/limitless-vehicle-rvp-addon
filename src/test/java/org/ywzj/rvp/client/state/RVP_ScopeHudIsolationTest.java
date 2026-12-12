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
    private WheeledVehicle vehicle;
    private Station station;
    private Marker local;
    private Marker other;

    @BeforeAll static void bootstrap() { initialize(); }

    @BeforeEach void prepare() {
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        local = new Marker(EntityType.MARKER, level);
        other = new Marker(EntityType.MARKER, level);
        vehicle = environment(WheeledVehicle.class);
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
        private FireControlSensorType sensor;
        private Station() { super(0, null, null); }
        @Override public Optional<AbstractVehicleWeapon<?>> getCurrentWeapon() { return Optional.of(weapon); }
        @Override public Entity getLockedEntity() { return lock; }
        @Override public RadarUnit getMainRadarUnit() { return radar; }
        @Override public FireControlSensorType getFireControlSensorType() { return sensor; }
    }

    /** 测试环境不启动 Mixin，直接声明已开启测距的站点。 */
    private static final class RangingData extends WeaponUnitData implements WeaponUnitDataExt {
        private RangingData() { super("hud"); }
        public boolean ywzj_rvp$usesLaserRangefinder() { return true; }
        public String ywzj_rvp$getFireControlMode() { return null; }
        public List<String> ywzj_rvp$getFireControlModes() { return null; }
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
        public List<RVP_ThermalImagerType> ywzj_rvp$getThermalImagerTypes() { return List.of(); }
        public float ywzj_rvp$getFocusLockSnapRadius() { return 0; }
    }
}
