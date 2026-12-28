package org.ywzj.rvp.client.resource.vehicle;

import com.google.gson.annotations.SerializedName;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.client.render.animation.runner.RVP_SwitchableRunnerFactory.RadarScanGate;
import org.ywzj.vehicle.client.resource.vehicle.AmmoDisplay;
import org.ywzj.vehicle.client.resource.vehicle.VehicleDisplayPojo;

import java.util.List;
import java.util.Map;

public class RVP_BaseDisplayPojo extends VehicleDisplayPojo {

    /** 武器发射声音表现参数；音轨复用原生 sounds.fire 与 sounds.fire_far。 */
    @SerializedName("fire_sound")
    public org.ywzj.rvp.config.RVP_DisplayFireSound.Settings fireSound;

    @SerializedName("bedrock_backend")
    public String bedrockBackend = "vehicle";

    /** 仅 RVP 主体生效。骨名映射到完整 PNG 资源名，子骨就近继承，缺省为空并沿用整车贴图。 */
    @SerializedName("rvp_bone_textures")
    public Map<String, String> boneTextures = Map.of();

    @SerializedName("no_cull_bones")
    public List<String> noCullBones = List.of();

    @SerializedName("state_hidden_bones")
    public List<RVP_StateHiddenBone.Pojo> stateHiddenBones = List.of();

    @SerializedName("distance_hidden_bones")
    public List<RVP_DistanceHiddenBone.Pojo> distanceHiddenBones = List.of();

    /** 供轮式载具使用，以扫描动画引用为键的启转条件，默认为空。 */
    @SerializedName("radar_scan_gates")
    public Map<String, RadarScanGate> radarScanGates = Map.of();

    @SerializedName("lod_models")
    public List<RVP_LodModel.Pojo> lodModels = List.of();

    /** 弹药/武器光源开关，对应本体 AmmoDisplayPojo；默认开启。 */
    @SerializedName("has_light")
    public boolean hasLight = true;

    /** 光源颜色，默认沿用本体 AmmoDisplay 默认颜色。 */
    @SerializedName("light_color")
    public Vec3 lightColor = AmmoDisplay.DEFAULT_LIGHT.color();

    /** 光源半径，null 时由本体按口径计算。 */
    @SerializedName("light_radius")
    public Float lightRadius;

    /** 光源强度，默认沿用本体 AmmoDisplay 默认强度。 */
    @SerializedName("light_intensity")
    public float lightIntensity = AmmoDisplay.DEFAULT_LIGHT.intensity();
}
