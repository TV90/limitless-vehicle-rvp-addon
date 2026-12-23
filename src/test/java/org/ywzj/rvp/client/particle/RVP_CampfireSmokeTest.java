package org.ywzj.rvp.client.particle;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** 原版碰撞查询会触及边界外一格，跨区段时不得遗漏相邻方块。 */
class RVP_CampfireSmokeTest {
    @Test void sweptSectionsCoverBothDirectionsIncludingNegativeCoordinates() {
        for (int boundary : new int[]{-64, -16, 0, 16, 320}) {
            int section = boundary >> 4;
            assertEquals(section, RVP_CampfireSmoke.low(boundary + 1.25, .5) >> 4);
            assertEquals(section-1, RVP_CampfireSmoke.low(boundary + 1.25, -.25) >> 4);
            assertEquals(section-1, RVP_CampfireSmoke.high(boundary - 1.25, -.5) >> 4);
            assertEquals(section, RVP_CampfireSmoke.high(boundary - 1.25, .25) >> 4);
            assertEquals(section-1, RVP_CampfireSmoke.low(boundary + 1.00000001, 0) >> 4);
            assertEquals(section, RVP_CampfireSmoke.high(boundary - 1.00000001, 0) >> 4);
        }
    }
}
