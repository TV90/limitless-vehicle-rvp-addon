package org.ywzj.rvp.client.state;

import org.junit.jupiter.api.Test;
import org.ywzj.rvp.guidance.RVP_EnumHitlControlMode;

import java.util.ArrayDeque;

import static org.junit.jupiter.api.Assertions.*;

class RVP_HitlViewRetryTest {
    @Test
    void lateEnterFollowedByBlockedAndEndCannotReopenRetiredView() throws Exception {
        var type = RVP_ClientHitlState.class;
        var active = type.getDeclaredField("activeMissileId");
        var retired = type.getDeclaredField("retiredViews");
        active.setAccessible(true);
        retired.setAccessible(true);
        int previous = active.getInt(null);
        @SuppressWarnings("unchecked")
        var history = (ArrayDeque<Integer>) retired.get(null);
        var before = new ArrayDeque<>(history);
        try {
            RVP_ClientHitlState.retireView(300, RVP_EnumHitlControlMode.DESIGNATE);
            for (int i = 1; i <= 5; i++) {
                active.setInt(null, 300 - i);
                RVP_ClientHitlState.enter(300, RVP_EnumHitlControlMode.DESIGNATE);
                RVP_ClientHitlState.onHitlLinkState(300, true, false);
                RVP_ClientHitlState.endFeed(300);
                assertEquals(300 - i, RVP_ClientHitlState.getActiveMissileId());
                assertFalse(RVP_ClientHitlState.isHitlLinkBlocked());
            }
            RVP_ClientHitlState.retireView(900, RVP_EnumHitlControlMode.VIEW);
            assertFalse(history.contains(900));
            for (int i = 0; i < 100; i++) RVP_ClientHitlState.retireView(i, RVP_EnumHitlControlMode.MOUSE);
            assertEquals(32, history.size());
        } finally {
            active.setInt(null, previous);
            history.clear();
            history.addAll(before);
        }
    }
}
