package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

/**
 * 干扰物干扰数据模型（RVP_InterferenceData，仅对 IR / AIR / SARH / ARH 导弹生效）。
 *
 * <p>字段说明见 {@code docs/RVP武器数据模型/RVP包新增参数字段说明.md}。JSON 键 {@code interference_data}（嵌套在 {@code guidance_data} 内）。</p>
 */
public final class RVP_InterferenceData {

    /** 干扰物数量阈值，无单位，默认 8，读取时至少为 1。最近 20 tick 内探测到的干扰物数量超过本值时触发脱锁。 */
    @SerializedName("seeker_jam_limit")
    private int seekerJamLimit = 8;

    /** 干扰物检测锥角及目标中心检测球半径的倍率，无单位，默认 1；有限值读取时至少为 0.1，非有限值回退 1。 */
    @SerializedName("seeker_fov_shrink_factor")
    private float seekerFovShrinkFactor = 1.0F;

    /** 被干扰失锁后的导引头关闭时间，单位 tick，默认 null（不增加关闭期），显式负值按 0。进入关闭期时清空干扰计数，红外导弹沿脱锁时的固定瞄准点飞行。 */
    @SerializedName("seeker_shut_off_time")
    private Integer seekerShutOffTime;

    /** 箔条候选的锁定评分惩罚系数，无单位，默认 0.5；有限负值按 0、非有限值回退 0，ARH/AIR 自主选源时值越大越不优先选择箔条，不表示完全免疫。 */
    @SerializedName("chaff_resistance")
    private float chaffResistance = 0.5F;

    /** 迎头角度门，单位度，默认 0（关闭）；目标速度与弹目视线夹角不超过本值且目标朝弹体飞时，
     *  导引头可按多普勒区分真目标与干扰物，干扰计数不触发脱锁。读取时钳制到 0～90。 */
    @SerializedName("seeker_angle_gate_head_on")
    private float seekerAngleGateHeadOn;

    /** 尾追角度门，单位度，默认 0（关闭）；目标速度与弹目视线夹角不超过本值且目标背离弹体飞时，
     *  导引头可按多普勒区分真目标与干扰物，干扰计数不触发脱锁。读取时钳制到 0～90。 */
    @SerializedName("seeker_angle_gate_tail_chase")
    private float seekerAngleGateTailChase;

    /** 加力迎头角度门，单位度，默认 null（回退 {@link #seekerAngleGateHeadOn}）；仅固定翼战斗机
     *  有动力且油门超过 100%（加力状态）时替代常规迎头门，读取时显式有限值钳制到 0～90。 */
    @SerializedName("seeker_angle_gate_afterburner_head_on")
    private Float seekerAngleGateAfterburnerHeadOn;

    /** 加力尾追角度门，单位度，默认 null（回退 {@link #seekerAngleGateTailChase}）；仅固定翼战斗机
     *  有动力且油门超过 100%（加力状态）时替代常规尾追门，读取时显式有限值钳制到 0～90。 */
    @SerializedName("seeker_angle_gate_afterburner_tail_chase")
    private Float seekerAngleGateAfterburnerTailChase;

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

    /** @return 迎头角度门（度）；非有限值回退 0，显式值钳制到 0～90（超过 90 没有物理意义）。 */
    public float getSeekerAngleGateHeadOn() {
        return Float.isFinite(seekerAngleGateHeadOn)
                ? Math.max(0F, Math.min(90F, seekerAngleGateHeadOn)) : 0F;
    }

    /** @return 尾追角度门（度）；非有限值回退 0，显式值钳制到 0～90。 */
    public float getSeekerAngleGateTailChase() {
        return Float.isFinite(seekerAngleGateTailChase)
                ? Math.max(0F, Math.min(90F, seekerAngleGateTailChase)) : 0F;
    }

    /** @return 加力迎头角度门（度）；未配置时等于常规迎头角度门，显式值钳制到 0～90。 */
    public float getSeekerAngleGateAfterburnerHeadOn() {
        if (seekerAngleGateAfterburnerHeadOn == null) {
            return getSeekerAngleGateHeadOn();
        }
        return Float.isFinite(seekerAngleGateAfterburnerHeadOn)
                ? Math.max(0F, Math.min(90F, seekerAngleGateAfterburnerHeadOn)) : 0F;
    }

    /** @return 加力尾追角度门（度）；未配置时等于常规尾追角度门，显式值钳制到 0～90。 */
    public float getSeekerAngleGateAfterburnerTailChase() {
        if (seekerAngleGateAfterburnerTailChase == null) {
            return getSeekerAngleGateTailChase();
        }
        return Float.isFinite(seekerAngleGateAfterburnerTailChase)
                ? Math.max(0F, Math.min(90F, seekerAngleGateAfterburnerTailChase)) : 0F;
    }
}
