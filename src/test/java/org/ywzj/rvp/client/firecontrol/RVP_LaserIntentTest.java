package org.ywzj.rvp.client.firecontrol;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_LaserIntentTest {
    private final Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(30), 16f / 9, 0.05f, 100);

    @Test
    void settledTurretCentersTheRingEvenWhenTheBarrelIsElevated() {
        Vec3 elevated = new Vec3(0.3, 0.5, -1).normalize();
        Vec3 screen = RVP_LaserIntent.projectError(elevated, elevated, new Matrix4f().rotationZ(0.2f),
                projection, 1920, 1080);
        assertEquals(960, screen.x, 1e-6);
        assertEquals(540, screen.y, 1e-6);
    }

    @Test
    void projectedRingMovesRightAndUpAsTheCommandLeadsTheTurret() {
        Vec3 actual = new Vec3(0, 0, -1);
        Vec3 desired = new Vec3(0.04, 0.025, -1).normalize();
        Vec3 screen = RVP_LaserIntent.projectError(desired, actual, new Matrix4f(), projection, 1920, 1080);
        assertTrue(screen.x > 960);
        assertTrue(screen.y < 540);
        assertTrue(screen.z > 0);
        Vec3 halfway = RVP_LaserIntent.projectError(desired.lerp(actual, 0.5), actual,
                new Matrix4f(), projection, 1920, 1080);
        assertTrue(halfway.x > 960 && halfway.x < screen.x);
        assertTrue(halfway.y < 540 && halfway.y > screen.y);
    }
}
