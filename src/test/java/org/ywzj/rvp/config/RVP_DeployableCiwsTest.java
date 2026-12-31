package org.ywzj.rvp.config;

import com.google.gson.JsonParser;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.uav.RVP_DeployableCiws;
import static org.junit.jupiter.api.Assertions.*;

/** 检查改装选项、近防启用边界与点射窗口。 */
class RVP_DeployableCiwsTest {
    @Test void optInAndIndependentTiming() {
        var option = JsonParser.parseString("{'auto_ciws':{}}").getAsJsonObject();
        assertNull(RVP_DeployableCiwsConfig.parse(option));
        var data = option.getAsJsonObject("auto_ciws");
        data.addProperty("enabled", true);
        var config = RVP_DeployableCiwsConfig.parse(option);
        assertEquals(config, RVP_DeployableCiwsConfig.load(config.save()));
        assertTrue(config.contains(-384, 0));
        assertFalse(config.contains(-384, 0.01));
        var window = new RVP_DeployableCiws.BurstWindow();
        var id = UUID.randomUUID();
        for (int i = 0; i < 127; ++i) {
            assertEquals(i % 60 < 20, window.trigger(i, id, config));
            assertFalse(window.trigger(i, UUID.randomUUID(), config));
        }
        data.addProperty("burst_ticks", 2);
        data.addProperty("cooldown_ticks", 3);
        config = RVP_DeployableCiwsConfig.parse(option);
        window = new RVP_DeployableCiws.BurstWindow();
        for (int i = 0; i < 17; ++i) assertEquals(i % 5 < 2, window.trigger(i, id, config));
        data.addProperty("radius", -1);
        assertNull(RVP_DeployableCiwsConfig.parse(option));
    }

    @Test void emptyChoiceIsExplicitAndRetainsParentLimit() {
        var parent = JsonParser.parseString("{'deployable_uav_enabled':true,'deployable_uav_default_option':'none',"
                + "'deployable_uav_max_deployments':1,'deployable_uav_options':[{'id':'test_guard','vehicle_id':'rvp:test_guard'}]}")
                .getAsJsonObject();
        var old = RVP_DeployableUavOptionsParser.parse(parent);
        assertEquals(1, old.options().size());
        assertEquals("test_guard", old.defaultOptionId());
        assertNull(old.options().get(0).effectiveConfig().autoCiws());
        parent.addProperty("deployable_uav_allow_none", true);
        var options = RVP_DeployableUavOptionsParser.parse(parent);
        assertEquals("none", options.defaultOptionId());
        assertEquals(2, options.options().size());
        var empty = options.options().get(1).effectiveConfig();
        assertFalse(empty.isConfigured());
        assertEquals(1, empty.maxDeployments());
        parent.addProperty("deployable_uav_enabled", false);
        assertTrue(RVP_DeployableUavOptionsParser.parse(parent).options().isEmpty());
    }
}
