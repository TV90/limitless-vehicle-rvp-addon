package org.ywzj.rvp.client.drive;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.drive.RVP_DriveLink.Signal.*;

class RVP_DrivePaceTest {
    @Test void downshiftOnDelayOrMissingProgressAndRecoverGradually() {
        var pace = new RVP_MotionClient.Pace();
        assertNull(pace.update(79, 0));
        assertEquals(RATE_10, pace.update(80, 0));
        assertNull(pace.update(110, 0));
        assertEquals(RATE_5, pace.update(Long.MIN_VALUE, 150));
        for (int i = 0; i < 3; i++) {
            assertNull(pace.update(40, 0));
            assertNull(pace.update(Long.MIN_VALUE, 150));
        }
        assertEquals(RATE_10, pace.update(40, 0));
        for (int i = 0; i < 3; i++) assertNull(pace.update(40, 0));
        assertEquals(RATE_20, pace.update(40, 0));
        assertEquals(RATE_5, pace.update(150, 0));
        pace.reset();
        assertEquals(RATE_10, pace.update(Long.MIN_VALUE, 100));
    }
}
