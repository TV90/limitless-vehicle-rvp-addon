package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;

import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 主制导与可选末段配置。JSON 键 {@code guidance_data}。
 *
 * <p>主制导参数直接写在本对象中，可选末段参数写在 {@code terminal_guidance}。</p>
 */
public class RVP_GuidanceData {

    /** 主制导类型，无单位，默认 NONE，null 同样回退 NONE；决定本对象的类型校验与运行制导分派，末段类型另由 terminal_guidance 配置。 */
    @SerializedName("guidance_type")
    private RVP_EnumGuidanceType guidanceType = RVP_EnumGuidanceType.NONE;

    /** 同载具同武器的并行数据链数量，默认 0 表示不限。 */
    @SerializedName("datalink_limit")
    private int datalinkLimit;

    public int getDatalinkLimit() {
        return switch (getGuidanceType()) {
            case LH, SALH, SACLOS, LBR, SARH, ARH, AIR -> Math.max(0, datalinkLimit);
            default -> 0;
        };
    }

    /** 允许操作手观察弹载画面，无单位，默认 false；仅 TV/ATV 光学导弹使用，观察不授予手动操控权。 */
    @SerializedName("allow_missile_view")
    private boolean allowMissileView;

    /** 弹头观察的可选画面模式，无单位，默认 null（读取为空列表，沿用原画面配置）；仅允许观察的 TV/ATV 使用，首项作为默认模式。 */
    @SerializedName("missile_view_video_modes")
    private List<String> missileViewVideoModes;

    /** 弹头观察的固定倍率，单位倍，默认 0；非有限值或负值按 0，0 允许原范围滚轮缩放，正值仅在光学弹头观察时固定倍率。 */
    @SerializedName("missile_view_fixed_zoom")
    private float missileViewFixedZoom;

    /** TV/ATV 图像锁定的最低置信度，无单位，默认 0.65；读取限制为 0.05～1，非有限值回退 0.65，仅光学识别锁定生效。 */
    @SerializedName("recognition_lock_threshold")
    private float recognitionLockThreshold = 0.65f;

    /** TV/ATV 光学目标短时遮挡保留时间，单位 Tick，默认 12，负值按 0；仅光学跟踪目标暂失时生效。 */
    @SerializedName("recognition_hold_ticks")
    private int recognitionHoldTicks = 12;

    /** TV/ATV 目标框样式，无单位，默认 YOLO。仅影响炮手观瞄和弹头画面的绘制。 */
    @SerializedName("recognition_hud_style")
    private RecognitionHudStyle recognitionHudStyle;

    public enum RecognitionHudStyle {
        /** 隐藏彩色识别框与白色锁定框。 */
        NONE,
        /** 仅显示已锁定目标的白框。 */
        WHITE,
        /** 显示带名称与置信度的彩框，以及确认锁定的白框。 */
        YOLO
    }

    public RecognitionHudStyle getRecognitionHudStyle() {
        return recognitionHudStyle == null ? RecognitionHudStyle.YOLO : recognitionHudStyle;
    }

    public boolean allowsMissileView() { return allowMissileView; }

    public List<String> getMissileViewVideoModes() {
        return missileViewVideoModes == null ? List.of() : Collections.unmodifiableList(missileViewVideoModes);
    }

    public float getMissileViewFixedZoom() {
        return Float.isFinite(missileViewFixedZoom) ? Math.max(0f, missileViewFixedZoom) : 0f;
    }

    public float getRecognitionLockThreshold() {
        return Float.isFinite(recognitionLockThreshold) ? Math.max(0.05f, Math.min(1f, recognitionLockThreshold)) : 0.65f;
    }

    public int getRecognitionHoldTicks() { return Math.max(0, recognitionHoldTicks); }

    /** 主制导有效飞行时间范围，单位 Tick，默认 null（不增加时间限制）；有效区间以外不执行对应主段制导。 */
    @SerializedName("guidance_tick_range")
    private RVP_Range<Integer> guidanceTickRange;

    /** 主制导目标或记忆点的距离范围，单位格，默认 null（不增加距离门控）；跟踪与未单独配置的搜索距离使用本范围。 */
    @SerializedName("guidance_target_distance_range")
    private RVP_Range<Float> guidanceTargetDistanceRange;

