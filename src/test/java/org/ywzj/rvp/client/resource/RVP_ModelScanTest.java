package org.ywzj.rvp.client.resource;

import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_ModelScanTest {
    // 合成显示定义，覆盖本地包、跨包共享和资源覆盖，不依赖实际车型。
    private static final String SOURCE = "ywzj_vehicle_resources_rvp";
    private static final String VEHICLE = """
            {"type":"ywzj_rvp:fixed_wing_vehicle","bedrock_backend":"rvp","model":"rvp:entity/demo"}
            """;
    private static final ResourceLocation DISPLAY = ResourceLocation.tryParse("rvp:display/vehicle/demo.json");
    private static final ResourceLocation MODEL = ResourceLocation.tryParse("rvp:entity/demo");

    @Test void onlyKnownBackendAndResourceOwnerCanDefer() {
        var scan = new RVP_ModelScan();
        scan.index(DISPLAY, SOURCE, JsonParser.parseString(VEHICLE).getAsJsonObject());
        assertTrue(scan.canDefer(MODEL, SOURCE));
        assertFalse(scan.canDefer(MODEL, "file/custom.zip"));
        assertFalse(scan.canDefer(ResourceLocation.tryParse("rvp:entity/unknown"), SOURCE));
        assertFalse(scan.canDefer(ResourceLocation.tryParse("rvp_custom:entity/weapon_mount/demo"), "rvp_custom"));
        for (String definition : new String[]{VEHICLE.replace("fixed_wing_vehicle", "unknown"),
                VEHICLE.replace("\"rvp\"", "\"vehicle\""), VEHICLE.replace("\"bedrock_backend\":\"rvp\",", "")}) {
            var other = new RVP_ModelScan();
            other.index(DISPLAY, SOURCE, JsonParser.parseString(definition).getAsJsonObject());
            assertFalse(other.canDefer(MODEL, SOURCE));
        }
        var override = new RVP_ModelScan();
        override.index(DISPLAY, "file/custom.zip", JsonParser.parseString(VEHICLE).getAsJsonObject());
        assertFalse(override.canDefer(MODEL, SOURCE));
    }

    @Test void sharedReferencesAlwaysHavePriorityRegardlessOfLoadOrder() {
        for (String key : new String[]{"model", "cabin_model", "afterburner_model"}) {
            var scan = new RVP_ModelScan();
            var weapon = ResourceLocation.tryParse("other:display/weapon/test.json");
            scan.index(weapon, "other", JsonParser.parseString("{\""+key+"\":\"rvp:entity/demo\"}").getAsJsonObject());
            scan.index(DISPLAY, SOURCE, JsonParser.parseString(VEHICLE).getAsJsonObject());
            assertFalse(scan.canDefer(MODEL, SOURCE));
        }
        var scan = new RVP_ModelScan();
        scan.index(DISPLAY, SOURCE, JsonParser.parseString(VEHICLE).getAsJsonObject());
        var mount = ResourceLocation.tryParse("rvp:entity/weapon_mount/test");
        assertTrue(scan.canDefer(mount, SOURCE));
        scan.index(DISPLAY, SOURCE, JsonParser.parseString("""
                {"track_config":{"model":"rvp:entity/demo"},"lod_models":[{"model_air":"rvp:entity/weapon_mount/test"}]}
                """).getAsJsonObject());
        assertFalse(scan.canDefer(MODEL, SOURCE));
        assertFalse(scan.canDefer(mount, SOURCE));
    }
}
