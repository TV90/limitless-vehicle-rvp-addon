package org.ywzj.rvp.vehicle;

import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.custom.sync.SyncDataEntry;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RVP_SuspensionDeltaTest {
    // 每个用例模拟一只独立悬挂。
    private final RVP_SuspensionDelta delta = new RVP_SuspensionDelta();

    private static SyncDataEntry<Float> travel(float value) {
        return new SyncDataEntry<>(3, null, value, 7);
    }

    private List<SyncDataEntry<?>> send(SyncDataEntry<?>... fields) {
        var list = new ArrayList<>(List.of(fields));
        delta.filter(list, 0, false);
        return list;
    }

    @Test void sharedTravelFlushesLatestWithoutLosingContactOrLastSample() {
        var first = new ArrayList<SyncDataEntry<?>>(List.of(travel(0)));
        delta.filter(first, 10, true);
        assertEquals(1, first.size());
        var next = new ArrayList<SyncDataEntry<?>>(List.of(travel(.02f)));
        delta.filter(next, 11, true);
        assertTrue(next.isEmpty());
        var newest = new SyncDataEntry<>(3, null, .03f, 12);
        next.add(newest);
        delta.filter(next, 12, true);
        assertTrue(next.isEmpty());
        delta.filter(next, 13, true);
        assertEquals(List.of(newest), next);
        var end = travel(.05f);
        next.clear();
        next.add(end);
        delta.filter(next, 14, true);
        var land = new SyncDataEntry<>(4, null, true, 13);
        next.add(land);
        delta.filter(next, 15, true);
        assertEquals(List.of(end, land), next);
        next.clear();
        next.add(newest);
        delta.filter(next, 16, true);
        delta.filter(next, 17, false);
        assertEquals(List.of(newest), next);
    }

    @Test void cumulativeAndEdges() {
        assertEquals(1, send(travel(0)).size());
        var health = new SyncDataEntry<>(1, null, 10f, 2);
        assertEquals(List.of(health), send(health, travel(.002f)));
        assertTrue(send(travel(.004f)).isEmpty());
        assertEquals(1, send(travel(.005f)).size());
        var last = travel(.006f);
        assertTrue(send(last).isEmpty());
        var land = new SyncDataEntry<>(4, null, true, 8);
        assertEquals(List.of(last, land), send(land));
        var lift = new SyncDataEntry<>(4, null, false, 9);
        assertEquals(List.of(health, travel(.007f), lift), send(health, travel(.007f), lift));
        delta.reset();
        assertEquals(1, send(travel(.007f)).size());
    }

    @Test void lateObserverCannotMoveEarlierBaseline() {
        send(travel(0));
        delta.includeFull(List.of(travel(.004f)));
        assertTrue(send(travel(.003f)).isEmpty());
        assertEquals(1, send(travel(.006f)).size());
        delta.includeFull(List.of(travel(.002f)));
        assertEquals(1, send(travel(.008f)).size());
    }
}
