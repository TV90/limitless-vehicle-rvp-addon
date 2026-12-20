package org.ywzj.rvp.vehicle;

import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.custom.sync.SyncDataEntry;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RVP_AimDeltaTest {
    // 独立模拟两条目标轴，字段版本直接随原条目传递。
    private final RVP_AimDelta x = new RVP_AimDelta(3), y = new RVP_AimDelta(4);

    private List<SyncDataEntry<?>> send(int tick, boolean flush, SyncDataEntry<?>... fields) {
        var entries = new ArrayList<>(List.of(fields));
        x.update(entries, tick, flush);
        y.update(entries, tick, flush);
        return entries;
    }

    private static SyncDataEntry<Float> angle(int axis, float value, int version) {
        return new SyncDataEntry<>(axis, null, value, version);
    }

    @Test void wrappedAnglesAndLastValue() {
        send(10, false, angle(3, 0, 1), angle(4, 179.99f, 1));
        var small = angle(4, -179.99f, 2);
        var limit = angle(3, .05f, 2);
        var ammo = new SyncDataEntry<>(7, null, 8, 3);
        assertEquals(List.of(limit, ammo), send(11, false, limit, small, ammo));
        assertEquals(List.of(small), send(12, false));
        assertTrue(send(13, false).isEmpty());
    }

    @Test void accumulationDeadlineAndAction() {
        send(0, false, angle(3, 0, 1), angle(4, 0, 1));
        for (int tick = 1; tick <= 2; tick++)
            assertTrue(send(tick, false, angle(3, tick * .02f, tick+1), angle(4, tick * .001f, tick+1)).isEmpty());
        var moved = angle(3, .06f, 4);
        assertEquals(List.of(moved), send(3, false, moved, angle(4, .003f, 4)));
        var newest = angle(4, .004f, 5);
        var fine = angle(3, .061f, 5);
        assertEquals(List.of(newest), send(4, false, fine, newest));
        assertEquals(List.of(fine), send(4, true));
        assertTrue(send(5, false).isEmpty());
    }
}
