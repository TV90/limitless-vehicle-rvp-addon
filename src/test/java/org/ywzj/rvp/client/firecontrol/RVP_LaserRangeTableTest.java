package org.ywzj.rvp.client.firecontrol;

import net.minecraft.world.phys.Vec2;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_LaserRangeTableTest {
    private static final RVP_LaserRangeTable.Limits LIMITS =
            new RVP_LaserRangeTable.Limits(-12, 8, -180, 180);

    @Test
    void coincidenceLatchesDistanceAndElevationTogetherAtTickEighty() {
        var table = new RVP_LaserRangeTable();
        var sight = new Vec2(-6, 75);
        table.requestCoincidence(new RVP_LaserRangeTable.Result(175.7, -.4f), 50);
        assertEquals(80, table.remainingTicks(50));
        assertFalse(table.advance(129, true));
        assertEquals("---", table.rangeText());
        assertAngles(-6, 75, table.order(sight, LIMITS).aim());
        assertTrue(table.advance(130, true));
        assertEquals("176 m", table.rangeText());
        assertEquals(0, table.remainingTicks(130));
        var first = table.order(sight, LIMITS);
        assertAngles(-6.4f, 75, first.aim());
        assertEquals("+0.4°", RVP_LaserRangeTable.elevationText(first.appliedElevation()));
        var line = RVP_LaserRangeTable.sightFrom(first.aim(), first.appliedElevation());
        assertAngles(-6, 75, line);
        assertAngles(-6.4f, 75, table.order(line, LIMITS).aim());
        table.requestCoincidence(RVP_LaserRangeTable.Result.MISS, 150);
        assertFalse(table.advance(229, true));
        assertAngles(-6.4f, 75, table.order(line, LIMITS).aim());
        assertTrue(table.advance(230, true));
        assertFalse(table.hasMeasurement());
        assertAngles(-6, 75, table.order(line, LIMITS).aim());
    }

    @Test
    void coincidenceCancelsOnDamageOrAmmunitionChangeAndRespectsPitchStops() {
        var table = new RVP_LaserRangeTable();
        var sample = new RVP_LaserRangeTable.Result(242, -1.2f);
        table.requestCoincidence(sample, 20);
        assertFalse(table.advance(99, false));
        assertFalse(table.advance(100, true));
        table.requestCoincidence(sample, 120);
        table.clear();
        assertFalse(table.advance(200, true));
        assertFalse(table.hasMeasurement());
        table.requestCoincidence(sample, 300);
        table.requestCoincidence(new RVP_LaserRangeTable.Result(184, -.5f), 340);
        assertFalse(table.advance(380, true));
        assertTrue(table.advance(420, true));
        assertEquals("184 m", table.rangeText());
        var order = table.order(new Vec2(-11.9f, 13), LIMITS);
        assertAngles(-12, 13, order.aim());
        assertEquals(-.1f, order.appliedElevation(), .001f);
        table.clear();
        assertAngles(4, 13, table.order(new Vec2(4, 13), LIMITS).aim());
    }

    @Test
    void appliesLatchedRangeAndAngleAfterTenTicksToTheCurrentSight() {
        var table = new RVP_LaserRangeTable();
        table.request(new RVP_LaserRangeTable.Result(241.6, -2), 100);

        assertEquals("---", table.rangeText());
        assertFalse(table.advance(109, true));
        assertAngles(4, 170, table.order(new Vec2(4, 170), LIMITS).aim());

        assertTrue(table.advance(110, true));
        var order = table.order(new Vec2(4, 170), LIMITS);
        assertEquals("242 m", table.rangeText());
        assertAngles(2, 170, order.aim());
        assertEquals("+2.0°", RVP_LaserRangeTable.elevationText(order.appliedElevation()));

        // 经过镜头俯仰和炮塔转向后，撤回实际偏置得到新的准星，装表量与距离保持。
        Vec2 moved = RVP_LaserRangeTable.sightFrom(new Vec2(-4, -173), order.appliedElevation());
        assertAngles(-2, -173, moved);
        assertAngles(-4, -173, table.order(moved, LIMITS).aim());
        assertEquals("242 m", table.rangeText());
    }

    @Test
    void clipsActualElevationAtTheStopAndReappliesTheStoredAngleWhenInRange() {
        var table = new RVP_LaserRangeTable();
        table.request(new RVP_LaserRangeTable.Result(300, -2), 0);
        assertTrue(table.advance(10, true));

        var atStop = table.order(new Vec2(-11, 35), LIMITS);
        assertAngles(-12, 35, atStop.aim());
        assertAngles(-11, 35, RVP_LaserRangeTable.sightFrom(atStop.aim(), atStop.appliedElevation()));
        assertEquals("+1.0°", RVP_LaserRangeTable.elevationText(atStop.appliedElevation()));

        Vec2 moved = RVP_LaserRangeTable.sightFrom(new Vec2(-9, 47), atStop.appliedElevation());
        var awayFromStop = table.order(moved, LIMITS);
        assertAngles(-10, 47, awayFromStop.aim());
        assertEquals("+2.0°", RVP_LaserRangeTable.elevationText(awayFromStop.appliedElevation()));
        assertEquals("300 m", table.rangeText());
    }

    @Test
    void damageCancelsThePendingResultAndManualClearRemovesTheSavedAngle() {
        var table = new RVP_LaserRangeTable();
        table.request(new RVP_LaserRangeTable.Result(360, -2), 0);
        assertTrue(table.advance(10, true));
        table.request(new RVP_LaserRangeTable.Result(900, -4), 11);
        assertFalse(table.advance(16, false));
        assertFalse(table.advance(25, true));
        assertEquals("360 m", table.rangeText());
        assertAngles(-2, 0, table.order(Vec2.ZERO, LIMITS).aim());

        table.clear();
        assertFalse(table.hasMeasurement());
        assertEquals("---", table.rangeText());
        assertAngles(0, 0, table.order(Vec2.ZERO, LIMITS).aim());
        assertEquals("0.0°", RVP_LaserRangeTable.elevationText(0));
    }

    @Test
    void laterShotReplacesTheResultAndMissClearsAfterTheSameDelay() {
        var table = new RVP_LaserRangeTable();
        table.request(new RVP_LaserRangeTable.Result(160, -1), 0);
        assertTrue(table.advance(10, true));
        table.request(new RVP_LaserRangeTable.Result(620, -5), 11);
        assertFalse(table.advance(20, true));
        assertEquals("160 m", table.rangeText());
        assertTrue(table.advance(21, true));
        assertEquals("620 m", table.rangeText());
        assertAngles(-5, 0, table.order(Vec2.ZERO, LIMITS).aim());

        table.request(RVP_LaserRangeTable.Result.MISS, 22);
        assertFalse(table.advance(31, true));
        assertEquals("620 m", table.rangeText());
        assertTrue(table.advance(32, true));
        assertEquals("---", table.rangeText());
        assertAngles(0, 0, table.order(Vec2.ZERO, LIMITS).aim());
    }

    private static void assertAngles(float pitch, float yaw, Vec2 angles) {
        assertEquals(pitch, angles.x, 0.001f);
        assertEquals(yaw, angles.y, 0.001f);
    }
}
