package org.ywzj.rvp.client.resource.vehicle;

import com.google.gson.annotations.SerializedName;
import org.ywzj.vehicle.client.resource.vehicle.FixedWingVehicleDisplayPojo;

import java.util.List;
import java.util.Map;

public class RVP_FixedWingVehicleDisplayPojo extends FixedWingVehicleDisplayPojo {

    /** 开启后只绘制 RVP 程序尾焰，缺省沿用原有加力模型。 */
    @SerializedName("rvp_procedural_afterburner")
    public boolean proceduralAfterburner;

    /** 无单位，默认关闭。为真时只显示喷口附近的热折射，优先于程序火焰和模型尾焰。 */
    @SerializedName("rvp_exhaust_heat_haze")
    public boolean exhaustHeatHaze;

    /**
     * 按 afterburner_offsets 顺序指定程序尾焰跟随的显示模型骨名。
     * 使用机体绑定姿态下的原坐标，骨骼矩阵同时带动根部与方向。
     * 列表缺省、条目留空或骨骼不存在时，该喷口沿用固定坐标和脚本角度。
     */
    @SerializedName("rvp_afterburner_bones")
    public List<String> afterburnerBones = List.of();

    /** 喷口局部高度与宽度之比，圆形为 1。 */
    @SerializedName("rvp_afterburner_height_ratio")
    public float afterburnerHeightRatio = 1f;

    /** 并列双座共用光轴，在本机观瞄中同时隐藏机体和外部挂载。 */
    @SerializedName("rvp_shared_aircraft_sight")
    public boolean sharedAircraftSight;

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

    @SerializedName("lod_models")
    public List<RVP_LodModel.Pojo> lodModels = List.of();
}
