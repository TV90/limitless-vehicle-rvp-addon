package org.ywzj.rvp.client.screen;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RVP_AtvGridTest {
    @Test void samePanelUsesScaleTwoAtEveryGuiScale() {
        for (int scale = 1; scale <= 6; scale++) {
            var grid = RVP_AtvGrid.fit(12.0/scale, 88.0/scale, 1620.0/scale, 920.0/scale, scale);
            assertEquals(10, grid.columns());
            assertEquals(7, grid.rows());
            assertEquals(70, grid.size());
            assertEquals(16.0/scale, grid.left()/grid.unitsPerGui(), .001);
            assertEquals(92.0/scale, grid.top()/grid.unitsPerGui(), .001);
        }
    }

    @Test void viewportGrowsBeyondOldLimitAndNeverExceedsCache() {
        int old = 0;
        for (int width : new int[]{640, 1280, 1600, 1920, 2560, 3840, 7680}) {
            var g = RVP_AtvGrid.fit(0, 0, width * .42, width * .239, 2);
            assertTrue(g.size() >= old);
            if (width >= 1600) assertTrue(g.size() > 20);
            assertTrue(g.size() <= RVP_AtvGrid.MAX_TILES);
            assertEquals(g.left() + g.width(), g.x(g.columns()));
            assertEquals(g.top() + g.height(), g.y(g.rows()));
            old = g.size();
        }
    }

    @Test void preservesAnchorThroughResizesAndClampsEmptySearch() {
        for (int width : new int[]{35, 200, 724, 817, 1120, 1832, 4000}) {
            var grid = RVP_AtvGrid.fit(0, 0, width, 497, 2);
            int first = grid.pageFor(79, 122) * grid.size();
            assertTrue(first <= 79 && first + grid.size() > 79);
            assertEquals(0, grid.pageFor(79, 0));
            assertEquals(4 / grid.size(), grid.pageFor(79, 5));
        }
    }
}
