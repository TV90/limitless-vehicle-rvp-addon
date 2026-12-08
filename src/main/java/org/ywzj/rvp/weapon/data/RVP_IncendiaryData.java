package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import net.minecraft.util.Mth;

/** 穿甲燃烧弹的直击点燃配置。 */
public final class RVP_IncendiaryData {

    /** 单次有效直击的点燃概率，无单位，默认 0，范围 0～1。 */
    @SerializedName("ignite_chance")
    private float igniteChance;

    /** 完整燃烧累计伤害，单位伤害点，默认 0；应用目标类别倍率后平分给各次燃烧结算。 */
    @SerializedName("total_damage")
    private float totalDamage;

    /** 燃烧持续时间，单位 tick，默认 0；每满 20 tick 结算一次，少于 20 tick 的配置不点燃。 */
    @SerializedName("duration_ticks")
    private int durationTicks;

    public float getIgniteChance() {
        return Float.isFinite(igniteChance) ? Mth.clamp(igniteChance, 0f, 1f) : 0f;
    }

    public float getTotalDamage() {
        return Float.isFinite(totalDamage) ? Math.max(0f, totalDamage) : 0f;
    }

    public int getDurationTicks() {
        return Math.max(0, durationTicks);
    }
}
