package org.ywzj.rvp.client.gui;

import net.minecraft.client.renderer.Rect2i;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_GroundIrScanFrameTest {
    private static final int WIDTH = 640;
    private static final int HEIGHT = 360;
    private static final Vec3 FORWARD = new Vec3(0, 0, 1);

    @Test
    void usesHalfTheConfiguredAngleAndRespectsMagnification() {
        Rect2i frame = project(FORWARD, 4f, 300);
        Rect2i zoomed = project(FORWARD, 4f, 600);

        assertNotNull(frame);
        assertNotNull(zoomed);
        int radius = (int) Math.ceil(300 * Math.tan(Math.toRadians(2)));
        int zoomedRadius = (int) Math.ceil(600 * Math.tan(Math.toRadians(2)));
        assertEquals(WIDTH / 2 - radius, frame.getX());
        assertEquals(HEIGHT / 2 - radius, frame.getY());
        assertEquals(radius * 2, frame.getWidth());
        assertEquals(radius * 2, frame.getHeight());
        assertEquals(zoomedRadius * 2, zoomed.getWidth());
        assertEquals(zoomedRadius * 2, zoomed.getHeight());
    }

    @Test
    void projectsTheScanAxisInsteadOfCenteringOnTheScreen() {
        double yaw = Math.toRadians(12);
        Rect2i frame = project(new Vec3(Math.sin(yaw), 0, Math.cos(yaw)), 4f, 300);

        assertNotNull(frame);
        assertEquals((int) Math.floor(WIDTH / 2.0 + 300 * Math.tan(Math.toRadians(10))), frame.getX());
        assertEquals((int) Math.ceil(WIDTH / 2.0 + 300 * Math.tan(Math.toRadians(14))),
                frame.getX() + frame.getWidth());
    }

    @Test
    void keepsTheTrueEdgesOutsideTheViewportAtHighMagnification() {
        Rect2i frame = project(FORWARD, 4f, 6_000);

        assertNotNull(frame);
        assertTrue(frame.getY() < 0);
        assertTrue(frame.getY() + frame.getHeight() > HEIGHT);
    }

    @Test
    void skipsZeroAngleAndProjectionsBehindTheCamera() {
        assertNull(project(FORWARD, 0f, 300));
        assertNull(project(FORWARD.reverse(), 4f, 300));
    }

    /** 用可控焦距模拟开镜画面，保留与本体投影相同的深度符号。 */
    private static Rect2i project(Vec3 axis, float fov, double focalLength) {
        return RVP_HmdOverlay.projectGroundIrScanFrame(Vec3.ZERO, axis, fov, WIDTH, HEIGHT,
                point -> new Vec3(WIDTH / 2.0 + focalLength * point.x / point.z,
                        HEIGHT / 2.0 - focalLength * point.y / point.z, point.z));
    }
}
