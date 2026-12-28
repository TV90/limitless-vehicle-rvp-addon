package org.ywzj.rvp.client.resource.vehicle;

import com.google.gson.Gson;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class RVP_BoneTexturesTest {
    @Test void inheritedAndNestedTexturesUseActualChunkAttachment() {
        var model = new RVP_BakedMeshPassTest.RecordingModel();
        var main = ResourceLocation.tryParse("rvp:textures/entity/j16.png");
        var pod = ResourceLocation.tryParse("rvp:textures/entity/j16d_ew.png");
        var tip = ResourceLocation.tryParse("rvp:textures/entity/tip.png");
        var rules = RVP_BoneTextures.parse(Map.of("b1", pod.toString(), "absent", tip.toString()));
        var bindings = new RVP_BoneTextures(model, rules);
        bindings.setNoCull(model, Set.of("b1"));
        var nested = new RVP_BoneTextures(model, Map.of("b1", pod, "b2", tip));
        for (var chunk : model.chunks()) {
            int i = chunk.attachBoneIndex();
            assertEquals(i > 0 ? pod : main, bindings.resolve(chunk, main));
            assertEquals(i > 0, bindings.noCull(chunk));
            assertEquals(i == 2 ? tip : i == 1 ? pod : main, nested.resolve(chunk, main));
        }
    }

    @Test void readsDisplayKeyAndIgnoresInvalidPaths() {
        assertTrue(RVP_BoneTextures.parse(null).isEmpty());
        assertTrue(RVP_BoneTextures.parse(Map.of("b1", "BAD path.png", "b2", "a.jpg")).isEmpty());
        var pojo = new Gson().fromJson("""
                {"rvp_bone_textures":{"ew":"rvp:textures/entity/j16d_ew.png"}}
                """, RVP_FixedWingVehicleDisplayPojo.class);
        assertEquals("rvp:textures/entity/j16d_ew.png", RVP_BoneTextures.read(pojo).get("ew").toString());
        assertTrue(RVP_BoneTextures.read(new RVP_FixedWingVehicleDisplayPojo()).isEmpty());
    }
}
