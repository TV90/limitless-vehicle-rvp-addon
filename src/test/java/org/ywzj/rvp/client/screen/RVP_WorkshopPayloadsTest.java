package org.ywzj.rvp.client.screen;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RVP_WorkshopPayloadsTest {
    @Test
    void absentRulesKeepWorkshopUnchanged() {
        assertTrue(RVP_WorkshopPayloads.parse(new JsonObject()).isEmpty());
    }

    @Test
    void usesWeaponDisplayAtOriginalSizeAndTurnsNoseUp() {
        var doc = JsonParser.parseString("""
                {"workshop_payloads":[{"weapon":"sample:round"}]}
                """).getAsJsonObject();
        var id = ResourceLocation.tryParse("sample:round");
        var rule = RVP_WorkshopPayloads.parse(doc).get(id);
        assertEquals(id, rule.display());
        assertTrue(rule.autoRotate());
        assertEquals(1f, rule.scale());
        assertTrue(new Vector3f(0, 0, 1).rotate(rule.upright()).distance(0, 1, 0) < 1e-5f);
    }

    @Test
    void correctsLocalAxisAndIsolatesMalformedRows() {
        var doc = JsonParser.parseString("""
                {"workshop_payloads":[
                  {"weapon":"sample:bad","scale":0},
                  {"weapon":"sample:short","rotation":[1,2]},
                  {"weapon":"sample:valid","display":"sample:body","scale":0.75,
                   "rotation":[0,-90,0],"auto_rotate":false}
                ]}
                """).getAsJsonObject();
        var rules = RVP_WorkshopPayloads.parse(doc);
        assertEquals(1, rules.size());
        var rule = rules.get(ResourceLocation.tryParse("sample:valid"));
        assertEquals("sample:body", rule.display().toString());
        assertFalse(rule.autoRotate());
        assertEquals(.75f, rule.scale());
        assertTrue(new Vector3f(1, 0, 0).rotate(rule.upright()).distance(0, 1, 0) < 1e-5f);
    }

    @Test
    void bothAttachmentsResolveTheirOriginalModels() throws Exception {
        Path assets = Path.of("limitless_vehicle/rvp_sponsor-1.0.1/assets/rvp_sponsor");
        var doc = JsonParser.parseString(Files.readString(assets.resolve("display/vehicle/phl191.json"))).getAsJsonObject();
        var rules = RVP_WorkshopPayloads.parse(doc);
        assertEquals(2, rules.size());
        var models = Map.of(
                "rvp_sponsor:phl191_fire_dragon_280_370mm", "entity/phl191_370",
                "rvp_sponsor:phl191_fire_dragon_480_750mm", "entity/phl191_750");
        for (var entry : models.entrySet()) {
            var id = ResourceLocation.tryParse(entry.getKey());
            var rule = rules.get(id);
            assertEquals(id, rule.display());
            String file = "display/weapon/" + id.getPath() + ".json";
            var display = JsonParser.parseString(Files.readString(assets.resolve(file))).getAsJsonObject();
            String expected = entry.getValue();
            assertEquals("rvp_sponsor:" + expected, display.get("model").getAsString());
            assertTrue(Files.isRegularFile(assets.resolve("models/bedrock/" + expected + ".json")));
            assertEquals("rvp_sponsor:textures/" + expected + ".png", display.get("texture").getAsString());
            assertTrue(Files.isRegularFile(assets.resolve("textures/" + expected + ".png")));
        }
    }
}
