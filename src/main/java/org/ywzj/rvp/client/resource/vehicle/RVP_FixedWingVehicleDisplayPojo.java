package org.ywzj.rvp.client.resource.vehicle;

import com.google.gson.annotations.SerializedName;
import org.ywzj.vehicle.client.resource.vehicle.FixedWingVehicleDisplayPojo;

import java.util.List;

public class RVP_FixedWingVehicleDisplayPojo extends FixedWingVehicleDisplayPojo {

    /** 开启后只绘制 RVP 程序尾焰，缺省沿用原有加力模型。 */
    @SerializedName("rvp_procedural_afterburner")
    public boolean proceduralAfterburner;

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
