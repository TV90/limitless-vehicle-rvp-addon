package org.ywzj.rvp.client.render;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_WorkshopBayTest {
    @Test void followsClipInBothDirectionsAndRepeats() {
        long[] times = {0, 450, 900, 6999, 7000, 7450, 7900, 13999, 14000, 14450};
        float[] poses = {0, .45f, .9f, .9f, .9f, .45f, 0, 0, 0, .45f};
        for (int i = 0; i < times.length; i++) {
            assertEquals(poses[i], RVP_WorkshopAmmo.baySampleSeconds(times[i], .9f, false), 1e-5);
            assertEquals(.9f - poses[i], RVP_WorkshopAmmo.baySampleSeconds(times[i], .9f, true), 1e-5);
        }
    }
}
