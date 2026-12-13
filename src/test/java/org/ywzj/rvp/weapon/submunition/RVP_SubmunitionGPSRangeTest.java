package org.ywzj.rvp.weapon.submunition;

import com.google.gson.Gson;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.weapon.data.RVP_SubmunitionData;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_SubmunitionGPSRangeTest {
    private static final Gson GSON = new Gson();
    private static final Vec3 GPS_POINT = new Vec3(100, 64, -24);

    @Test
    void configuredGateUsesThreeDimensionalDistanceAndAcceptsBoundary() {
        RVP_SubmunitionRunner runner = runner("""
                {"gps_release_max_distance":80,"releases":[{"triggers":["on_fuse"]}]}
                """);
        assertTrue(runner.gpsRangeAllows(GPS_POINT, GPS_POINT.add(48, 64, 0)));
        assertFalse(runner.gpsRangeAllows(GPS_POINT, GPS_POINT.add(48, 64, 1)));
        assertFalse(runner.gpsRangeAllows(GPS_POINT, GPS_POINT.add(0, 81, 0)));
    }

    @Test
    void configuredGateRequiresGPSButUngatedRoundsKeepExistingBehavior() {
        assertFalse(runner("""
                {"gps_release_max_distance":80,"releases":[{}]}
                """).gpsRangeAllows(null, Vec3.ZERO));
        assertTrue(runner("""
                {"releases":[{}]}
                """).gpsRangeAllows(null, Vec3.ZERO));
        assertTrue(runner("""
                {"gps_release_max_distance":0,"releases":[{}]}
                """).gpsRangeAllows(null, Vec3.ZERO));
    }

    @Test
    void animationTimerIsOptInAndLeavesGroupRangeIntact() {
        var data = GSON.fromJson("""
                {"gps_release_max_distance":150,"releases":[{"independent_animation_timer":true},{}]}
                """, RVP_SubmunitionData.class);
        assertTrue(data.getReleases().get(0).usesIndependentAnimationTimer());
        assertFalse(data.getReleases().get(1).usesIndependentAnimationTimer());
        var runner = RVP_SubmunitionRunner.create(data, 0);
        assertFalse(runner.gpsRangeAllows(GPS_POINT, GPS_POINT.add(151,0,0)));
        assertTrue(runner.gpsRangeAllows(GPS_POINT, GPS_POINT.add(150,0,0)));
    }

    private static RVP_SubmunitionRunner runner(String json) {
        return RVP_SubmunitionRunner.create(GSON.fromJson(json, RVP_SubmunitionData.class), 0);
    }
}
