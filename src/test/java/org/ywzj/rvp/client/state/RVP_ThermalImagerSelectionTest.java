package org.ywzj.rvp.client.state;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.api.RVP_ThermalImagerApi;
import org.ywzj.rvp.config.RVP_RearDepressionBlockConfig;
import org.ywzj.rvp.config.RVP_SightFireDisguiseConfig;
import org.ywzj.rvp.config.RVP_ThermalColor;
import org.ywzj.rvp.config.RVP_ThermalImagerType;
import org.ywzj.rvp.config.RVP_ThermalResolution;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.environment;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.initialize;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.write;

class RVP_ThermalImagerSelectionTest {
    @BeforeAll
    static void bootstrap() { initialize(); }

    @Test
    void configApiReadsWeaponAndVehicle() {
        var vehicle = vehicle("rvp:thermal_api_test");
        var config = new RVP_ThermalImagerType(RVP_ThermalResolution.MEDIUM,
                List.of(RVP_ThermalColor.RED_HOT, RVP_ThermalColor.BLACK_HOT));
        var unit = unit(vehicle, config);
        vehicle.getPartUnits().add(unit);
        assertEquals(config, RVP_ThermalImagerApi.config(unit));
        assertEquals(config, RVP_ThermalImagerApi.config(vehicle));
        assertEquals(RVP_ThermalImagerType.DEFAULT, RVP_ThermalImagerApi.config((AbstractVehicle) null));
        assertEquals(RVP_ThermalImagerType.DEFAULT, RVP_ThermalImagerApi.config((WeaponUnit) null));
    }

    @Test
    void selectionPrefersStationThenVehicleTypeThenDefault() {
        var id = ResourceLocation.tryParse("rvp:thermal_selection_test");
        var vehicle = vehicle(id);
        var config = new RVP_ThermalImagerType(RVP_ThermalResolution.HIGH, List.of(RVP_ThermalColor.values()));
        var unit = unit(vehicle, config);
        vehicle.getPartUnits().add(unit);
        try {
            assertEquals(RVP_ThermalColor.WHITE_HOT, RVP_ThermalImagerSelection.selected(unit));
            RVP_ThermalImagerSelection.select(unit, RVP_ThermalColor.GREEN_LOW_LIGHT);
            assertEquals(RVP_ThermalColor.GREEN_LOW_LIGHT, RVP_ThermalImagerSelection.selected(unit));

            RVP_ThermalImagerSelection.selectVehicleType(id, RVP_ThermalColor.RED_HOT);
            assertEquals(RVP_ThermalColor.GREEN_LOW_LIGHT, RVP_ThermalImagerSelection.selected(unit));
            assertEquals(RVP_ThermalColor.RED_HOT, RVP_ThermalImagerSelection.selected(id, config));
            assertEquals(RVP_ThermalColor.RED_HOT, RVP_ThermalImagerSelection.vehicleDefault(id));

            // 同型号的另一台载具/预览模型没有站点覆盖时沿用型号记忆。
            var other = vehicle(id);
            var previewUnit = unit(other, config);
            other.getPartUnits().add(previewUnit);
            assertEquals(RVP_ThermalColor.RED_HOT, RVP_ThermalImagerSelection.selected(previewUnit));
            assertEquals(RVP_ThermalColor.RED_HOT, RVP_ThermalImagerSelection.selected(other));

            RVP_ThermalImagerSelection.selectVehicleType(id, null);
            assertNull(RVP_ThermalImagerSelection.vehicleDefault(id));
            assertEquals(RVP_ThermalColor.WHITE_HOT, RVP_ThermalImagerSelection.selected(previewUnit));
        } finally {
            RVP_ThermalImagerSelection.select(unit, RVP_ThermalColor.WHITE_HOT);
            RVP_ThermalImagerSelection.selectVehicleType(id, null);
        }
    }

    @Test
    void selectVehicleAppliesValidColorAndRejectsUnknownColor() {
        var id = ResourceLocation.tryParse("rvp:thermal_vehicle_test");
        var vehicle = vehicle(id);
        var config = new RVP_ThermalImagerType(RVP_ThermalResolution.LOW, List.of(RVP_ThermalColor.WHITE_HOT));
        var unit = unit(vehicle, config);
        vehicle.getPartUnits().add(unit);
        try {
            assertFalse(RVP_ThermalImagerSelection.selectVehicle(vehicle, RVP_ThermalColor.RED_HOT));
            assertEquals(RVP_ThermalColor.WHITE_HOT, RVP_ThermalImagerSelection.selected(unit));
            assertTrue(RVP_ThermalImagerSelection.selectVehicle(vehicle, RVP_ThermalColor.WHITE_HOT));
            assertEquals(RVP_ThermalColor.WHITE_HOT, RVP_ThermalImagerSelection.vehicleDefault(id));
        } finally {
            RVP_ThermalImagerSelection.selectVehicleType(id, null);
        }
    }

