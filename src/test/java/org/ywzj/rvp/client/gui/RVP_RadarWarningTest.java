package org.ywzj.rvp.client.gui;

import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.vehicle.passenger.WarningReceiver;
import org.ywzj.vehicle.vehicle.pojo.WarnType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class RVP_RadarWarningTest {
    @Test
    void centerWarningKeepsAllDirectionsAndPrioritizesLaunchOverLock() {
        var receiver = new WarningReceiver(null);
        receiver.targets.put(10, new WarningReceiver.WarnTarget(WarnType.RADAR_SEARCH, "A", 0L));
        assertNull(RVP_RadarOverlay.centerWarning(receiver));
        receiver.targets.put(11, new WarningReceiver.WarnTarget(WarnType.RADAR_LOCK, "B", 0L));
        receiver.targets.put(12, new WarningReceiver.WarnTarget(WarnType.RADAR_LOCK, "C", 0L));
        assertEquals("ui.being_locked", RVP_RadarOverlay.centerWarning(receiver));
        receiver.targets.put(13, new WarningReceiver.WarnTarget(WarnType.MISSILE_LAUNCH, "D", 0L));
        receiver.targets.put(14, new WarningReceiver.WarnTarget(WarnType.MISSILE_LAUNCH, "E", 0L));
        assertEquals("ui.missile_incoming", RVP_RadarOverlay.centerWarning(receiver));
        assertEquals(5, receiver.targets.size());
    }
}
