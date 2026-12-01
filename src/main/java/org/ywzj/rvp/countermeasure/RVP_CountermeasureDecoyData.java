package org.ywzj.rvp.countermeasure;

import com.google.gson.annotations.SerializedName;

/**
 * 干扰物实体属性（RVP_CountermeasureDecoyData）。
 *
 * <p>由 {@link RVP_CountermeasureSystemData} 的 decoy 字段引用，仅热焰弹和箔条使用。</p>
 */
public final class RVP_CountermeasureDecoyData {

    /** 单发热焰弹或箔条的寿命，单位 Tick，默认 160，读取时最小为 1；实体存活期间提供干扰。 */
    @SerializedName("lifetime_tick")
    private int lifetimeTick = 160;

    /** 热焰弹或箔条出膛速度，单位格/Tick，默认 0.5；发射时沿发射器方向叠加载具速度，负值按 0，非有限值回退默认值。 */
    @SerializedName("speed")
    private float speed = 0.5F;

    /** 热焰弹或箔条每 Tick 的向下速度增量，单位格/Tick²，默认 0.02；实体飞行时生效，负值可向上加速，非有限值回退默认值。 */
    @SerializedName("gravity")
    private float gravity = 0.02F;

    /** 热焰弹或箔条的空气阻力比例，无单位，默认 0.05；飞行时速度按阻力衰减，负值按 0，非有限值回退默认值。 */
    @SerializedName("drag")
    private float drag = 0.05F;

    /** 出生点各坐标轴的随机偏移半宽，单位格，默认 1；每次发射热焰弹或箔条时生效，负值按 0，非有限值回退默认值。 */
    @SerializedName("spread")
    private float spread = 1.0F;

    /** 干扰物 billboard 的 RGB 颜色乘数，无单位，默认 0xFFFFFF；仅热焰弹或箔条客户端渲染生效。 */
    @SerializedName("glow_color")
    private int glowColor = 0xFFFFFF;

    /** 干扰物光晕尺寸倍率，无单位，默认 1；仅热焰弹或箔条客户端渲染生效，读取时最小为 0.05，非有限值回退默认值。 */
    @SerializedName("halo_scale")
    private float haloScale = 1.0F;

    public int getLifetimeTick() {
        return Math.max(1, lifetimeTick);
    }

    public float getSpeed() {
        return Float.isFinite(speed) ? Math.max(0.0F, speed) : 0.5F;
    }

    public float getGravity() {
        return Float.isFinite(gravity) ? gravity : 0.02F;
    }

    public float getDrag() {
        return Float.isFinite(drag) ? Math.max(0.0F, drag) : 0.05F;
    }

    public float getSpread() {
        return Float.isFinite(spread) ? Math.max(0.0F, spread) : 1.0F;
    }

    public int getGlowColor() {
        return glowColor;
    }

    public float getHaloScale() {
        return Float.isFinite(haloScale) ? Math.max(0.05F, haloScale) : 1.0F;
    }
}
