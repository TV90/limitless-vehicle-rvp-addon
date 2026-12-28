package org.ywzj.rvp.client.resource.vehicle;

import com.google.gson.annotations.SerializedName;
import org.ywzj.rvp.client.render.animation.runner.RVP_SwitchableRunnerFactory.RadarScanGate;
import org.ywzj.vehicle.client.resource.vehicle.TrackedVehicleDisplayPojo;

import java.util.List;
import java.util.Map;

public class RVP_TrackedVehicleDisplayPojo extends TrackedVehicleDisplayPojo {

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

    /** 以扫描动画引用为键的启转条件，默认为空。 */
    @SerializedName("radar_scan_gates")
    public Map<String, RadarScanGate> radarScanGates = Map.of();

    @SerializedName("lod_models")
    public List<RVP_LodModel.Pojo> lodModels = List.of();
}
