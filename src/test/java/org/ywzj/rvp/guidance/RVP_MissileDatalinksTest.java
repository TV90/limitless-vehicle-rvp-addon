package org.ywzj.rvp.guidance;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.guidance.RVP_MissileDatalinks.Role.*;

class RVP_MissileDatalinksTest {
    @Test void remainingCountsQueuedEntriesOnlyWhenTheyTakeOverAFreedLink() {
        var pool = new RVP_MissileDatalinks.Pool(2);
        assertEquals(2, pool.remaining());
        var first = launch(pool, 1);
        assertEquals(1, pool.remaining());
        var second = launch(pool, 2);
        assertEquals(0, pool.remaining());
        var third = launch(pool, 3);
        assertTrue(first.isWaiting());
        assertEquals(0, pool.remaining());
        pool.remove(second);
        assertEquals(RESERVE, first.role);
        assertEquals(0, pool.remaining());
        pool.remove(third);
        assertEquals(1, pool.remaining());
        pool.remove(first);
        assertEquals(2, pool.remaining());
    }

    @Test void latestLaunchEvictsRestoredLinkBeforePrimaryLink() {
        var pool = new RVP_MissileDatalinks.Pool(2);
        var a = launch(pool, 1);
        var b = launch(pool, 2);
        assertTrue(a.allowsRelay());
        assertTrue(b.allowsRelay());
        var c = launch(pool, 3);
        assertTrue(a.isWaiting());
        var d = launch(pool, 4);
        assertTrue(b.isWaiting());
        pool.remove(c);
        assertEquals(RESERVE, b.role);
        assertEquals(PRIMARY, d.role);
        var e = launch(pool, 5);
        assertTrue(b.isWaiting());
        assertEquals(PRIMARY, d.role);
        assertEquals(PRIMARY, e.role);
        pool.remove(e);
        assertEquals(RESERVE, b.role);
        assertTrue(a.isWaiting());
    }

    @Test void replacingVirtualFlightKeepsItsPriorityAndDoesNotFreeItsLink() {
        var pool = new RVP_MissileDatalinks.Pool(1);
        var first = launch(pool, 1);
        var second = launch(pool, 2);
        var replacement = new RVP_MissileDatalinks.Flight();
        replacement.launchOrder = second.launchOrder;
        pool.replace(second, replacement, 1);
        assertEquals(0, pool.remaining());
        assertTrue(first.isWaiting());
        assertEquals(PRIMARY, replacement.role);
        pool.remove(replacement);
        assertEquals(RESERVE, first.role);
    }

    private static RVP_MissileDatalinks.Flight launch(RVP_MissileDatalinks.Pool pool, long order) {
        var flight = new RVP_MissileDatalinks.Flight();
        flight.launchOrder = order;
        pool.add(flight);
        return flight;
    }
}
