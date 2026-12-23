package org.ywzj.rvp.projectile.simulation;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileEntitySimulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 通过真实制导与运动链验证二段推力过载熄火且不可重新点燃。 */
class RVP_SecondPulseOverloadSimulationTest {

    @Test
    void sustainedTurnDuringSecondPulseExtinguishesAndCannotRestart() {
        String json = """
                {
                  "type": "rvp:missile",
                  "life": 200,
                  "projectile_data": {
                    "velocity": 3,
                    "has_rocket_engine": true,
                    "mass": 100,
                    "thrust": 1,
                    "motor_burn_time": 1,
                    "gravity": 0,
                    "max_speed": 10,
                    "second_pulse": true,
                    "second_pulse_thrust": 5,
                    "second_pulse_burn_time": 30,
                    "second_pulse_trigger_speed": 100,
                    "second_pulse_overload_shutdown": true,
                    "second_pulse_overload_limit": 0.5,
                    "second_pulse_overload_window_tick": 3,
                    "turning_factor": {"[[0,inf]]": 0.2}
                  },
                  "guidance_data": {"guidance_type": "GPS", "max_guidance_angle": 180}
                }
                """;
        var weapon = RVP_ProjectileSimulationWeapon.parse("rvp:probe",
                JsonParser.parseString(json).getAsJsonObject(), "0".repeat(64));
        var scene = new RVP_ProjectileSimulationScenario();
        scene.id = "pulse-overload";
        scene.name = "二段过载熄火";
        scene.weapon = "rvp:probe";
        scene.position = new double[]{0, 100, 0};
        scene.groundY = 64;
        scene.yaw = 0;
        scene.pitch = 0;
        scene.target = new double[]{80, 100, 80};
        scene.ticks = 60;
        var flight = new RVP_ProjectileEntitySimulation(weapon.data(), weapon.kind(), scene);
        RVP_BaseBullet entity = flight.entity();

        boolean started = false;
        boolean extinguished = false;
        int stepsAfterStart = 0;
        for (int tick = 0; tick < 20 && !extinguished; tick++) {
            var snapshot = flight.step();
            if (entity.getSecondPulseStartTick() < 0) {
                assertFalse(entity.isSecondPulseExtinguished());
                continue;
            }
            started = true;
            stepsAfterStart++;
            if (entity.isSecondPulseExtinguished()) {
                extinguished = true;
                assertFalse(entity.isSecondMotorPulseBurningNow());
                assertFalse(snapshot.motorStage().equals("第二脉冲燃烧"));
                assertEquals(0.0, snapshot.thrust(), 1.0E-9);
            } else {
                assertTrue(snapshot.motorStage().equals("第二脉冲燃烧"), "窗口未满时二段应保持燃烧");
            }
        }
        assertTrue(started, "二脉冲必须已经点燃");
        assertTrue(extinguished, "持续高于阈值的转向角必须触发二段过载熄火");
        assertEquals(3, stepsAfterStart, "恰好累计满窗口刻度后熄火");

        for (int tick = 0; tick < 10; tick++) {
            var snapshot = flight.step();
            assertTrue(entity.isSecondPulseExtinguished(), "熄火后不得重新点燃");
            assertFalse(entity.isSecondMotorPulseBurningNow());
            assertEquals(0.0, snapshot.thrust(), 1.0E-9);
        }
    }
}
