package org.ywzj.rvp.client.firecontrol;

import net.minecraft.client.CameraType;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer.ViewType;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_LaserRangefinderClientTest {
    @Test
    void onlyFirstPersonScopeEnablesLaserRangefinding() {
        assertTrue(RVP_LaserRangefinderClient.isOpticalView(ViewType.SCOPE, CameraType.FIRST_PERSON));
        assertFalse(RVP_LaserRangefinderClient.isOpticalView(ViewType.SCOPE, CameraType.THIRD_PERSON_BACK));
        assertFalse(RVP_LaserRangefinderClient.isOpticalView(ViewType.SCOPE, CameraType.THIRD_PERSON_FRONT));
        assertFalse(RVP_LaserRangefinderClient.isOpticalView(ViewType.OPERATOR, CameraType.FIRST_PERSON));
        assertFalse(RVP_LaserRangefinderClient.isOpticalView(ViewType.THIRD_PERSON, CameraType.THIRD_PERSON_BACK));
    }
}
