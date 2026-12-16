package org.ywzj.rvp.client.resource.vehicle;

import com.google.gson.annotations.SerializedName;
import org.ywzj.rvp.client.render.animation.runner.RVP_SwitchableRunnerFactory.RadarScanGate;
import org.ywzj.vehicle.client.resource.vehicle.VehicleDisplayPojo;

import java.util.List;
import java.util.Map;

public class RVP_BaseDisplayPojo extends VehicleDisplayPojo {

    /** 武器发射声音表现参数；音轨复用原生 sounds.fire 与 sounds.fire_far。 */
    @SerializedName("fire_sound")
    public org.ywzj.rvp.config.RVP_DisplayFireSound.Settings fireSound;

    @SerializedName("bedrock_backend")
    public String bedrockBackend = "vehicle";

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
}