    /** 主段 AIR 首次捕获与重捕获的搜索距离范围，单位格，默认 null，沿用 guidance_target_distance_range；不替换发射前锁定、中继或已捕获目标跟踪距离。 */
    @SerializedName("seeker_search_distance_range")
    private RVP_Range<Float> seekerSearchDistanceRange;

    /** 主制导目标或记忆点的离地高度范围，单位格，默认 null（不增加高度门控）；仅制导跟踪与对应导引头目标包线判定使用。 */
    @SerializedName("guidance_altitude_range")
    private RVP_Range<Float> guidanceAltitudeRange;

    /** 发射前火控锁定目标的距离范围，单位格，默认 null（不增加距离门控）；用于载具锁定包线，不替代发射后跟踪范围。 */
    @SerializedName("lock_target_distance_range")
    private RVP_Range<Float> lockTargetDistanceRange;

    /** 发射前火控锁定目标的离地高度范围，单位格，默认 null（不增加高度门控）；用于载具锁定包线及相关头瞄显示。 */
    @SerializedName("lock_altitude_range")
    private RVP_Range<Float> lockAltitudeRange;

    /** 红外弹头瞄开关，无单位，默认 true；仅使用红外头瞄的锁定与显示链生效，其他制导类型不因此获得头瞄能力。 */
    @SerializedName("enable_ir_hmd")
    private boolean enableIrHmd = true;

    /** 发射后跟踪的单侧角上限，单位度，默认 60，负值按 0；IR/AIR/ARH/SARH 以弹轴判断，GPS/人工指令沿用速度轴；不按完整视场除以二。 */
    @SerializedName("max_guidance_angle")
    private int maxGuidanceAngle = 60;

    /** 从发射起计时。两项均配置时才切换跟踪角，不改变发射和搜索视场。 */
    @SerializedName("guidance_angle_switch_tick")
    private Integer guidanceAngleSwitchTick;

    @SerializedName("late_max_guidance_angle")
    private Integer lateMaxGuidanceAngle;

    public Integer getGuidanceAngleSwitchTick() { return guidanceAngleSwitchTick; }
    public Integer getLateMaxGuidanceAngle() { return lateMaxGuidanceAngle; }

    /**
     * 导引头自主搜索间隔，单位 Tick，默认 null；约定 null 不主动扫描，显式值读取时至少为 1。
     * 当前运行制导源在 null 时回退 2 Tick 扫描，与约定不符，生效范围待核对，见 docs/README.md 的待核对实现偏差。
     */
    @SerializedName("scan_interval_tick")
    private Integer scanIntervalTick;

    /** 导引头搜索的完整视场角，单位度，默认 5，负值按 0；开启搜索且未锁定时使用，运行锥角判定取本值的一半。 */
    @SerializedName("max_lock_angle")
    private int maxLockAngle = 5;

    /** 发射前锁定保持的单侧离轴角，单位度，默认 null；缺省由发射配置解析器回退 max_guidance_angle，显式负值按 0。 */
    @SerializedName("max_off_axis_lock_angle")
    private Integer maxOffAxisLockAngle;

    /**
     * 头瞄离轴角与武器站旋转叠加，无单位，默认 false；仅红外头瞄包线使用。
     *
     * <p>关闭（默认）：离轴锥以武器站<b>中立安装轴</b> {@code worldVec(0,0)} 为基准，
     * 忽略武器站自身 xRot/yRot 伺服旋转——炮塔转动不会扩大 IR 锁定覆盖。</p>
     *
     * <p>开启：离轴锥以武器站<b>当前朝向</b> {@code worldVec()}（含 xRot/yRot）为基准，
     * 离轴范围与武器站已转过的角度<b>叠加</b>，适用于地对空红外导弹（炮塔指向即射向）。</p>
     */
    @SerializedName("off_axis_stacks_with_station_rotation")
    private boolean offAxisStacksWithStationRotation = false;

    /**
     * 自动实体拦截开关，无单位，默认 false；IR/AIR/ARH/SARH 导弹在有效实体观测下使用 PPN。
     * 高抛段按原退坡权重保留 PIP 路线并交给 PPN；其他原有 PIP 路径保持预测点语义。
     * 仍受起始 Tick、诱饵、距离和角度门控限制；ARH/AIR 自主捕获前使用中段 PIP。
     */
    @SerializedName("predict_target_pos")
    private boolean predictTargetPos = false;

