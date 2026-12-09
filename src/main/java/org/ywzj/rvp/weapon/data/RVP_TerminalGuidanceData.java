package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;

import java.util.Map;

public class RVP_TerminalGuidanceData {

    /** 末段制导类型，无单位，默认 NONE，null 同样回退 NONE；只允许现行末段类型，AIR 在读取时统一执行 IR 红外末制导。 */
    @SerializedName("guidance_type")
    private RVP_EnumGuidanceType guidanceType = RVP_EnumGuidanceType.NONE;

    /**
     * 末段导引头未捕获时保留主制导，默认 true，无单位；仅 IR（含 AIR）、ARH、ARM 末段生效。
     * <p>搜索时继续执行主段完整参数及其干扰规则；真实捕获后单向交接，后续脱锁不退回主段。
     * 设为 false 时保留进入末段即接管的行为及原有开机提示。</p>
     */
    @SerializedName("retain_main_guidance_until_capture")
    private boolean retainMainGuidanceUntilCapture = true;

    /**
     * 末段首次截获的搜索距离区间，单位格，默认 null，沿用 guidance_target_distance_range。
     * <p>只约束捕获/重捕获与候选扫描，不改变持续跟踪距离或 max_guidance_angle；
     * 显式配置时在已加载目标中按本区间搜索，不再受旧重锁扫描256格封顶限制。</p>
     */
    @SerializedName("seeker_search_distance_range")
    private RVP_Range<Float> seekerSearchDistanceRange;

    /**
     * IR（含末段 AIR）与 ARH 末段自主搜索锥的单侧角度，单位度。用于候选扫描、首次捕获和重新捕获。
     * 默认 null，沿用 max_lock_angle 的一半；非有限值同样回退，有限值限制在 0～180。
     * 捕获后持续跟踪继续采用 max_guidance_angle，干扰物检测继续采用 max_lock_angle。
     */
    @SerializedName("seeker_search_half_angle")
    private Float seekerSearchHalfAngle;

    public boolean isRetainMainGuidanceUntilCapture() {
        return retainMainGuidanceUntilCapture;
    }

    public RVP_Range<Float> getSeekerSearchDistanceRange() {
        return seekerSearchDistanceRange;
    }

    /** 返回截获半角，无有效独立配置时返回 null 供运行阶段回退。 */
    public Float getSeekerSearchHalfAngle() {
        if (seekerSearchHalfAngle == null || !Float.isFinite(seekerSearchHalfAngle)) return null;
        return Math.max(0f, Math.min(seekerSearchHalfAngle, 180f));
    }

    /** 末段主动导引头的开机距离，单位格，默认 256，负值按 0；相应主动开机与捕获路径读取，不能替代末段跟踪距离范围。 */
    @SerializedName("active_radar_activation_range")
    private int activeRadarActivationRange = 256;

    /** 末段导引头的基础完整视场角，单位度，默认 5，负值按 0；用于干扰物检测与缺省的自主搜索锥。 */
    @SerializedName("max_lock_angle")
    private int maxLockAngle = 5;

    /** 末段目标或记忆点的跟踪距离范围，单位格，默认 null（不增加距离门控）；未单独设置搜索距离时捕获范围也沿用本值。 */
    @SerializedName("guidance_target_distance_range")
    private RVP_Range<Float> guidanceTargetDistanceRange;

    /** 允许切入末段的最早总飞行时间，单位 Tick，默认 null（不增加时间条件），显式负值按 0；须与其他非 null 启动条件同时满足。 */
    @SerializedName("guidance_start_tick")
    private Integer guidanceStartTick;

    /** 允许切入末段的最大三维目标距离，单位格，默认 null（不增加距离条件），显式负值按 0；有值时须有有效目标距离并与其他条件同时满足。 */
    @SerializedName("guidance_start_dist")
    private Float guidanceStartDist;

    /** 允许切入末段的最大水平目标距离，单位格，默认 null（不增加水平距离条件），显式负值按 0；与其他非 null 启动条件同时满足。 */
    @SerializedName("guidance_start_horizontal_dist")
    private Float guidanceStartHorizontalDist;

    /** 末段目标或记忆点的离地高度范围，单位格，默认 null（不增加高度门控）；仅末段跟踪与对应目标包线判定使用。 */
    @SerializedName("guidance_altitude_range")
    private RVP_Range<Float> guidanceAltitudeRange;

