package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

public class RVP_GuidanceDataARM extends RVP_GuidanceData {

    /** 主制导的可选弧形高抛配置，无单位，默认 null；缺省沿用普通路线，不能与正的普通高抛高度同时启用。 */
    @SerializedName("arc_loft")
    private RVP_ArcLoftData arcLoft;

    public RVP_ArcLoftData getArcLoft() {
        return arcLoft;
    }

    /** 辐射脉冲参与 ARM 索敌的记忆窗口，单位 Tick，默认 30，负值按 0；用于辐射源收集及发射前对应的反辐射目标搜索。 */
    @SerializedName("radiation_pulse_memory_tick")
    private int radiationPulseMemoryTick = 30;

    /** ARM 信号丢失后的目标记忆时间，单位 Tick，默认 60，负值按 0；运行源在值为 0 时仍回退 20 Tick，也用于预选目标独占窗口。 */
    @SerializedName("arm_memory_tick")
    private int armMemoryTick = 60;

    /** 锁定辐射源的优先评分奖励，无单位，默认 1，负值按 0；ARM 选源时从此类源的评分中扣除，越大越优先，0 不增加奖励。 */
    @SerializedName("arm_locked_emitter_bonus")
    private float armLockedEmitterBonus = 1f;

    public int getRadiationPulseMemoryTick() {
        return Math.max(radiationPulseMemoryTick, 0);
    }

    public int getArmMemoryTick() {
        return Math.max(armMemoryTick, 0);
    }

    public float getArmLockedEmitterBonus() {
        return Math.max(armLockedEmitterBonus, 0f);
    }
}