    /**
     * 实体 PPN 的无量纲比例系数 N，默认 3.0；仅上述 PPN 分支且开关有效时生效。
     * 0 不请求 PPN 转弯，负值按 0；不提高 G/攻角/机头转速预算，末段继承主段值。
     * 其他 PIP、坐标、人工指令和电视路径不消费此增益。
     */
    @SerializedName("predict_target_pos_gain")
    private float predictTargetPosGain = 3.0f;

    /**
     * 横向修正限幅参数，默认 0，负值按 0；既有约定为 0 不限制。
     * 当前仅校正并保存到活动制导配置，未见运动消费；实际单位与生效范围待核对，见 docs/README.md 的待核对实现偏差。
     */
    @SerializedName("max_lateral_accel")
    private float maxLateralAccel = 0f;

    /**
     * 自动实体拦截最早启用时刻，单位为发射后的总飞行 Tick，默认 10，负值按 0。
     * PPN 与保留的 PIP 共用；末段继承主段值，切段不重新计时。
     */
    @SerializedName("predict_target_pos_start_tick")
    private int predictTargetPosStartTick = 10;

    /**
     * 实体寻的从 PIP 平滑接管至 PPN 的持续时间，单位飞行 Tick，默认 10，非有限值或负值按 0。
     * 仅有效 IR/AIR/ARH/SARH 实体寻的生效，末段继承主段；ARH/AIR 实际自主捕获后才开始计时。
     * 窗口内 PIP 权重从 1 平滑降至 0，此后持续 PPN；0 表示立即接管，不提高 G、攻角或机头转速预算。
     * 普通高抛弹捕获后，PIP 辅助瞄点高度在同一窗口内降到真实目标高度。
     */
    @SerializedName("ppn_lead_feedforward_ticks")
    private float ppnLeadFeedforwardTicks = 10f;

    /** 攻顶辅助瞄准点的高度偏移上限，单位格，默认 null（不启用）；非零值在主段目标塑形时使用，允许负值，实际偏移绝对值不超过水平距离。 */
    @SerializedName("top_attack_height")
    private Float topAttackHeight;

    /** GPS 基础巡航的启动飞行时间，单位 Tick，默认 null（不启用该巡航），显式负值按 0；PRESET 弹道使用独立配置。 */
    @SerializedName("cruise_start_tick")
    private Integer cruiseStartTick;

    /** GPS 基础巡航结束的目标水平距离，单位格，默认 10，负值按 0；启用 cruise_start_tick 后，距离不大于本值即退出巡航。 */
    @SerializedName("cruise_end_horizontal_dist")
    private float cruiseEndHorizontalDist = 10f;

    /** GPS 基础巡航阶段的重力倍率，无单位，默认 1；仅该巡航有效时使用，原值直接读取，负值会反转对应重力分量。 */
    @SerializedName("cruise_gravity_scale")
    private float cruiseGravityScale = 1f;

    /** GPS 基础巡航竖直速度改平强度，无单位，默认 0.15；读取时负值按 0，实际速度插值限制为 0～1，仅巡航改平时生效。 */
    @SerializedName("cruise_leveling_factor")
    private float cruiseLevelingFactor = 0.15f;

    /** GPS PRESET 中段相对起终点高度连线的抬升上限，单位格；默认 0 禁用。启用攻角时短射程会预留转弯高度，但不超过本值。 */
    @SerializedName("preset_cruise_altitude")
    private float presetCruiseAltitude = 0f;

    /** PRESET 前视距离基准，单位格，默认 64；攻角模式至少覆盖转向响应路程，再受剩余水平距离的 30% 约束。 */
    @SerializedName("preset_max_ascent_lead")
    private float presetMaxAscentLead = 64f;

    /** PRESET 上升段判定半径的保留字段，单位格，默认 24，负值按 0；当前仅写入运行剖面，共用抛物线运动计划不消费。 */
    @SerializedName("preset_ascent_radius")
    private float presetAscentRadius = 24f;

    /** GPS PRESET 俯冲启动的最小水平距离，单位格，默认 24，负值按 0；仅 preset_cruise_altitude 为正时生效。 */
    @SerializedName("preset_dive_radius")
    private float presetDiveRadius = 24f;

    /** GPS PRESET 按高度差计算俯冲提前距离的倍率，无单位，默认 0.75，负值按 0；仅 PRESET 启用时参与俯冲距离判定。 */
    @SerializedName("preset_dive_altitude_factor")
    private float presetDiveAltitudeFactor = 0.75f;

