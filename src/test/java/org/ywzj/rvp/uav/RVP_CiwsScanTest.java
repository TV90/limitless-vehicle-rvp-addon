package org.ywzj.rvp.uav;

import com.google.gson.JsonParser;
import java.util.UUID;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.config.RVP_DeployableCiwsConfig;
import static org.junit.jupiter.api.Assertions.*;

class RVP_CiwsScanTest {
    @Test void missilePreemptsAircraftWithoutRestartingBurst() {
        assertTrue(RVP_DeployableCiws.prefer(true, 400, false, 10));
        assertFalse(RVP_DeployableCiws.prefer(false, 10, true, 400));
        assertTrue(RVP_DeployableCiws.prefer(true, 10, true, 400));
        var config = RVP_DeployableCiwsConfig.parse(JsonParser.parseString(
                "{'auto_ciws':{'enabled':true,'radius':512,'burst_ticks':2,'cooldown_ticks':3}}").getAsJsonObject());
        assertTrue(config.contains(512, 0));
        assertFalse(config.contains(512, 1));
        var window = new RVP_DeployableCiws.BurstWindow();
        UUID missile = UUID.randomUUID();
        assertTrue(window.trigger(0, UUID.randomUUID(), config, false));
        assertTrue(window.trigger(1, missile, config, true));
        assertFalse(window.trigger(2, missile, config, true));
        assertTrue(window.trigger(5, missile, config, true));
    }

    @Test void maneuverWidensErrorAndReacquisitionResetsHistory() {
        var lead = new Vec3(30, 0, 400);
        var center = new Vec3(0, 0, 400);
        var straight = new Vec3(3, 0, 0);
        var turn = new Vec3(0, 0, -3);
        var random = RandomSource.create(12);
        var estimate = new RVP_DeployableCiws.LeadEstimate();
        var id = UUID.randomUUID();
        var p = estimate.approximate(0, id, straight, Vec3.ZERO, center, lead, random);
        assertTrue(p.distanceTo(lead) > 0);
        var q = estimate.approximate(1, id, turn, Vec3.ZERO, center, lead, random);
        assertTrue(q.distanceTo(lead) > p.distanceTo(lead));
        assertTrue(estimate.approximate(2, UUID.randomUUID(), turn, Vec3.ZERO, center, lead, random)
                .distanceTo(lead) < q.distanceTo(lead));
    }
}
