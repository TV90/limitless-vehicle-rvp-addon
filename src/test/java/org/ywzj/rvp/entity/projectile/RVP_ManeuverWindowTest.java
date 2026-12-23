package org.ywzj.rvp.entity.projectile;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 二段过载熄火转向角滑动窗口单元测试。 */
class RVP_ManeuverWindowTest {

    @Test
    void requiresFullWindowBeforeReportingAverage() {
        RVP_ManeuverWindow window = new RVP_ManeuverWindow();
        window.reset(3);
        window.record(1.0);
        assertFalse(window.isFull());
        assertEquals(1.0, window.average(), 1.0E-9);
        window.record(2.0);
        window.record(3.0);
        assertTrue(window.isFull());
        assertEquals(2.0, window.average(), 1.0E-9);
    }

    @Test
    void slidingAverageDropsOldestSample() {
        RVP_ManeuverWindow window = new RVP_ManeuverWindow();
        window.reset(3);
        window.record(1.0);
        window.record(2.0);
        window.record(3.0);
        window.record(6.0);
        assertTrue(window.isFull());
        assertEquals((2.0 + 3.0 + 6.0) / 3.0, window.average(), 1.0E-9);
        assertEquals(List.of(2.0, 3.0, 6.0), window.snapshotList());
    }

    @Test
    void restoreAndResizeKeepLatestSamples() {
        RVP_ManeuverWindow window = new RVP_ManeuverWindow();
        window.restore(List.of(1.0, 2.0, 3.0));
        assertEquals(List.of(1.0, 2.0, 3.0), window.snapshotList());
        window.ensureCapacity(2);
        assertEquals(List.of(2.0, 3.0), window.snapshotList());
        window.ensureCapacity(4);
        window.record(4.0);
        assertFalse(window.isFull());
        assertEquals((2.0 + 3.0 + 4.0) / 3.0, window.average(), 1.0E-9);
    }

    @Test
    void nonFiniteSamplesCountAsZero() {
        RVP_ManeuverWindow window = new RVP_ManeuverWindow();
        window.reset(2);
        window.record(Double.NaN);
        window.record(-5.0);
        assertTrue(window.isFull());
        assertEquals(0.0, window.average(), 1.0E-9);
    }
}