    /** PRESET 转弯提前量系数，无单位，默认 1.5；俯冲候选距离为近似转弯半径乘本值，攻角模式另加响应路程。 */
    @SerializedName("preset_dive_lead_factor")
    private float presetDiveLeadFactor = 1.5f;

    /** PRESET 高度闭环比例增益的保留字段，无单位，默认 0.002，负值按 0；当前仅写入运行剖面，共用抛物线运动计划不消费。 */
    @SerializedName("preset_cruise_altitude_gain")
    private float presetCruiseAltitudeGain = 0.002f;

    /** PRESET 高度闭环阻尼的保留字段，无单位，默认 0.05，负值按 0；当前仅写入运行剖面，共用抛物线运动计划不消费。 */
    @SerializedName("preset_cruise_vertical_damping")
    private float presetCruiseVerticalDamping = 0.05f;

    /** PRESET 竖直速度占总速率比例上限的保留字段，无单位，默认 0.5，负值按 0；当前仅写入运行剖面，共用抛物线运动计划不消费。 */
    @SerializedName("preset_cruise_max_vertical_component")
    private float presetCruiseMaxVerticalComponent = 0.5f;

    /** PRESET 中段横向蛇形摆动幅度，单位格，默认 0 关闭；攻角模式会在接近俯冲前按转弯及响应路程提前淡出。 */
    @SerializedName("preset_tactical_maneuver_amplitude")
    private float presetTacticalManeuverAmplitude = 0f;

    /**
     * 空空高抛（loft）高度 = 目标高度 + 本值（格），单位格；{@code > 0} 启用，默认 0 禁用。
     * <p>与 {@code top_attack_height} 互斥建议同时只配一个：loft 是相对目标高度的动态
     * 偏置 + 距离平滑退坡（抛物线拱形），top_attack 是固定高度 + 线性收缩。</p>
     */
    @SerializedName("loft_height_above_target")
    private float loftHeightAboveTarget = 0f;

    /** 高抛高度退坡完成的水平距离，单位格，默认 0，负值按 0；loft_height_above_target 为正时使用，距离低于本值后不再叠加高度偏移。 */
    @SerializedName("loft_end_distance")
    private float loftEndDistance = 0f;

    /** 高抛高度退坡区间长度，单位格，默认 0，负值按 0；高抛启用时从 loft_end_distance 加本值处开始退坡，0 表示直接切换。 */
    @SerializedName("loft_blend_distance")
    private float loftBlendDistance = 0f;

    /** IR 远距高抛所需的最小发射水平距离，单位格，默认 0，非有限值或负值按 0；与正 loft 高度共同启用越顶航迹，0 不启用该分支。 */
    @SerializedName("loft_overhead_min_launch_distance")
    private float loftOverheadMinLaunchDistance;

    /** IR 远距高抛俯冲段的转向强度，无单位，默认 0，读取限制为 0～1，非有限值按 0；0 沿用弹体 turning_factor，仅越顶俯冲阶段生效。 */
    @SerializedName("loft_dive_turning_factor")
    private float loftDiveTurningFactor;

    /**
     * 反舰导引头开关，无单位，默认 false；ARH/AIR/SARH 等主段型只允许 RCS 综合值至少 500 的大型载具目标。
     * 开启时约束发射、指定目标截获、自由扫描与半主动照射；未达标目标不能因已有硬锁而绕过检查。
     */
    @SerializedName("anti_ship_seeker")
    private boolean antiShipSeeker = false;

    /** 发射前锁定的运动方向角度门，无单位，默认 null（不增加门控）；键为距离区间（格），值为方向夹角区间（度），值为 null 的距离段放行。 */
    @SerializedName("lock_angle_gate")
    private Map<RVP_Range<Float>, RVP_Range<Float>> lockAngleGate;

    /** 发射后跟踪的运动方向角度门，无单位，默认 null（不增加门控）；键为距离区间（格），值为方向夹角区间（度），与 angle_gate_lock_out_tick 共同控制脱锁。 */
    @SerializedName("guidance_angle_gate")
    private Map<RVP_Range<Float>, RVP_Range<Float>> guidanceAngleGate;

    /** 主段角度门连续不满足到脱锁所需时间，单位 Tick，默认 20，负值按 0；仅配置 guidance_angle_gate 且判定失败时使用。 */
    @SerializedName("angle_gate_lock_out_tick")
    private int angleGateLockOutTick = 20;

