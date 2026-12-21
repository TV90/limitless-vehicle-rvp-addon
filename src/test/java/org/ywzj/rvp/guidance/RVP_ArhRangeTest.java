package org.ywzj.rvp.guidance;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_ArhRangeTest {
    @Test void smallSignaturesGetOneSquareRoot() {
        assertEquals(38.4, 384 * RVP_ArhRange.scale(.01), 1e-6);
        assertEquals(96, 384 * RVP_ArhRange.scale(.0625), 1e-6);
        assertEquals(.5, RVP_ArhRange.scale(.1 * 2.5), 1e-6);
    }

    @Test void preservesZeroAndLargeSignatures() {
        for (double f : new double[]{0, 1, 1.2, 500}) assertEquals(f, RVP_ArhRange.scale(f));
    }
}
