package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

/**
 * 干扰物干扰数据模型（RVP_InterferenceData，仅对 IR / AIR / SARH / ARH 导弹生效）。
 *
 * <p>字段说明见 {@code docs/RVP武器数据模型/RVP包新增参数字段说明.md}。JSON 键 {@code interference_data}（嵌套在 {@code guidance_data} 内）。</p>
 */
public final class RVP_InterferenceData {

    /** 导引头视场内的干扰物数量阈值，无单位，默认 8，读取时至少为 1；相应干扰判定中超过本数量会使导弹脱锁并转向干扰物。 */
    @SerializedName("seeker_jam_limit")
    private int seekerJamLimit = 8;

    /** 干扰物检测视场相对 max_lock_angle 的倍率，无单位，默认 1；有限值读取时至少为 0.1，非有限值回退 1，仅导引头干扰扫描使用。 */
    @SerializedName("seeker_fov_shrink_factor")
    private float seekerFovShrinkFactor = 1.0F;

    /** 被干扰失锁后的导引头关闭时间，单位 Tick，默认 null（不增加关闭期），显式负值按 0；关闭期结束后才允许相应自主重锁搜索。 */
    @SerializedName("seeker_shut_off_time")
    private Integer seekerShutOffTime;

    /** 箔条候选的锁定评分惩罚系数，无单位，默认 0.5；有限负值按 0、非有限值回退 0，ARH/AIR 自主选源时值越大越不优先选择箔条，不表示完全免疫。 */
    @SerializedName("chaff_resistance")
    private float chaffResistance = 0.5F;

    public int getSeekerJamLimit() {
        return Math.max(1, seekerJamLimit);
    }

    public float getSeekerFovShrinkFactor() {
        return Float.isFinite(seekerFovShrinkFactor) ? Math.max(0.1F, seekerFovShrinkFactor) : 1.0F;
    }

    public Integer getSeekerShutOffTime() {
        return seekerShutOffTime == null ? null : Math.max(0, seekerShutOffTime);
    }

    public float getChaffResistance() {
        return Float.isFinite(chaffResistance) ? Math.max(0.0F, chaffResistance) : 0F;
    }
}