    /** 主动导引头开机距离，单位格，默认 256，负值按 0；ARH/AIR 的中继与自主接管判定读取，不替代跟踪距离范围。 */
    @SerializedName("active_radar_activation_range")
    private int activeRadarActivationRange = 256;

    /** ARH/AIR 中继段连续失去雷达支援后的自毁时间，单位 Tick，默认 300，负值按 0；0 关闭该上限，仅中继失援持续计时生效。 */
    @SerializedName("relay_lost_self_destruct_ticks")
    private int relayLostSelfDestructTick = 300;

    /** 失锁后继续飞向记忆目标点的开关，无单位，默认 false；仅能够保存目标记忆的对应制导源使用，不额外产生搜索或转向目标。 */
    @SerializedName("enable_inertial_guidance")
    private boolean enableInertialGuidance = false;

    /** 可选末段制导对象，无单位，默认 null（不启用末段）；配置后在所有非 null 启动条件同时满足时单向切换，无启动条件时可立即切段。 */
    @SerializedName("terminal_guidance")
    private RVP_TerminalGuidanceData terminalGuidance;

    /** IR/AIR/SARH/ARH 的干扰物参数对象，无单位，默认 null；缺省时活动配置采用 8 个干扰物、视场倍率 1、关闭时长 null、箔条抗性 0.5 的默认组。 */
    @SerializedName("interference_data")
    private RVP_InterferenceData interferenceData;

    /** 当前主制导类型；null 回退 NONE。 */
    public RVP_EnumGuidanceType getGuidanceType() {
        return guidanceType == null ? RVP_EnumGuidanceType.NONE : guidanceType;
    }

    public RVP_Range<Integer> getGuidanceTickRange() {
        return guidanceTickRange;
    }

    public RVP_Range<Float> getGuidanceTargetDistanceRange() {
        return guidanceTargetDistanceRange;
    }

    /** 返回单独配置的 AIR 弹载捕获包络。 */
    public RVP_Range<Float> getSeekerSearchDistanceRange() {
        return seekerSearchDistanceRange;
    }

    public RVP_Range<Float> getGuidanceAltitudeRange() {
        return guidanceAltitudeRange;
    }

    public RVP_Range<Float> getLockTargetDistanceRange() {
        return lockTargetDistanceRange;
    }

    public RVP_Range<Float> getLockAltitudeRange() {
        return lockAltitudeRange;
    }

    public boolean isEnableIrHmd() {
        return enableIrHmd;
    }

    public int getMaxGuidanceAngle() {
        return Math.max(maxGuidanceAngle, 0);
    }

    public Integer getScanIntervalTick() {
        return scanIntervalTick == null ? null : Math.max(scanIntervalTick, 1);
    }

    public int getMaxLockAngle() {
        return Math.max(maxLockAngle, 0);
    }

    public float getMaxLockHalfAngle() {
        return getMaxLockAngle() * 0.5f;
    }

    /** 未配置（null）时由解析层用 max_guidance_angle 兜底。 */
    public Integer getMaxOffAxisLockAngle() {
        return maxOffAxisLockAngle == null ? null : Math.max(maxOffAxisLockAngle, 0);
    }

    /** @return 头瞄离轴角是否与武器站旋转叠加（离轴锥跟随武器站当前朝向）。 */
    public boolean isOffAxisStacksWithStationRotation() {
        return offAxisStacksWithStationRotation;
    }

    public boolean isPredictTargetPos() {
        return predictTargetPos;
    }

    public float getPredictTargetPosGain() {
        return Math.max(predictTargetPosGain, 0f);
    }

    public float getMaxLateralAccel() {
        return Math.max(maxLateralAccel, 0f);
    }

    public int getPredictTargetPosStartTick() {
        return Math.max(predictTargetPosStartTick, 0);
    }

    /** @return PIP 前馈与捕获后高抛辅助高度的退坡时间，单位飞行 Tick，0 表示立即接管。 */
    public float getPpnLeadFeedforwardTicks() {
        return Float.isFinite(ppnLeadFeedforwardTicks) ? Math.max(ppnLeadFeedforwardTicks, 0f) : 0f;
    }

    public Float getTopAttackHeight() {
        return topAttackHeight;
    }

