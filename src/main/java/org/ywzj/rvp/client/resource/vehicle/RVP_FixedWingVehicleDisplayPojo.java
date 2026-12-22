package org.ywzj.rvp.client.resource.vehicle;

import com.google.gson.annotations.SerializedName;
import org.ywzj.vehicle.client.resource.vehicle.FixedWingVehicleDisplayPojo;

import java.util.List;

public class RVP_FixedWingVehicleDisplayPojo extends FixedWingVehicleDisplayPojo {

    /** 开启后只绘制 RVP 程序尾焰，缺省沿用原有加力模型。 */
    @SerializedName("rvp_procedural_afterburner")
    public boolean proceduralAfterburner;

    /** 喷口局部高度与宽度之比，圆形为 1。 */
    @SerializedName("rvp_afterburner_height_ratio")
    public float afterburnerHeightRatio = 1f;

    /** 并列双座共用光轴，在本机观瞄中同时隐藏机体和外部挂载。 */
    @SerializedName("rvp_shared_aircraft_sight")
    public boolean sharedAircraftSight;

    @SerializedName("bedrock_backend")
    public String bedrockBackend = "vehicle";

    @SerializedName("no_cull_bones")
    public List<String> noCullBones = List.of();

    @SerializedName("state_hidden_bones")
    public List<RVP_StateHiddenBone.Pojo> stateHiddenBones = List.of();

    @SerializedName("distance_hidden_bones")
    public List<RVP_DistanceHiddenBone.Pojo> distanceHiddenBones = List.of();

    @SerializedName("lod_models")
    public List<RVP_LodModel.Pojo> lodModels = List.of();
}