    /** 末段跟踪的单侧角上限，单位度，默认 60，负值按 0；IR/AIR/ARH/SARH 以弹轴判断，其余类型沿用速度轴，不按完整视场除以二。 */
    @SerializedName("max_guidance_angle")
    private int maxGuidanceAngle = 60;

    /**
     * 末段导引头自主搜索间隔，单位 Tick，默认 null；约定 null 不主动扫描，显式值读取时至少为 1。
     * 当前末段搜索调用方在 null 时回退 2 Tick 扫描，生效语义待核对，见 docs/README.md 的待核对实现偏差。
     */
    @SerializedName("scan_interval_tick")
    private Integer scanIntervalTick;

    /**
     * 末段自动实体拦截开关，无单位，默认 false；有效 IR/AIR/ARH/SARH 导弹实体观测走 PPN。
     * 增益和起始总飞行 Tick 继承主段；没有有效实体、仍在搜索或被门控暂停时不进入 PPN。
     * 其他末段路径保持原有行为，不把坐标或人工指令自动升级为实体寻的。
     */
    @SerializedName("predict_target_pos")
    private boolean predictTargetPos = false;

    /** 末段辅助瞄准点的高度偏移上限，单位格，默认 null（不启用）；非零值在末段目标塑形时使用，允许负值，实际偏移绝对值不超过水平距离。 */
    @SerializedName("top_attack_height")
    private Float topAttackHeight;

    /** 末段跟踪的运动方向角度门，无单位，默认 null（不增加门控）；键为距离区间（格），值为方向夹角区间（度），只在末段使用。 */
    @SerializedName("guidance_angle_gate")
    private Map<RVP_Range<Float>, RVP_Range<Float>> guidanceAngleGate;

    /** 末段角度门连续不满足到脱锁所需时间，单位 Tick，默认 20，负值按 0；仅末段角度门启用时使用。 */
    @SerializedName("angle_gate_lock_out_tick")
    private int angleGateLockOutTick = 20;

    /** 末段失锁后继续飞向记忆目标点的开关，无单位，默认 false；仅具备目标记忆的末段制导源使用，主段开关不会覆盖本值。 */
    @SerializedName("enable_inertial_guidance")
    private boolean enableInertialGuidance = false;

    /**
     * 返回末段实际使用的制导类型；AIR 与 IR 统一执行红外末制导。
     *
     * <p>能力查询、导引头管理和制导分派共用此出口，避免末段 AIR 继续进入主动雷达共用链。
     * 主制导 AIR 由 RVP_GuidanceData 单独解析，不受本类路由影响。</p>
     */
    public RVP_EnumGuidanceType getGuidanceType() {
        if (guidanceType == RVP_EnumGuidanceType.AIR) {
            return RVP_EnumGuidanceType.IR;
        }
        return guidanceType == null ? RVP_EnumGuidanceType.NONE : guidanceType;
    }

    public int getActiveRadarActivationRange() {
        return Math.max(activeRadarActivationRange, 0);
    }

    public int getMaxLockAngle() {
        return Math.max(maxLockAngle, 0);
    }

    public float getMaxLockHalfAngle() {
        return getMaxLockAngle() * 0.5f;
    }

    public RVP_Range<Float> getGuidanceTargetDistanceRange() {
        return guidanceTargetDistanceRange;
    }

    public Integer getGuidanceStartTick() {
        return guidanceStartTick == null ? null : Math.max(guidanceStartTick, 0);
    }

    public Float getGuidanceStartDist() {
        return guidanceStartDist == null ? null : Math.max(guidanceStartDist, 0f);
    }

    public Float getGuidanceStartHorizontalDist() {
        return guidanceStartHorizontalDist == null ? null : Math.max(guidanceStartHorizontalDist, 0f);
    }

    public RVP_Range<Float> getGuidanceAltitudeRange() {
        return guidanceAltitudeRange;
    }

    public int getMaxGuidanceAngle() {
        return Math.max(maxGuidanceAngle, 0);
    }

    public Integer getScanIntervalTick() {
        return scanIntervalTick == null ? null : Math.max(scanIntervalTick, 1);
    }

    public boolean isPredictTargetPos() {
        return predictTargetPos;
    }

    public Float getTopAttackHeight() {
        return topAttackHeight;
    }

    public Map<RVP_Range<Float>, RVP_Range<Float>> getGuidanceAngleGate() {
        return guidanceAngleGate;
    }

    public int getAngleGateLockOutTick() {
        return Math.max(angleGateLockOutTick, 0);
    }

    public boolean isEnableInertialGuidance() {
        return enableInertialGuidance;
    }
}