    public Integer getCruiseStartTick() {
        return cruiseStartTick == null ? null : Math.max(cruiseStartTick, 0);
    }

    public float getCruiseEndHorizontalDist() {
        return Math.max(cruiseEndHorizontalDist, 0f);
    }

    public float getCruiseGravityScale() {
        return cruiseGravityScale;
    }

    public float getCruiseLevelingFactor() {
        return Math.max(cruiseLevelingFactor, 0f);
    }

    /** @return PRESET 中段相对起终点高度连线的抬升上限（格）；{@code > 0} 启用 PRESET 三段式弹道。 */
    public float getPresetCruiseAltitude() {
        return Math.max(presetCruiseAltitude, 0f);
    }

    public float getPresetMaxAscentLead() {
        return Math.max(presetMaxAscentLead, 0f);
    }

    public float getPresetAscentRadius() {
        return Math.max(presetAscentRadius, 0f);
    }

    public float getPresetDiveRadius() {
        return Math.max(presetDiveRadius, 0f);
    }

    public float getPresetDiveAltitudeFactor() {
        return Math.max(presetDiveAltitudeFactor, 0f);
    }

    public float getPresetDiveLeadFactor() {
        return Math.max(presetDiveLeadFactor, 0f);
    }

    public float getPresetCruiseAltitudeGain() {
        return Math.max(presetCruiseAltitudeGain, 0f);
    }

    public float getPresetCruiseVerticalDamping() {
        return Math.max(presetCruiseVerticalDamping, 0f);
    }

    public float getPresetCruiseMaxVerticalComponent() {
        return Math.max(presetCruiseMaxVerticalComponent, 0f);
    }

    public float getPresetTacticalManeuverAmplitude() {
        return Math.max(presetTacticalManeuverAmplitude, 0f);
    }

    /** @return 空空高抛（loft）高度 = 目标高度 + 本值（格）；{@code > 0} 启用，负值钳 0。 */
    public float getLoftHeightAboveTarget() {
        return Math.max(loftHeightAboveTarget, 0f);
    }

    /** @return loft 退坡完成水平距离（格），负值钳 0。 */
    public float getLoftEndDistance() {
        return Math.max(loftEndDistance, 0f);
    }

    /** @return loft 退坡区间长度（格），负值钳 0。 */
    public float getLoftBlendDistance() {
        return Math.max(loftBlendDistance, 0f);
    }

    public float getLoftOverheadMinLaunchDistance() {
        return Float.isFinite(loftOverheadMinLaunchDistance) ? Math.max(loftOverheadMinLaunchDistance, 0f) : 0f;
    }

    public float getLoftDiveTurningFactor() {
        return Float.isFinite(loftDiveTurningFactor) ? Math.max(0f, Math.min(loftDiveTurningFactor, 1f)) : 0f;
    }

    /** @return 反舰导引头开关：只攻击 RCS 综合值 ≥500 的大型目标。 */
    public boolean isAntiShipSeeker() {
        return antiShipSeeker;
    }

    public Map<RVP_Range<Float>, RVP_Range<Float>> getLockAngleGate() {
        return lockAngleGate;
    }

    public Map<RVP_Range<Float>, RVP_Range<Float>> getGuidanceAngleGate() {
        return guidanceAngleGate;
    }

    public int getAngleGateLockOutTick() {
        return Math.max(angleGateLockOutTick, 0);
    }

    public int getActiveRadarActivationRange() {
        return Math.max(activeRadarActivationRange, 0);
    }

    /** 中继滑行自毁上限（tick，见 {@link #relayLostSelfDestructTick}）；0 = 关闭上限。 */
    public int getRelayLostSelfDestructTick() {
        return Math.max(relayLostSelfDestructTick, 0);
    }

    public boolean isEnableInertialGuidance() {
        return enableInertialGuidance;
    }

    @Nullable
    public RVP_TerminalGuidanceData getTerminalGuidance() {
        return terminalGuidance;
    }

    @Nullable
    public RVP_InterferenceData getInterferenceData() {
        return interferenceData;
    }

    public boolean usesGuidanceType(RVP_EnumGuidanceType type) {
        if (type == null) {
            return false;
        }
        if (getGuidanceType() == type) {
            return true;
        }
        return terminalGuidance != null && terminalGuidance.getGuidanceType() == type;
    }

    /** 全阶段中 priority 最高的指定类型 source；无则 {@code null}。 */
}
