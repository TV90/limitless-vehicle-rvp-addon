package org.ywzj.rvp.drive;

import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.vehicle.control.ControlUnit;

import static org.junit.jupiter.api.Assertions.*;

class RVP_RotarySeatHandoffTest {
    @Test
    void headingSurvivesBothResetsAndGunnerPacketsUntilRealPilotInput() {
        var pilot = new ControlUnit(null);
        var gunner = new ControlUnit(null);
        for (float yaw : new float[]{131, -179, 0, 359}) {
            pilot.reset();
            assertFalse(pilot.yRotKeep);
            assertEquals(0, pilot.yRot);
            RVP_RotarySeatHandoff.hold(pilot, yaw, true);
            assertEquals(yaw, pilot.yRot);
            RVP_RotarySeatHandoff.accept(gunner);
            RVP_RotarySeatHandoff.hold(pilot, yaw + 1, true);
            assertEquals(yaw, pilot.yRot);
            pilot.reset();
            for (int i = 0; i < 8; i++) {
                RVP_RotarySeatHandoff.hold(pilot, yaw + 2, false);
                assertEquals(yaw, pilot.yRot);
            }
            RVP_RotarySeatHandoff.accept(pilot);
            pilot.yRot = 0;
            RVP_RotarySeatHandoff.hold(pilot, yaw, false);
            assertEquals(0, pilot.yRot);
        }
    }
}
