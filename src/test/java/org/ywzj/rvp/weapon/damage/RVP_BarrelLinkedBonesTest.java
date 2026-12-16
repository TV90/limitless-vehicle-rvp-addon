package org.ywzj.rvp.weapon.damage;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.vehicle.BoneBarrelConfig;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** 炮管部件旧写法（单骨）与 n 对一（barrel.linked_bones）解析和归一化回归。 */
class RVP_BarrelLinkedBonesTest {
    private static final ResourceLocation ID = new ResourceLocation("ywzj_vehicle", "test_barrel_config");

    private static JsonElement json(String text) {
        return JsonParser.parseString(text);
    }

    @Test void oldStyleSingleBarrelHasNoLinkedAlias() {
        var manager = new RVP_VehicleHitboxFactorManager();
        manager.applyFromJsonMap(Map.of(ID, json("""
            {"bone_modules":{"turret_barrel":{"modules":["barrel"],"barrel":{"threshold":200,"threshold_light":80}}},
             "hitbox_damage_factor":{"turret_barrel":0.4}}
            """)));
        assertEquals("turret_barrel", manager.resolveModuleBoneName(ID, "turret_barrel"));
        assertEquals("turret_barrel_2", manager.resolveModuleBoneName(ID, "turret_barrel_2"));
        assertTrue(manager.modulesForVehicleId(ID).containsKey("turret_barrel"));
        assertFalse(manager.modulesForVehicleId(ID).containsKey("turret_barrel_2"));
        BoneBarrelConfig cfg = BoneBarrelConfig.parse(json("{\"threshold\":200,\"threshold_light\":80}"));
        assertEquals(200f, cfg.threshold());
        assertEquals(80f, cfg.thresholdLight());
        assertTrue(cfg.linkedBones().isEmpty());
    }

    @Test void linkedBonesNormalizeIntoMainBarrelPart() {
        var manager = new RVP_VehicleHitboxFactorManager();
        manager.applyFromJsonMap(Map.of(ID, json("""
            {"bone_modules":{"turret_barrel":{"modules":["barrel"],
               "barrel":{"threshold":300,"linked_bones":[" turret_barrel_2 ","turret_barrel_2","","turret_barrel_3",7]}}}}
            """)));
        assertEquals("turret_barrel", manager.resolveModuleBoneName(ID, "turret_barrel"));
        assertEquals("turret_barrel", manager.resolveModuleBoneName(ID, "turret_barrel_2"));
        assertEquals("turret_barrel", manager.resolveModuleBoneName(ID, "turret_barrel_3"));
        assertEquals("other_bone", manager.resolveModuleBoneName(ID, "other_bone"));
        assertTrue(manager.modulesForVehicleId(ID).containsKey("turret_barrel"));
        assertFalse(manager.modulesForVehicleId(ID).containsKey("turret_barrel_2"));
        assertFalse(manager.modulesForVehicleId(ID).containsKey("turret_barrel_3"));
        BoneBarrelConfig cfg = BoneBarrelConfig.parse(json(
                "{\"linked_bones\":[\" turret_barrel_2 \",\"turret_barrel_2\",\"\",\"turret_barrel_3\",7]}"));
        assertEquals(List.of("turret_barrel_2", "turret_barrel_3"), cfg.linkedBones());
    }

    @Test void explicitBoneModuleEntryWinsOverLinkedAliasAndReloadClears() {
        var manager = new RVP_VehicleHitboxFactorManager();
        manager.applyFromJsonMap(Map.of(ID, json("""
            {"bone_modules":{
               "turret_barrel":{"modules":["barrel"],
                 "barrel":{"linked_bones":["turret_barrel","other_barrel","turret_barrel_2"]}},
               "other_barrel":{"modules":["barrel"],"barrel":{"threshold":150}}}}
            """)));
        assertEquals("turret_barrel", manager.resolveModuleBoneName(ID, "turret_barrel_2"));
        assertEquals("other_barrel", manager.resolveModuleBoneName(ID, "other_barrel"));
        assertTrue(manager.modulesForVehicleId(ID).containsKey("other_barrel"));
        manager.applyFromJsonMap(Map.of(ID, json("{}")));
        assertEquals("turret_barrel_2", manager.resolveModuleBoneName(ID, "turret_barrel_2"));
    }
}
