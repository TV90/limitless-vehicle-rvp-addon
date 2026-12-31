package org.ywzj.rvp.client.state;

import org.junit.jupiter.api.Test;
import org.ywzj.rvp.network.S2CMissileTrackAlert;

import static org.junit.jupiter.api.Assertions.*;

class RVP_ClientLockWarningStateTest {
    @Test
    void multipleMissilesRefreshOneToneUntilTheLastTrackExpires() {
        var state = new RVP_ClientLockWarningState(41);
        assertFalse(state.needsIrTone(0));
        state.refresh(S2CMissileTrackAlert.TYPE_IR, 0);
        state.refresh(S2CMissileTrackAlert.TYPE_AIR, 0);
        state.refresh(S2CMissileTrackAlert.TYPE_HITL_TV, 200);
        assertTrue(state.isIrTrack(499));
        assertFalse(state.isIrTrack(500));
        assertTrue(state.needsIrTone(699));
        assertFalse(state.needsIrTone(700));
        state.refresh(S2CMissileTrackAlert.TYPE_ARH, 700);
        assertTrue(state.isArhTrack(701));
        assertFalse(state.needsIrTone(701));
        assertFalse(new RVP_ClientLockWarningState(42).isArhTrack(701));
    }

    @Test
    void simultaneousRadarSearchesShareOneSoundWindow() {
        assertTrue(RVP_ClientWarnRelay.reserveSearchSound(0));
        assertFalse(RVP_ClientWarnRelay.reserveSearchSound(0));
        assertFalse(RVP_ClientWarnRelay.reserveSearchSound(499));
        assertTrue(RVP_ClientWarnRelay.reserveSearchSound(500));
    }

    @Test
    void simultaneousLaserSourcesDoNotStack() {
        var state = new RVP_ClientLockWarningState(41);
        state.refresh(S2CMissileTrackAlert.TYPE_LASER, 0);
        assertTrue(state.startLaserTone(0));
        assertFalse(state.startLaserTone(0));
        assertFalse(state.startLaserTone(499));
        assertTrue(state.startLaserTone(500));
        assertFalse(state.needsIrTone(500));
        assertTrue(state.isLaserTrack(1499));
        assertFalse(state.isLaserTrack(1500));
    }
}
