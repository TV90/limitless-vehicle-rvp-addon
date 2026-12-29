package org.ywzj.rvp.vehicle;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_FallbackWeaponUnitTest {
    @Test void onlyExplicitNamedStationsCanBorrow() {
        // 未配置或没有有效席位时，保留本体工厂。
        assertTrue(RVP_FallbackWeaponUnit.bindings(JsonParser.parseString("{}")).isEmpty());
        var json = JsonParser.parseString("""
                {"rvp_fallback_weapons":{"turret":"pilot","missile":false,"empty":" ","other":{}}}
                """);
        assertEquals(Map.of("turret", "pilot"), RVP_FallbackWeaponUnit.bindings(json));
    }
}
