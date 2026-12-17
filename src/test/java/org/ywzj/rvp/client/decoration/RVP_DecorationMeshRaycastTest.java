package org.ywzj.rvp.client.decoration;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_DecorationMeshRaycastTest {
    /** 绑定模型空间中的一个 z=0 平面三角形。 */
    private static final float[] TRIANGLE = {0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f};

    @Test
    void segmentThroughTriangleReturnsFraction() {
        assertDelta(0.5D, RVP_DecorationMeshRaycast.intersectTriangle(
                new Vec3(0.2D, 0.2D, 5.0D), new Vec3(0.0D, 0.0D, -10.0D), TRIANGLE, 0, 3, 6));
        // 延长线命中（t 在 0..1 之外）视为未命中。
        assertEquals(-1.0D, RVP_DecorationMeshRaycast.intersectTriangle(
                new Vec3(0.2D, 0.2D, 5.0D), new Vec3(0.0D, 0.0D, -4.0D), TRIANGLE, 0, 3, 6));
    }

    @Test
    void missesOutsideBarycentricOrBehindRay() {
        assertEquals(-1.0D, RVP_DecorationMeshRaycast.intersectTriangle(
                new Vec3(2.0D, 2.0D, 5.0D), new Vec3(0.0D, 0.0D, -10.0D), TRIANGLE, 0, 3, 6));
        assertEquals(-1.0D, RVP_DecorationMeshRaycast.intersectTriangle(
                new Vec3(0.2D, 0.2D, 5.0D), new Vec3(0.0D, 0.0D, 10.0D), TRIANGLE, 0, 3, 6));
        assertEquals(-1.0D, RVP_DecorationMeshRaycast.intersectTriangle(
                new Vec3(0.2D, 0.2D, 5.0D), new Vec3(5.0D, 0.0D, 0.0D), TRIANGLE, 0, 3, 6));
    }

    private static void assertDelta(double expected, double actual) {
        assertEquals(expected, actual, 1.0E-9D);
    }
}
