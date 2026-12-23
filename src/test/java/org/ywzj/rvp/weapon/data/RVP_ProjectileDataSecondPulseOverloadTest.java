package org.ywzj.rvp.weapon.data;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link RVP_ProjectileData} 第二脉冲过载熄火字段默认值与启用门控测试。 */
class RVP_ProjectileDataSecondPulseOverloadTest {

    private final Gson gson = new Gson();

    @Test
    void defaultsRemainDisabled() {
        RVP_ProjectileData data = new RVP_ProjectileData();
        assertFalse(data.isSecondPulseOverloadShutdown());
        assertEquals(0f, data.getResolvedSecondPulseOverloadLimit(), 1.0E-6f);
        assertEquals(0, data.getResolvedSecondPulseOverloadWindowTick());
    }

    @Test
    void shutdownRequiresRocketEngineSecondPulseSwitchAndPositiveLimit() {
        assertTrue(parse("""
                {"has_rocket_engine":true,"second_pulse":true,
                 "second_pulse_overload_shutdown":true,"second_pulse_overload_limit":2.5}
                """).isSecondPulseOverloadShutdown());

        assertFalse(parse("""
                {"has_rocket_engine":true,"second_pulse":true,
                 "second_pulse_overload_limit":2.5}
                """).isSecondPulseOverloadShutdown());
        assertFalse(parse("""
                {"has_rocket_engine":true,"second_pulse":false,
                 "second_pulse_overload_shutdown":true,"second_pulse_overload_limit":2.5}
                """).isSecondPulseOverloadShutdown());
        assertFalse(parse("""
                {"has_rocket_engine":false,"second_pulse":true,
                 "second_pulse_overload_shutdown":true,"second_pulse_overload_limit":2.5}
                """).isSecondPulseOverloadShutdown());
        assertFalse(parse("""
                {"has_rocket_engine":true,"second_pulse":true,
                 "second_pulse_overload_shutdown":true,"second_pulse_overload_limit":0}
                """).isSecondPulseOverloadShutdown());
        assertFalse(parse("""
                {"has_rocket_engine":true,"second_pulse":true,
                 "second_pulse_overload_shutdown":true,"second_pulse_overload_limit":-1}
                """).isSecondPulseOverloadShutdown());
    }

    @Test
    void windowDefaultsToFortyAndClampsResolvedRange() {
        RVP_ProjectileData defaults = parse("""
                {"has_rocket_engine":true,"second_pulse":true,
                 "second_pulse_overload_shutdown":true,"second_pulse_overload_limit":2.5}
                """);
        assertEquals(40, defaults.getResolvedSecondPulseOverloadWindowTick());

        assertEquals(25, parse("""
                {"has_rocket_engine":true,"second_pulse":true,
                 "second_pulse_overload_shutdown":true,"second_pulse_overload_limit":2.5,
                 "second_pulse_overload_window_tick":25}
                """).getResolvedSecondPulseOverloadWindowTick());
        assertEquals(40, parse("""
                {"has_rocket_engine":true,"second_pulse":true,
                 "second_pulse_overload_shutdown":true,"second_pulse_overload_limit":2.5,
                 "second_pulse_overload_window_tick":0}
                """).getResolvedSecondPulseOverloadWindowTick());
        assertEquals(1200, parse("""
                {"has_rocket_engine":true,"second_pulse":true,
                 "second_pulse_overload_shutdown":true,"second_pulse_overload_limit":2.5,
                 "second_pulse_overload_window_tick":5000}
                """).getResolvedSecondPulseOverloadWindowTick());

        assertEquals(0, parse("""
                {"has_rocket_engine":true,"second_pulse":true,
                 "second_pulse_overload_shutdown":false,"second_pulse_overload_limit":2.5,
                 "second_pulse_overload_window_tick":25}
                """).getResolvedSecondPulseOverloadWindowTick());
        assertEquals(0f, parse("""
                {"has_rocket_engine":true,"second_pulse":true,
                 "second_pulse_overload_shutdown":false,"second_pulse_overload_limit":2.5}
                """).getResolvedSecondPulseOverloadLimit(), 1.0E-6f);
    }

    private RVP_ProjectileData parse(String json) {
        return gson.fromJson(json, RVP_ProjectileData.class);
    }
}
