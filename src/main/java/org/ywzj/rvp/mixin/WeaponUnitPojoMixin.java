package org.ywzj.rvp.mixin;

import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.ywzj.rvp.config.RVP_RearDepressionBlockConfig;
import org.ywzj.rvp.config.RVP_SightFireDisguiseConfig;
import org.ywzj.rvp.config.RVP_ThermalImagerType;
import org.ywzj.rvp.ext.WeaponUnitPojoExt;
import org.ywzj.vehicle.custom.part.data.WeaponUnitPojo;

import java.util.List;

@Mixin(value = WeaponUnitPojo.class, remap = false)
public class WeaponUnitPojoMixin implements WeaponUnitPojoExt {
    /** 武器站RVP火控模式；默认空字符串表示完全使用本体火控。 */
    @SerializedName("rvp_fire_control_mode")
    @Unique
    private String ywzj_rvp$fireControlMode = "";

    @SerializedName("rvp_laser_rangefinder")
    @Unique
    private boolean ywzj_rvp$laserRangefinder;

    @SerializedName("rvp_coincidence_rangefinder")
    @Unique
    private boolean ywzj_rvp$coincidenceRangefinder;

    @SerializedName("rvp_operator_view_follow_pitch")
    @Unique
    private boolean ywzj_rvp$operatorViewFollowPitch;

    /** CRT 准星的线框样式，省略时使用现有准星。 */
    @SerializedName("rvp_scope_reticle")
    @Unique
    private String ywzj_rvp$scopeReticle;

    /** 预瞄圈火控三态开放子集（rvp_fire_control_modes）；未配置为 null = 三种全有。
     *  <p>用 List 引用类型：Gson 反序列化 pojo 走 Unsafe 分配，"未配置"落 null，由 getter 兜底。 */
    @SerializedName("rvp_fire_control_modes")
    @Unique
    private List<String> ywzj_rvp$fireControlModes;

    /** 现有 {@code rvp_rf} 模式离轴角，单位为度，仅在RF软火控生效。
     *  <p>用 Float 而非 float：Gson 反序列化 pojo 走 Unsafe 分配，字段初始化器不执行，
     *  原始类型"未配置"会落 0 而非注释声称的 10；null 可穿透分配，由 getter 兜底默认。 */
    @SerializedName("rvp_rf_off_axis_deg")
    @Unique
    private Float ywzj_rvp$rfOffAxisDeg;

    /** 通用弹道提前量模式离轴角，单位为度，仅在 {@code rvp_ballistic_lead} 生效。
     *  <p>Float 兜底理由同上；显式配置 0 仍保留"退回目标中心跟踪"语义。 */
    @SerializedName("rvp_fire_control_off_axis_deg")
    @Unique
    private Float ywzj_rvp$fireControlOffAxisDeg;

    /** 是否关闭该武器站的CRT后处理效果；默认false。 */
    @SerializedName("rvp_disable_crt_effect")
    @Unique
    private boolean ywzj_rvp$disableCrtEffect;

    /** 开镜相机挂点跟随炮管俯仰（crt_ui_operator 语法糖展开的目标开关）；默认false。
     *  <p>用原始类型 boolean：Gson 反序列化 pojo 走 Unsafe 分配，字段初始化器不执行，
     *  原始类型"未配置"落 false，正好是默认关闭语义（不影响未配置的存量载具）。 */
    @SerializedName("rvp_optical_sight_follow_pitch")
    @Unique
    private boolean ywzj_rvp$opticalSightFollowPitch;

    /** 布尔开关，默认 false。仅同座副武器有独立耳轴且挂在方位骨下时启用。 */
    @SerializedName("rvp_follow_parent_pitch")
    @Unique
    private boolean ywzj_rvp$followParentPitch;

    /** 仅跟随父部件姿态的部件ID列表；默认空列表。 */
    @SerializedName("rvp_follow_parent_only_part_unit_ids")
    @Unique
    private List<String> ywzj_rvp$followParentOnlyPartUnitIds = List.of();

    /** 用于补充炮闩的结构骨骼名称列表；默认空列表。 */
    @SerializedName("rvp_structure_bolt_bones")
    @Unique
    private List<String> ywzj_rvp$structureBoltBones = List.of();

    /** 观瞄基准枢轴，单位为模型像素；未配置时为null并回退武器站自身枢轴。 */
    @SerializedName("rvp_optical_sight_pivot")
    @Unique
    private Vec3 ywzj_rvp$opticalSightPivot;

    /** 开镜视点绕渲染模型观瞄枢轴随武器站偏航；默认 false，有观瞄枢轴和视点偏移时生效。 */
    @SerializedName("rvp_optical_sight_pivot_follow_yaw")
    @Unique
    private boolean ywzj_rvp$opticalSightPivotFollowsYaw;

    /** 观瞄视角射弹原点分离配置（null = 未配置 = 功能关闭）。 */
    @SerializedName("rvp_sight_fire_disguise")
    @Unique
    private RVP_SightFireDisguiseConfig ywzj_rvp$sightFireDisguise;

