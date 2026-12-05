package org.ywzj.rvp.config;

import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.vehicle.RVP_GroupedAmmoCompatibility;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData.FireControlSensorType;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    private static RVP_VehicleExtendedConfigManager.VehicleExtendedConfig parse(String json) {
        // 调用实际载具配置解析，覆盖原始槽索引和缺省配置。
        return RVP_VehicleExtendedConfigManager.parseVehicle(JsonParser.parseString(json).getAsJsonObject());
    }
}