    @Test
    void noWorkshopChoiceUsesConfigDefaultColor() {
        var id = ResourceLocation.tryParse("rvp:thermal_default_color_test");
        var vehicle = vehicle(id);
        // 首色不是白热，用来确认默认色取配置声明顺序的第一种颜色。
        var config = new RVP_ThermalImagerType(RVP_ThermalResolution.HIGH,
                List.of(RVP_ThermalColor.RED_HOT, RVP_ThermalColor.BLACK_HOT));
        var unit = unit(vehicle, config);
        vehicle.getPartUnits().add(unit);
        try {
            // 未在改装界面改过：武器站/载具/按型号查询都使用配置默认色。
            assertEquals(RVP_ThermalColor.RED_HOT, RVP_ThermalImagerSelection.selected(unit));
            assertEquals(RVP_ThermalColor.RED_HOT, RVP_ThermalImagerSelection.selected(vehicle));
            assertEquals(RVP_ThermalColor.RED_HOT, RVP_ThermalImagerSelection.selected(id, config));
            // 改装界面改色后生效，再选回默认色时恢复默认。
            assertTrue(RVP_ThermalImagerSelection.selectVehicle(vehicle, RVP_ThermalColor.BLACK_HOT));
            assertEquals(RVP_ThermalColor.BLACK_HOT, RVP_ThermalImagerSelection.selected(unit));
            assertTrue(RVP_ThermalImagerSelection.selectVehicle(vehicle, RVP_ThermalColor.RED_HOT));
            assertEquals(RVP_ThermalColor.RED_HOT, RVP_ThermalImagerSelection.selected(unit));
        } finally {
            RVP_ThermalImagerSelection.selectVehicleType(id, null);
        }
    }

    private static AbstractVehicle vehicle(String id) {
        return vehicle(ResourceLocation.tryParse(id));
    }

    private static AbstractVehicle vehicle(ResourceLocation id) {
        var vehicle = environment(WheeledVehicle.class);
        write(AbstractVehicle.class, vehicle, "vehicleId", id);
        write(AbstractVehicle.class, vehicle, "partUnits", new java.util.ArrayList<PartUnit<?>>());
        return vehicle;
    }

    private static WeaponUnit unit(AbstractVehicle vehicle, RVP_ThermalImagerType config) {
        var unit = environment(WeaponUnit.class);
        write(PartUnit.class, unit, "vehicle", vehicle);
        write(PartUnit.class, unit, "data", new ThermalData(config));
        write(WeaponUnit.class, unit, "withThermalImager", true);
        return unit;
    }

    /** 测试用 RVP 武器站数据，只提供热成像配置。 */
    private static final class ThermalData extends WeaponUnitData implements WeaponUnitDataExt {
        private final RVP_ThermalImagerType type;

        private ThermalData(RVP_ThermalImagerType type) {
            super("thermal_test");
            this.type = type;
        }

        @Override public String ywzj_rvp$getFireControlMode() { return ""; }
        @Override public List<String> ywzj_rvp$getFireControlModes() { return null; }
        @Override public float ywzj_rvp$getRfOffAxisDeg() { return 10; }
        @Override public float ywzj_rvp$getFireControlOffAxisDeg() { return 10; }
        @Override public boolean ywzj_rvp$disableCrtEffect() { return false; }
        @Override public boolean ywzj_rvp$opticalSightFollowPitch() { return false; }
        @Override public List<String> ywzj_rvp$getFollowParentOnlyPartUnitIds() { return List.of(); }
        @Override public List<String> ywzj_rvp$getStructureBoltBones() { return List.of(); }
        @Override public Vec3 ywzj_rvp$getOpticalSightPivot() { return null; }
        @Override public RVP_SightFireDisguiseConfig ywzj_rvp$getSightFireDisguise() { return null; }
        @Override public RVP_RearDepressionBlockConfig ywzj_rvp$getRearDepressionBlock() { return null; }
        @Override public boolean ywzj_rvp$withNightVision() { return false; }
        @Override public RVP_ThermalImagerType ywzj_rvp$getThermalImagerType() { return type; }
        @Override public float ywzj_rvp$getFocusLockSnapRadius() { return 0; }
    }
}
