package org.ywzj.rvp.entity.projectile;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_BulletRenderCorrectionTest {
    @Test
    void aStalePositionPacketCannotDragTheTracerBackTowardTheMovingTank() {
        double speed = 12.0 + 49.0 / 3.6 / 20.0;
        double correction = 72.0;
        int ticksRemaining = 5;
        assertTrue(speed - correction / ticksRemaining < 0.0);

        // 模拟位置包将实体拉回后，镜头仍跟随载具前进的多个画面刻。
        for (int tick = 0; tick < 20 && correction > 0.0; tick++) {
            double fraction = RVP_BulletEntity.renderCorrectionStepFraction(correction, speed, ticksRemaining);
            double recoveredDistance = correction * fraction;
            assertTrue(speed - recoveredDistance - 49.0 / 3.6 / 20.0 > 0.0);
            correction *= 1.0 - fraction;
            ticksRemaining = Math.max(1, ticksRemaining - 1);
        }
        assertEquals(0.0, correction);
    }

    @Test
    void smallCorrectionsFinishInTheNormalTrackingInterval() {
        assertEquals(0.2, RVP_BulletEntity.renderCorrectionStepFraction(1.0, 12.0, 5));
        assertEquals(1.0, RVP_BulletEntity.renderCorrectionStepFraction(1.0, 12.0, 1));
    }
}
