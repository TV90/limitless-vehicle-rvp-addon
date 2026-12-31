package org.ywzj.rvp.server.warn;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.network.S2CMissileTrackAlert;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_MissileWarnServiceTest {
    @Test
    void armNeverReportsTrackingAndArhReportsOnlyWithActiveTracking() {
        // 调用服务端实际发包前的类型判断，覆盖被动跟踪和主动雷达捕获两种状态。
        assertEquals(0, RVP_MissileWarnService.trackingAlertType(RVP_EnumGuidanceType.ARM, false, false));
        assertEquals(0, RVP_MissileWarnService.trackingAlertType(RVP_EnumGuidanceType.ARM, true, false));
        assertEquals(0, RVP_MissileWarnService.trackingAlertType(RVP_EnumGuidanceType.ARH, false, false));
        assertEquals(S2CMissileTrackAlert.TYPE_ARH,
                RVP_MissileWarnService.trackingAlertType(RVP_EnumGuidanceType.ARH, true, false));
    }

    @Test
    void interruptedTrackingDoesNotRefreshWarningsEvenWithRetainedTarget() {
        for (var type : List.of(RVP_EnumGuidanceType.IR, RVP_EnumGuidanceType.AIR,
                RVP_EnumGuidanceType.ARH, RVP_EnumGuidanceType.HITL_TV)) {
            assertTrue(RVP_MissileWarnService.trackingAlertType(type, true, false) != 0, type.name());
            assertEquals(0, RVP_MissileWarnService.trackingAlertType(type, true, true), type.name());
        }
        assertEquals(0, RVP_MissileWarnService.trackingAlertType(RVP_EnumGuidanceType.AIR, false, false));
    }

    @Test
    void activeRadarWarningNamesTheCorrectGuidanceInBothLanguages() throws Exception {
        assertArhTranslation("zh_cn", "主动雷达弹来袭");
        assertArhTranslation("en_us", "active radar missile inbound");
    }

    private static void assertArhTranslation(String language, String text) throws Exception {
        try (var stream = RVP_MissileWarnServiceTest.class.getResourceAsStream(
                "/assets/ywzj_rvp/lang/" + language + ".json")) {
            assertNotNull(stream, language);
            var translated = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            for (String key : List.of("arh", "arh_ecm", "arh_none")) {
                String warning = translated.get("rvp.lock_warning." + key).getAsString();
                assertTrue(warning.toLowerCase(Locale.ROOT).contains(text), warning);
            }
        }
    }
}
