package org.ywzj.rvp.client.drive;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_PassengerViewTest {
    @Test
    void observesConsecutiveStallsUntilPlayerTicksResume() {
        var view = new RVP_DriveClient.PassengerView();
        var player = new Object();
        var vehicle = new Object();
        // 首个样本与正常推进的玩家刻都不应触发缺块检查。
        assertFalse(view.stalled(player, vehicle, 0, 10));
        assertFalse(view.stalled(player, vehicle, 1, 11));
        assertTrue(view.stalled(player, vehicle, 1, 12));
        assertFalse(view.mountStopped);
        for (int i = 0; i < 300; i++) {
            assertTrue(view.stalled(player, vehicle, 1, 12));
            assertTrue(view.mountStopped);
        }
        assertFalse(view.stalled(player, vehicle, 2, 13));
        assertFalse(view.mountStopped);
        assertTrue(view.stalled(player, vehicle, 2, 14));
        assertFalse(view.mountStopped);
    }

    @Test
    void resetsForNewInstancesAndLeavingTheSeat() {
        var view = new RVP_DriveClient.PassengerView();
        // 模拟同编号的新实体，按值相等无法区分重生和换乘。
        record Entity(int id) {}
        var player = new Entity(1);
        var vehicle = new Entity(2);
        assertFalse(view.stalled(player, vehicle, 55, 7));
        assertFalse(view.stalled(player = new Entity(1), vehicle, 55, 7));
        assertFalse(view.stalled(player, vehicle = new Entity(2), 55, 7));
        assertFalse(view.mountStopped);
        assertTrue(view.stalled(player, vehicle, 55, 7));
        assertTrue(view.mountStopped);
        view.clear();
        assertFalse(view.stalled(player, vehicle, 55, 7));
        assertFalse(view.mountStopped);
    }
}
