package org.ywzj.rvp.client;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.client.resource.vehicle.RVP_BaseDisplay;
import org.ywzj.rvp.client.resource.vehicle.RVP_BaseDisplayPojo;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

import static org.junit.jupiter.api.Assertions.*;

/** 旧资源包中的距离配置不能改写本体音轨，也不能替代缺失的开火音。 */
class RVP_ClientVehicleSoundTest {
    @BeforeAll static void bootstrap() { RVP_ProjectileSimulationBootstrap.initialize(); }

    private static RVP_BaseDisplay display(String json) {
        return new RVP_BaseDisplay(GsonUtil.GSON.fromJson(json, RVP_BaseDisplayPojo.class));
    }

    @Test void nativeSoundBindingsSurviveOldDisplaySettings() {
        var sounds = display("""
                {"sounds":{"fire":"example:shot","fire_far":"example:far",
                           "sight_fire":"example:scope","reload":"example:reload"},
                 "fire_sound":{"far_distance":20,"max_distance":300,"volume":2,"pitch":1.5}}
                """).getSoundEvents();
        assertEquals("example:shot", sounds.get("fire").getLocation().toString());
        assertEquals("example:scope", sounds.get("sight_fire").getLocation().toString());
        assertEquals("example:reload", sounds.get("reload").getLocation().toString());
    }

    @Test void farTrackAloneNeverProvidesNativeFire() {
        var sounds = display("""
                {"sounds":{"fire_far":"example:far"},"fire_sound":{"max_distance":200}}
                """).getSoundEvents();
        assertNull(sounds.get("fire"));
    }
}
