package org.ywzj.rvp.guidance;

import com.google.gson.JsonParser;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.vehicle.BoneInfraredSearchConfig;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.ywzj.rvp.guidance.RVP_InfraredSearchConfidence.detects;
import static org.ywzj.rvp.guidance.RVP_InfraredSearchConfidence.fixedWingHeat;
import static org.ywzj.rvp.guidance.RVP_InfraredSearchConfidence.missileBase;
import static org.ywzj.rvp.guidance.RVP_InfraredSearchConfidence.vehicleBase;
import static org.ywzj.rvp.guidance.RVP_InfraredSearchConfidence.vehicleHeat;

class RVP_InfraredSearchTest {
    @Test
    void requiresVisiblePointAndStrictlyMoreThanFiftyPercent() {
        assertFalse(detects(0.70, 0.0));
        assertFalse(detects(0.20, 1.0));
        assertTrue(detects(0.201, 1.0));
    }

    @Test
    void separatesRunningVehiclesAndAfterburnersAtCalibrationDistances() {
        double groundSize = projectedSize(4, 384);
        assertTrue(detects(vehicleBase(groundSize, vehicleHeat(384, true)), 1.0));
        assertFalse(detects(vehicleBase(groundSize, vehicleHeat(384, false)), 1.0));

        double fighterSize = projectedSize(8, 450);
        assertTrue(detects(vehicleBase(fighterSize, fixedWingHeat(2.5, 115, true)), 1.0));
        assertFalse(detects(vehicleBase(fighterSize, fixedWingHeat(2.5, 100, true)), 1.0));
    }

    @Test
    void distinguishesPoweredMissilesAndCoastingMissilesAt250Meters() {
        assertTrue(detects(missileBase(250, 2.5, true), 1.0));
        assertFalse(detects(missileBase(250, 2.5, false), 1.0));
        assertFalse(detects(missileBase(250, 2.0, true), 1.0));
        assertFalse(detects(missileBase(300, 2.5, true), 1.0));
    }

    @Test
    void negativePitchIsUpAndLimitsFollowTheAircraftBank() {
        var config = BoneInfraredSearchConfig.parse(JsonParser.parseString(
                "{\"range\":512,\"yaw_half_angle\":70,\"min_pitch\":-50,\"max_pitch\":10}"));
        assertNotNull(config);
        var identity = new Quaternionf();
        assertTrue(BoneInfraredSearchConfig.direction(identity, 0, -50).y > 0);
        assertTrue(BoneInfraredSearchConfig.direction(identity, 0, 10).y < 0);

        var aircraft = new Quaternionf().rotateY(1.0F).rotateX(-0.4F).rotateZ(0.7F);
        var inverse = new Quaternionf(aircraft).invert();
        assertTrue(config.contains(BoneInfraredSearchConfig.direction(aircraft, 70, -50).scale(100), inverse));
        assertTrue(config.contains(BoneInfraredSearchConfig.direction(aircraft, -70, 10).scale(100), inverse));
        assertFalse(config.contains(BoneInfraredSearchConfig.direction(aircraft, 71, 0).scale(100), inverse));
        assertFalse(config.contains(BoneInfraredSearchConfig.direction(aircraft, 0, -51).scale(100), inverse));
        assertFalse(config.contains(BoneInfraredSearchConfig.direction(aircraft, 0, 11).scale(100), inverse));
        assertFalse(config.contains(BoneInfraredSearchConfig.direction(aircraft, 0, 0).scale(513), inverse));
    }

    @Test
    void omnidirectionalDeviceIncludesRearAndBothPolesWithinRange() {
        var config = new BoneInfraredSearchConfig(1024, 180, -90, 90);
        var identity = new Quaternionf();
        assertTrue(config.contains(new Vec3(0, 0, -1024), identity));
        assertTrue(config.contains(new Vec3(0, 1024, 0), identity));
        assertTrue(config.contains(new Vec3(0, -1024, 0), identity));
        assertFalse(config.contains(new Vec3(0, -1025, 0), identity));
    }

    private static double projectedSize(double size, double range) {
        return size / (2 * Math.tan(Math.toRadians(35)) * range);
    }
}
