package org.ywzj.rvp.weapon.physics;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_LaserRangefinderBallisticsTest {
    @Test
    void correctsDropAndInheritedMotionUsingCannonTicks() {
        Vec3 point = new Vec3(220, -12, 46);
        Vec3 inherited = new Vec3(0.2, 0.03, -0.5);
        double speed = 13.0;
        float friction = 0.012f;
        float gravity = 0.085f;
        int life = 80;
        Vec3 direction = RVP_UnguidedBallisticMath.solveCannonDirection(point, inherited, speed, friction, gravity, life);
        assertNotNull(direction);
        assertTrue(direction.y > point.normalize().y);

        Vec3 position = Vec3.ZERO;
        Vec3 velocity = direction.scale(speed).add(inherited);
        double missDistance = Double.POSITIVE_INFINITY;
        for (int tick = 0; tick < life; tick++) {
            var step = RVP_UnguidedBallisticMath.stepCannon(position, velocity, friction, gravity);
            Vec3 move = step.position().subtract(position);
            double fraction = Mth.clamp(point.subtract(position).dot(move) / move.lengthSqr(), 0, 1);
            missDistance = Math.min(missDistance, position.add(move.scale(fraction)).distanceTo(point));
            position = step.position();
            velocity = step.velocity();
        }
        assertTrue(missDistance < 0.001, "miss distance " + missDistance);
    }

    @Test
    void closeTargetInFirstTickUsesDirectSightAndOutOfLifetimeTargetHasNoSolution() {
        Vec3 point = new Vec3(3, 0.2, 15);
        Vec3 direction = RVP_UnguidedBallisticMath.solveCannonDirection(point, Vec3.ZERO, 30, 0.05f, 0.1f, 1);
        assertNotNull(direction);
        assertTrue(direction.distanceTo(point.normalize()) < 1e-6);
        assertNull(RVP_UnguidedBallisticMath.solveCannonDirection(point.scale(50), Vec3.ZERO, 30, 0.05f, 0.1f, 2));
    }
}
