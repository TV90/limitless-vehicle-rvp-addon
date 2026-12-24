package org.ywzj.rvp.countermeasure;

import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 热诱弹/箔条粒子距离降密：近处保持完整，远距离按档位减少。 */
class RVP_CountermeasureParticleLodTest {
    @Test
    void densityStepsDownByDistance() {
        assertEquals(1.0F, RVP_CountermeasureParticleLod.density(0));
        assertEquals(1.0F, RVP_CountermeasureParticleLod.density(64.0 * 64.0));
        assertEquals(0.5F, RVP_CountermeasureParticleLod.density(64.0 * 64.0 + 1));
        assertEquals(0.5F, RVP_CountermeasureParticleLod.density(128.0 * 128.0));
        assertEquals(0.25F, RVP_CountermeasureParticleLod.density(128.0 * 128.0 + 1));
        assertEquals(0.25F, RVP_CountermeasureParticleLod.density(256.0 * 256.0));
        assertEquals(0.125F, RVP_CountermeasureParticleLod.density(256.0 * 256.0 + 1));
        assertEquals(1.0F, RVP_CountermeasureParticleLod.density(Double.NaN));
    }

    @Test
    void rollAlwaysKeepsFullDensityAndDropsZeroDensity() {
        RandomSource random = RandomSource.create(42);
        for (int i = 0; i < 100; i++) {
            assertTrue(RVP_CountermeasureParticleLod.roll(1.0F, random));
            assertFalse(RVP_CountermeasureParticleLod.roll(0.0F, random));
        }
    }

    @Test
    void halfDensityProducesApproximatelyHalfSpawns() {
        RandomSource random = RandomSource.create(123456);
        int spawns = 0;
        for (int i = 0; i < 10000; i++) {
            if (RVP_CountermeasureParticleLod.roll(0.5F, random)) {
                spawns++;
            }
        }
        assertTrue(spawns > 4500 && spawns < 5500, "spawns=" + spawns);
    }
}
