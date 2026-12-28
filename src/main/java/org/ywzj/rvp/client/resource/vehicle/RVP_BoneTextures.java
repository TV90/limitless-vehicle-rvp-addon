package org.ywzj.rvp.client.resource.vehicle;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedBedrockModel;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedGeometryChunk;
import net.minecraft.resources.ResourceLocation;
import org.ywzj.vehicle.client.resource.vehicle.VehicleDisplayPojo;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** 普通骨的材质索引。只在模型装载或换骨架时解析，不接管动画、隐藏和特殊骨。 */
final class RVP_BoneTextures {
    private final Map<String, ResourceLocation> rules;
    private final ResourceLocation[] textures;
    private final boolean[] doubleSided;

    static Map<String, ResourceLocation> read(VehicleDisplayPojo pojo) {
        if (pojo instanceof RVP_FixedWingVehicleDisplayPojo wing) return parse(wing.boneTextures);
        if (pojo instanceof RVP_TrackedVehicleDisplayPojo track) return parse(track.boneTextures);
        if (pojo instanceof RVP_BaseDisplayPojo base) return parse(base.boneTextures);
        return Map.of();
    }

    static Map<String, ResourceLocation> parse(Map<String, String> values) {
        if (values == null || values.isEmpty()) return Map.of();
        Map<String, ResourceLocation> result = new HashMap<>();
        values.forEach((bone, path) -> {
            if (bone == null || bone.isBlank() || path == null || path.isBlank()) return;
            ResourceLocation id = ResourceLocation.tryParse(path.trim());
            if (id != null && id.getPath().endsWith(".png")) result.put(bone.trim(), id);
        });
        return Map.copyOf(result);
    }

    RVP_BoneTextures(BakedBedrockModel model, Map<String, ResourceLocation> rules) {
        this.rules = rules;
        var bones = model.bones();
        textures = new ResourceLocation[bones.length];
        doubleSided = new boolean[bones.length];
        rules.forEach((name, id) -> {
            int i = model.getIndex(name);
            if (i >= 0) textures[i] = id;
        });
        for (var bone : bones) {
            int i = bone.index();
            for (int p = bone.parentIndex(); p >= 0 && textures[i] == null; p = bones[p].parentIndex()) {
                textures[i] = textures[p];
            }
        }
    }

    Map<String, ResourceLocation> rules() { return rules; }

    /** 双面子树按每个块自身材质提交，防止父骨补画时把子骨刷成父骨颜色。 */
    void setNoCull(BakedBedrockModel model, Set<String> names) {
        var bones = model.bones();
        java.util.Arrays.fill(doubleSided, false);
        for (String name : names) {
            int i = model.getIndex(name);
            if (i >= 0) doubleSided[i] = true;
        }
        for (var bone : bones) {
            int i = bone.index();
            for (int p = bone.parentIndex(); p >= 0 && !doubleSided[i]; p = bones[p].parentIndex()) {
                doubleSided[i] = doubleSided[p];
            }
        }
    }

    boolean noCull(BakedGeometryChunk chunk) {
        return !chunk.isRootAttached() && doubleSided[chunk.attachBoneIndex()];
    }

    ResourceLocation resolve(BakedGeometryChunk chunk, ResourceLocation fallback) {
        if (chunk.isRootAttached()) return fallback;
        var override = textures[chunk.attachBoneIndex()];
        return override == null ? fallback : override;
    }
}
