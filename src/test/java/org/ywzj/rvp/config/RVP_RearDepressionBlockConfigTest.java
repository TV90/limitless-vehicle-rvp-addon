package org.ywzj.rvp.config;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_RearDepressionBlockConfigTest {
    @Test
    void rearDefaultAndCameraCompensation() {
        var sector = new RVP_RearDepressionBlockConfig();
        // 旧配置保持车尾水平和原有观瞄补偿。
        assertEquals(0f, sector.pitchLimit(-180, 10, 14));
        assertEquals(7f, sector.pitchLimit(148, 10, 14));
        assertEquals(14f, sector.pitchLimit(144, 10, 14));
        assertEquals(-5f, sector.pitchLimit(152, -5, 4));
    }

    @Test
    void offsetSectorAcrossSeam() {
        var sector = new Gson().fromJson("""
                {"center_yaw_deg":171,"half_angle_deg":42,"blend_deg":4,"min_elevation_deg":20}
                """, RVP_RearDepressionBlockConfig.class);
        // 两个原边界仍有完整俯角，正前方接缝和跨圈不变。
        for (int y = -143; y <= 125; y++) assertEquals(12f, sector.pitchLimit(y, 12, 12));
        for (int y : new int[]{127, -145}) assertEquals(-4f, sector.pitchLimit(y, 12, 12));
        for (int y = 129; y <= 213; y++) {
            assertEquals(-20f, sector.pitchLimit(y, 12, 12));
            assertEquals(-20f, sector.pitchLimit(y - 360, 12, 16));
        }
    }
}
