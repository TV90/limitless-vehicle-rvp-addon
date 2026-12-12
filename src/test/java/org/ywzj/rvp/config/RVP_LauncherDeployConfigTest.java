package org.ywzj.rvp.config;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 只检查视觉与结构盒共用的角度曲线，不需要启动游戏。 */
class RVP_LauncherDeployConfigTest {
    private static RVP_LauncherDeployConfig parse(String follow, int end) {
        String entry = "{\"part_unit_id\":\"toggle\",\"stowed_pitch\":0,\"deployed_pitch\":" + end
                + (follow == null ? "" : ",\"obb_yaw_follow\":" + follow) + "}";
        // 走正式的载具 JSON 解析入口，同时覆盖数组形式。
        return RVP_LauncherDeployConfig.parseList(JsonParser.parseString(
                "{\"rvp_launcher_deploy\":[" + entry + "]}").getAsJsonObject()).get(0);
    }

    @Test
    void defaultAndInvalidRangesLeaveParentUntouched() {
        assertNull(parse(null, -45).obbYawFollow());
        for (String invalid : new String[]{"true", "{}", "{\"part_unit_id\":\"a\",\"start_pitch\":[],\"end_pitch\":0}",
                range(0, 0), range(-44, -25), range(-10, -60), range(5, -15)}) {
            assertNull(parse(invalid, -45).obbYawFollow());
        }
        assertNull(parse(range(0, -30), 0).obbYawFollow());
    }

    private static String range(int start, int end) {
        return "{\"part_unit_id\":\"turn\",\"start_pitch\":" + start + ",\"end_pitch\":" + end + "}";
    }

    @Test
    void stowAndDeployUseSamePoseAtEachPitch() {
        var curve = parse(range(-25, -44), -45).obbYawFollow();
        assertNotNull(curve);
        assertEquals("turn", curve.partUnitId());
        assertEquals(0f, curve.yawAt(0, 132), .0001f);
        assertEquals(0f, curve.yawAt(-25, -132), .0001f);
        assertEquals(15.625f, curve.yawAt(-29.75f, 100), .0001f);
        assertEquals(-45f, curve.yawAt(-34.5f, 270), .0001f);
        assertEquals(-90f, curve.yawAt(-44, -90), .0001f);
        assertEquals(120f, curve.yawAt(-45, 480), .0001f);
        var positive = parse(range(25, 44), 45).obbYawFollow();
        for (int i = 45; i >= 0; i--) {
            assertEquals(positive.yawAt(i, -76), curve.yawAt(-i, -76), .0001f);
        }
    }
}
