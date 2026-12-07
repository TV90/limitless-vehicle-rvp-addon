package org.ywzj.rvp.config;

import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.ywzj.rvp.vehicle.RVP_GroupedAmmoCompatibility;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData.FireControlSensorType;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_VehicleWeaponsConfigTest {
    @Test
    void vehicleDefaultDoesNotReplaceAnExplicitStationSensor() {
        var config = parse("""
                {
                  "rvp_default_fire_control_sensor_type": "eo",
                  "parts": [
                    {"id": "turret", "type": "ywzj_vehicle:weapon"},
                    {"id": "radar_station", "type": "ywzj_vehicle:weapon", "fire_control_sensor_type": "rf"},
                    {"id": "manual_station", "type": "ywzj_vehicle:weapon", "fire_control_sensor_type": "none"}
                  ]
                }
                """);

        assertTrue(config.isEnabled());
        assertEquals(FireControlSensorType.EO, config.inheritedFireControlSensor("turret"));
        assertNull(config.inheritedFireControlSensor("radar_station"));
        assertNull(config.inheritedFireControlSensor("manual_station"));
        assertNull(parse("{}").inheritedFireControlSensor("turret"));
    }

    @Test
    void loadsSymmetricExclusionsOnTheFirstRecordOfAMergedSlot() {
        var config = parse("""
                {
                  "parts": [{
                    "id": "turret",
                    "type": "ywzj_vehicle:weapon",
                    "weapons": [
                      {"id": "test:separate"},
                      {"ids": ["test:ap_120", "test:ap_140"], "modding_only_multi": true,
                       "rvp_ammo_exclusions": [
                         {"first": ["test:ap_120"], "second": ["test:he_140"]},
                         {"first": ["test:ap_140"], "second": ["test:he_120"]}
                       ]},
                      {"ids": ["test:he_120", "test:he_140"], "merge_into_previous_slot": true}
                    ]
                  }]
                }
                """);

        var ap120 = ResourceLocation.tryParse("test:ap_120");
        var ap140 = ResourceLocation.tryParse("test:ap_140");
        var he120 = ResourceLocation.tryParse("test:he_120");
        var he140 = ResourceLocation.tryParse("test:he_140");
        var rules = config.ammoExclusions("turret", 1);
        assertEquals(2, rules.size());
        assertTrue(config.ammoExclusions("turret", 0).isEmpty());
        assertEquals(1, RVP_GroupedAmmoCompatibility.compatibleIndex(rules, ap140, List.of(he120, he140), 0));
        assertEquals(0, RVP_GroupedAmmoCompatibility.compatibleIndex(rules, he120, List.of(ap120, ap140), 1));
        assertEquals(1, RVP_GroupedAmmoCompatibility.compatibleIndex(rules, he140, List.of(ap120, ap140), 1));
        assertEquals(-1, RVP_GroupedAmmoCompatibility.compatibleIndex(rules, he140, List.of(ap120), 0));
    }

    @Test
    void opticalPodStationsAreScopedToTheExactVehicleAndStation() throws ReflectiveOperationException {
        var manager = RVP_VehicleExtendedConfigManager.INSTANCE;
        var configsField = RVP_VehicleExtendedConfigManager.class.getDeclaredField("configs");
        var rawField = RVP_VehicleExtendedConfigManager.class.getDeclaredField("rawVehicleJson");
        // 保留解析结果和同步原文，避免生产单例的测试数据影响其他用例。
        configsField.setAccessible(true);
        rawField.setAccessible(true);
        var previousConfigs = configsField.get(manager);
        var previousRaw = rawField.get(manager);
        var pilotVehicle = new ResourceLocation("test:optical_pod_pilot");
        var otherVehicle = new ResourceLocation("test:optical_pod_other");
        var unknownVehicle = new ResourceLocation("test:optical_pod_unknown");
        try {
            // 通过生产同步入口加载；试点载具只声明新字段，验证该字段可独立启用扩展配置。
            manager.applyFromJsonMap(Map.of(
                    pilotVehicle, JsonParser.parseString("""
                            {"rvp_optical_pod_stations": ["pilot_station", "pilot_station", "", " ", 1, true, null, {}]}
                            """),
                    otherVehicle, JsonParser.parseString("""
                            {"rvp_persistent_chunk_lease": true, "parts": [{"id": "pilot_station"}]}
                            """)));

            // 调用生产 getter 验证精确站 ID 匹配及同名站不跨载具启用。
            var stations = RVP_VehicleExtendedConfigManager.getOpticalPodStations(pilotVehicle);
            assertEquals(Set.of("pilot_station"), stations);
            assertTrue(stations.contains("pilot_station"));
            assertFalse(stations.contains("pilot"));
            assertFalse(stations.contains("Pilot_station"));
            assertFalse(stations.contains(" pilot_station"));
            assertThrows(UnsupportedOperationException.class, () -> stations.add("other_station"));
            assertTrue(RVP_VehicleExtendedConfigManager.getOpticalPodStations(otherVehicle).isEmpty());
            assertTrue(RVP_VehicleExtendedConfigManager.getOpticalPodStations(unknownVehicle).isEmpty());
            assertTrue(RVP_VehicleExtendedConfigManager.getOpticalPodStations(null).isEmpty());
        } finally {
            configsField.set(manager, previousConfigs);
            rawField.set(manager, previousRaw);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"rvp_optical_pod_stations\": []}",
            "{\"rvp_optical_pod_stations\": null}",
            "{\"rvp_optical_pod_stations\": \"pilot_station\"}",
            "{\"rvp_optical_pod_stations\": {\"pilot_station\": true}}",
            "{\"parts\": [{\"rvp_optical_pod_stations\": [\"pilot_station\"]}]}"
    })
    void opticalPodStationsDefaultToEmptyWithoutATopLevelStringArray(String json) {
        // 验证解析器只接受顶层数组，缺省或无效声明不会启用扩展配置。
        var config = parse(json);
        assertTrue(config.opticalPodStations().isEmpty());
        assertFalse(config.isEnabled());
    }

    private static RVP_VehicleExtendedConfigManager.VehicleExtendedConfig parse(String json) {
        // 调用实际载具配置解析，覆盖原始槽索引和缺省配置。
        return RVP_VehicleExtendedConfigManager.parseVehicle(JsonParser.parseString(json).getAsJsonObject());
    }
}
