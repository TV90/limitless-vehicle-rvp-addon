package org.ywzj.rvp.ecm;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.vehicle.BoneEcmActiveConfig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证主动 ECM 干扰部署式车载无人机的默认配置与客户端本地倒计时。 */
class RVP_UavJamManagerTest {

    @Test
    void defaultsAreFiveSecondsAndTwentyBlockSphere() {
        BoneEcmActiveConfig defaults = BoneEcmActiveConfig.parse(new JsonObject());
        assertEquals(100, defaults.uavJamDurationTicks());
        assertEquals(20.0, defaults.uavJamRadius());
    }

    @Test
    void parsesAndClampsUavJamFields() {
        JsonObject custom = new JsonObject();
        custom.addProperty("uav_jam_duration_ticks", 40);
        custom.addProperty("uav_jam_radius", 12.5);
        BoneEcmActiveConfig parsed = BoneEcmActiveConfig.parse(custom);
        assertEquals(40, parsed.uavJamDurationTicks());
        assertEquals(12.5, parsed.uavJamRadius());

        JsonObject negative = new JsonObject();
        negative.addProperty("uav_jam_duration_ticks", -5);
        negative.addProperty("uav_jam_radius", -2.0);
        BoneEcmActiveConfig clamped = BoneEcmActiveConfig.parse(negative);
        assertEquals(0, clamped.uavJamDurationTicks());
        assertEquals(0.0, clamped.uavJamRadius());
    }

    @Test
    void clientJamCountdownAlwaysExpiresWithoutWorldClock() {
        RVP_UavJamManager.clearClientState();
        RVP_UavJamManager.applyClientSync(42, 3);
        assertTrue(RVP_UavJamManager.isClientJammed(42));
        RVP_UavJamManager.tickClient();
        RVP_UavJamManager.tickClient();
        assertTrue(RVP_UavJamManager.isClientJammed(42));
        RVP_UavJamManager.tickClient();
        assertFalse(RVP_UavJamManager.isClientJammed(42));
        RVP_UavJamManager.applyClientSync(42, 0);
        assertFalse(RVP_UavJamManager.isClientJammed(42));
    }
}
