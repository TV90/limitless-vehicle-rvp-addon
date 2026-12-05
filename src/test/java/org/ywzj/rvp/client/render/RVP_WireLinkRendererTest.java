package org.ywzj.rvp.client.render;

import org.junit.jupiter.api.Test;

import java.util.function.IntBinaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_WireLinkRendererTest {
    @Test
    void steppedCornerIsContinuousAcrossBothBlockEdges() {
        IntBinaryOperator terrain = (x, z) -> x == 1 ? (z == 1 ? 72 : 66) : 64;
        double beforeX = RVP_WireLinkRenderer.smoothedGroundHeight(0.99999, 0.75, terrain);
        double afterX = RVP_WireLinkRenderer.smoothedGroundHeight(1.00001, 0.75, terrain);
        double beforeZ = RVP_WireLinkRenderer.smoothedGroundHeight(0.8, 0.99999, terrain);
        double afterZ = RVP_WireLinkRenderer.smoothedGroundHeight(0.8, 1.00001, terrain);
        assertEquals(beforeX, afterX, 0.001);
        assertEquals(beforeZ, afterZ, 0.001);
        assertTrue(afterX >= 66);
        assertEquals(72, RVP_WireLinkRenderer.smoothedGroundHeight(1.5, 1.5, terrain), 0.001);
    }

    @Test
    void missingColumnDoesNotInventTerrainOrLowerAnAdjacentLoadedColumn() {
        IntBinaryOperator terrain = (x, z) -> x == 0 && z == 0 ? 64 : Integer.MIN_VALUE;
        assertEquals(64, RVP_WireLinkRenderer.smoothedGroundHeight(0.9, 0.4, terrain), 0.001);
        assertEquals(Double.NEGATIVE_INFINITY, RVP_WireLinkRenderer.smoothedGroundHeight(1.1, 0.4, terrain));
    }
}