    /** 车尾分段无俯角配置（null = 未配置 = 功能关闭）。 */
    @SerializedName("rvp_rear_depression_block")
    @Unique
    private RVP_RearDepressionBlockConfig ywzj_rvp$rearDepressionBlock;

    /** 夜视仪选配（与本体 with_thermal_imager 同层级写法）；默认 false。
     *  <p>主键沿用本体风格不加 rvp_ 前缀；alternate 兼容带前缀写法，避免和本体将来撞名。
     *  <p>用原始类型 boolean：Gson Unsafe 分配下未配置落 false，正好是默认关闭语义。 */
    @SerializedName(value = "with_night_vision", alternate = {"rvp_with_night_vision"})
    @Unique
    private boolean ywzj_rvp$withNightVision;

    /** 观瞄热像配置，数组写法 [清晰度, 颜色a, all]；启用热像时生效，默认 [high, white_hot]。 */
    @SerializedName("thermal_imager_type")
    @JsonAdapter(RVP_ThermalImagerType.Adapter.class)
    @Unique
    private RVP_ThermalImagerType ywzj_rvp$thermalImagerType;

    /** 焦点锁定吸附载具半径，单位为格；0/未配置=关闭。
     *  <p>用 Float 而非 float：Unsafe 分配下未配置落 null，由 getter 兜底 0（关闭）。 */
    @SerializedName("rvp_focus_lock_snap_radius")
    @Unique
    private Float ywzj_rvp$focusLockSnapRadius;

    @Override
    public boolean ywzj_rvp$usesLaserRangefinder() {
        return ywzj_rvp$laserRangefinder;
    }

    @Override
    public boolean ywzj_rvp$operatorViewFollowPitch() {
        return ywzj_rvp$operatorViewFollowPitch;
    }

    @Override
    public boolean ywzj_rvp$usesCoincidenceRangefinder() {
        return ywzj_rvp$coincidenceRangefinder;
    }

    @Override
    public String ywzj_rvp$getScopeReticle() {
        return ywzj_rvp$scopeReticle;
    }

    @Override
    public String ywzj_rvp$getFireControlMode() {
        // Gson Unsafe 分配下 String 字段"未配置"实际为 null，兜底空串（= 完全使用本体火控）
        return ywzj_rvp$fireControlMode == null ? "" : ywzj_rvp$fireControlMode;
    }

    @Override
    public List<String> ywzj_rvp$getFireControlModes() {
        // Gson Unsafe 分配下引用类型"未配置"为 null；原样透传 null 表示三种全有，掩码归一由消费端负责
        return ywzj_rvp$fireControlModes;
    }

    @Override
    public float ywzj_rvp$getRfOffAxisDeg() {
        return ywzj_rvp$rfOffAxisDeg == null ? 10.0f : ywzj_rvp$rfOffAxisDeg;
    }

    @Override
    public float ywzj_rvp$getFireControlOffAxisDeg() {
        return ywzj_rvp$fireControlOffAxisDeg == null ? 10.0f : ywzj_rvp$fireControlOffAxisDeg;
    }

    @Override
    public boolean ywzj_rvp$disableCrtEffect() {
        return ywzj_rvp$disableCrtEffect;
    }

    @Override
    public boolean ywzj_rvp$opticalSightFollowPitch() {
        return ywzj_rvp$opticalSightFollowPitch;
    }

    @Override
    public boolean ywzj_rvp$followParentPitch() {
        return ywzj_rvp$followParentPitch;
    }

    @Override
    public List<String> ywzj_rvp$getFollowParentOnlyPartUnitIds() {
        return ywzj_rvp$followParentOnlyPartUnitIds;
    }

    @Override
    public List<String> ywzj_rvp$getStructureBoltBones() {
        return ywzj_rvp$structureBoltBones;
    }

    @Override
    public Vec3 ywzj_rvp$getOpticalSightPivot() {
        return ywzj_rvp$opticalSightPivot;
    }

    @Override
    public boolean ywzj_rvp$opticalSightPivotFollowsYaw() {
        return ywzj_rvp$opticalSightPivotFollowsYaw;
    }

    @Override
    public RVP_SightFireDisguiseConfig ywzj_rvp$getSightFireDisguise() {
        return ywzj_rvp$sightFireDisguise;
    }

    @Override
    public RVP_RearDepressionBlockConfig ywzj_rvp$getRearDepressionBlock() {
        return ywzj_rvp$rearDepressionBlock;
    }

    @Override
    public boolean ywzj_rvp$withNightVision() {
        return ywzj_rvp$withNightVision;
    }

    @Override
    public RVP_ThermalImagerType ywzj_rvp$getThermalImagerType() {
        return ywzj_rvp$thermalImagerType == null ? RVP_ThermalImagerType.DEFAULT : ywzj_rvp$thermalImagerType;
    }

    @Override
    public float ywzj_rvp$getFocusLockSnapRadius() {
        return ywzj_rvp$focusLockSnapRadius == null ? 0.0f : ywzj_rvp$focusLockSnapRadius;
    }
}
