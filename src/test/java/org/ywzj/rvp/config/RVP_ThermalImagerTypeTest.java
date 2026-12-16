package org.ywzj.rvp.config;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.ywzj.rvp.mixin.WeaponUnitPojoMixin;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_ThermalImagerTypeTest {
    private final Gson gson = new Gson();

    @Test
    void readsResolutionAndExplicitColorsInOrder() {
        var station = gson.fromJson("""
                {"thermal_imager_type":["medium","green_low_light","black_hot","green_low_light","future"]}
                """, WeaponUnitPojoMixin.class);
        RVP_ThermalImagerType type = station.ywzj_rvp$getThermalImagerType();
        assertEquals(RVP_ThermalResolution.MEDIUM, type.resolution());
        assertEquals(List.of(RVP_ThermalColor.GREEN_LOW_LIGHT, RVP_ThermalColor.BLACK_HOT), type.colors());
        assertEquals(RVP_ThermalColor.GREEN_LOW_LIGHT, type.defaultColor());
        assertEquals(1, type.resolution().shaderClarity);
        assertEquals(2, type.defaultColor().palette);
    }

    @Test
    void allAppendsRemainingColorsAfterExplicitDefault() {
        var station = gson.fromJson("""
                {"thermal_imager_type":["low","red_hot","all"]}
                """, WeaponUnitPojoMixin.class);
        RVP_ThermalImagerType type = station.ywzj_rvp$getThermalImagerType();
        assertEquals(RVP_ThermalResolution.LOW, type.resolution());
        assertEquals(RVP_ThermalColor.RED_HOT, type.defaultColor());
        assertEquals(List.of(RVP_ThermalColor.RED_HOT, RVP_ThermalColor.WHITE_HOT, RVP_ThermalColor.BLACK_HOT,
                RVP_ThermalColor.GREEN_LOW_LIGHT, RVP_ThermalColor.BLUE_LOW_LIGHT,
                RVP_ThermalColor.YELLOW_PURPLE), type.colors());
        assertEquals(2, type.resolution().shaderClarity);
    }

    @Test
    void allWithoutExplicitColorDefaultsToWhiteHot() {
        var station = gson.fromJson("""
                {"thermal_imager_type":["high","all"]}
                """, WeaponUnitPojoMixin.class);
        RVP_ThermalImagerType type = station.ywzj_rvp$getThermalImagerType();
        assertEquals(RVP_ThermalResolution.HIGH, type.resolution());
        assertEquals(RVP_ThermalColor.WHITE_HOT, type.defaultColor());
        assertEquals(List.of(RVP_ThermalColor.values()), type.colors());
        assertEquals(0, type.resolution().shaderClarity);
    }

    @Test
    void resolutionWithoutValidColorKeepsResolutionAndDefaultsToWhiteHot() {
        var station = gson.fromJson("""
                {"thermal_imager_type":["medium"]}
                """, WeaponUnitPojoMixin.class);
        RVP_ThermalImagerType type = station.ywzj_rvp$getThermalImagerType();
        assertEquals(RVP_ThermalResolution.MEDIUM, type.resolution());
        assertEquals(List.of(RVP_ThermalColor.WHITE_HOT), type.colors());

        var missingColor = gson.fromJson("""
                {"thermal_imager_type":["low",null,{},"missing"]}
                """, WeaponUnitPojoMixin.class).ywzj_rvp$getThermalImagerType();
        assertEquals(RVP_ThermalResolution.LOW, missingColor.resolution());
        assertEquals(List.of(RVP_ThermalColor.WHITE_HOT), missingColor.colors());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"thermal_imager_type\":null}", "{\"thermal_imager_type\":\"white_hot\"}",
            "{\"thermal_imager_type\":\"missing\"}", "{\"thermal_imager_type\":[]}",
            "{\"thermal_imager_type\":[null,{},9]}", "{\"thermal_imager_type\":[\"very_low_res_white_hot\",\"white_hot\"]}",
            "{\"thermal_imager_type\":[\"future\",\"white_hot\"]}", "{\"thermal_imager_type\":{}}"})
    void invalidSchemaFallsBackToHighWhiteHot(String json) {
        RVP_ThermalImagerType type = gson.fromJson(json, WeaponUnitPojoMixin.class).ywzj_rvp$getThermalImagerType();
        assertEquals(RVP_ThermalImagerType.DEFAULT, type);
        assertEquals(RVP_ThermalResolution.HIGH, type.resolution());
        assertEquals(List.of(RVP_ThermalColor.WHITE_HOT), type.colors());
    }

    @Test
    void redHotColorSupportsEveryClarity() {
        for (RVP_ThermalResolution resolution : RVP_ThermalResolution.values()) {
            var station = gson.fromJson("{\"thermal_imager_type\":[\"" + resolution.id + "\",\"red_hot\",\"all\"]}",
                    WeaponUnitPojoMixin.class);
            RVP_ThermalImagerType type = station.ywzj_rvp$getThermalImagerType();
            assertEquals(resolution, type.resolution());
            assertEquals(RVP_ThermalColor.RED_HOT, type.defaultColor());
            assertTrue(type.colors().containsAll(List.of(RVP_ThermalColor.values())));
        }
    }
}
