package org.ywzj.rvp.client.drive;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RVP_DriveUplinkTest {
    @Test void lateOrDuplicateProgressCannotKeepOldInputAlive() {
        var path = new RVP_DriveClient.Uplink();
        long ms = 1_000_000L;
        assertTrue(path.start(0, 2, true));
        path.applied(2, 3, 50 * ms);
        path.applied(2, 5, 190 * ms);
        path.applied(20, 6, 230 * ms);
        assertTrue(path.start(299 * ms, 7, true));
        assertFalse(path.start(300 * ms, 8, true));
        assertFalse(path.start(2299 * ms, 48, true));
        assertFalse(path.start(2300 * ms, 49, false));
        assertTrue(path.start(2350 * ms, 50, true));
        path.applied(7, 51, 2500 * ms);
        assertFalse(path.start(2600 * ms, 55, true));
    }
}
