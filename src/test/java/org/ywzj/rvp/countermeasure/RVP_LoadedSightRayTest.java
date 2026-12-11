package org.ywzj.rvp.countermeasure;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_LoadedSightRayTest {
    @Test
    void preservesNonIntegralRayEndpointAcrossLoadedBoundary() {
        Vec3 end = new Vec3(16.4, 80, -2.25);
        assertEquals(end, RVP_CountermeasureState.clampRayToLoadedChunks(
                new Vec3(15.85, 80, -2.25), end, (x, z) -> true));
    }

    @Test
    void detectsThinDiagonalCrossingOfAnUnloadedChunk() {
        Vec3 start = new Vec3(15.8, 70, 15.7);
        Vec3 end = new Vec3(16.8, 70, 16.7);
        Vec3 result = RVP_CountermeasureState.clampRayToLoadedChunks(start, end,
                (x, z) -> x != 1 || z != 0);
        assertTrue(result.x < 16 && result.x > 15.99 && result.z < 16);
        assertNull(RVP_CountermeasureState.clampRayToLoadedChunks(start, end, (x, z) -> false));
    }
}
