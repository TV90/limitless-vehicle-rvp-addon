package org.ywzj.rvp.client.drive;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RVP_DriveUplinkTest {
    @Test void retryRequiresTwoConsecutiveTimelyProbesAfterFailure() {
        var health = new RVP_DriveClientLink.Recovery();
        long ms = 1_000_000L;
        health.ping(1, 10*ms);
        health.reply(1, 70*ms);
        health.ping(2, 510*ms);
        health.reply(2, 610*ms);
        assertFalse(health.ready(20*ms, 620*ms));
        health.ping(3, 1010*ms);
        health.reply(2, 1020*ms);
        assertFalse(health.ready(20*ms, 1030*ms));
        health.reply(3, 1210*ms);
        assertTrue(health.ready(20*ms, 1220*ms));
        health.ping(4, 1510*ms);
        health.reply(4, 1711*ms);
        assertFalse(health.ready(20*ms, 1720*ms));
        health.ping(5, 2010*ms);
        health.reply(5, 2110*ms);
        health.ping(6, 2510*ms);
        health.ping(7, 3010*ms);
        health.reply(7, 3110*ms);
        assertFalse(health.ready(20*ms, 3120*ms));
    }
    @Test void movementEdgesKeepFunctionKeysAndAimModes() {
        int held = 0x3100;
        assertEquals(held | 5, RVP_DriveClient.edgeFlags(held | 8, 5));
        assertEquals(held, RVP_DriveClient.edgeFlags(held | 5, 0));
        assertEquals(held | 128, RVP_DriveClient.edgeFlags(held | 128, 128));
    }

    @Test void onlyProgressFromBeforeReliableRescueCanCancelCooldown() {
        long ms = 1_000_000L;
        var path = new RVP_DriveClient.Uplink();
        assertTrue(path.start(0, 2, true));
        assertFalse(path.start(250 * ms, 7, true));
        assertEquals(0, path.proofAfter(260 * ms));
        assertFalse(path.applied(7, 7, 260 * ms));
        assertFalse(path.start(300 * ms, 8, true));
        assertTrue(path.applied(6, 8, 320 * ms));
        assertTrue(path.start(350 * ms, 9, true));
        path.applied(8, 9, 400 * ms);
        assertFalse(path.start(570 * ms, 14, true));
        assertEquals(570 * ms, path.proofAfter(670 * ms));
        assertFalse(path.applied(13, 14, 670 * ms));
        assertFalse(path.start(710 * ms, 15, true));
    }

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
