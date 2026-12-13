package org.ywzj.rvp.client.state;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_HmdChannelStateTest {

    @Test
    void quickLockFollowsCurrentStationOnly() {
        // VT4B1 在炮手和车长之间切换，车长独有的雷达不影响炮手。
        assertTrue(RVP_HmdChannelState.allowsEo(true, false));
        assertFalse(RVP_HmdChannelState.allowsEo(false, true));
        assertFalse(RVP_HmdChannelState.allowsEo(true, true));
        assertFalse(RVP_HmdChannelState.allowsEo(false, false));
    }

    @Test
    void radarAndIrChannelsCanCoexist() {
        RVP_HmdChannelState state = new RVP_HmdChannelState();

        state.setIrActive(true);
        state.enableRadar();

        assertTrue(state.isRadarActive());
        assertTrue(state.isIrActive());
        assertTrue(state.isAnyActive());
    }

    @Test
    void disablingRadarDoesNotDisableIr() {
        RVP_HmdChannelState state = new RVP_HmdChannelState();
        state.setIrActive(true);
        state.enableRadar();

        state.disableRadar();

        assertFalse(state.isRadarActive());
        assertTrue(state.isIrActive());
        assertTrue(state.isAnyActive());
    }

    @Test
    void disablingIrDoesNotDisableRadar() {
        RVP_HmdChannelState state = new RVP_HmdChannelState();
        state.setIrActive(true);
        state.enableRadar();

        state.setIrActive(false);

        assertTrue(state.isRadarActive());
        assertFalse(state.isIrActive());
        assertTrue(state.isAnyActive());
    }

    @Test
    void disablingAllClearsBothChannels() {
        RVP_HmdChannelState state = new RVP_HmdChannelState();
        state.setIrActive(true);
        state.enableRadar();

        state.disableAll();

        assertFalse(state.isRadarActive());
        assertFalse(state.isIrActive());
        assertFalse(state.isAnyActive());
    }
}
