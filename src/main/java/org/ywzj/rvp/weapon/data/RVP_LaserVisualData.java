package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import net.minecraft.util.Mth;

import java.util.List;

/**
 * {@code rvp:laser} 的客户端光束视觉参数；不决定射线伤害或致盲判定。
 */
public class RVP_LaserVisualData {

    /** 无单位；光束 RGBA 通道列表，每通道取值 0～255，默认 null；仅客户端激光绘制生效。少于三项时用不透明灰色 RGB(160,160,160)，省略 alpha 时用 255，通道值限制在 0～255。 */
    @SerializedName("color")
    private List<Integer> color;

    /** 光束宽度，单位格，默认 0.2；仅客户端激光绘制生效，非正值回退 0.2。 */
    @SerializedName("width")
    private float width = 0.2f;

    /** 每次射击后光束的保留时间，单位 Tick，默认 20，读取时最小为 2；连续射击会刷新计时，客户端逐帧跟随当前炮口与命中点。 */
    @SerializedName("duration_tick")
    private int durationTick = 20;

    /** 光束宽度脉动开关，无单位，默认 true；仅客户端激光绘制生效。 */
    @SerializedName("pulsate")
    private boolean pulsate = true;

    /** 从炮口起跳过的光束绘制距离，单位格，默认 0，读取时最小为 0；仅影响视觉，不缩短伤害射线。 */
    @SerializedName("render_start_distance")
    private double renderStartDistance = 0.0;

    /** 光束单段长度，单位格，默认 0.4；仅客户端分段绘制生效，非正值回退 0.4，总段数最多 64。 */
    @SerializedName("segment_length")
    private float segmentLength = 0.4f;

    private static final int DEFAULT_MAX_SEGMENTS = 64;

    public int toArgb() {
        return toArgb(1f);
    }

    /** @param chargeRatio 0–1 while weapon is charging; scales alpha for a dimmer pre-fire beam. */
    public int toArgb(float chargeRatio) {
        if (color == null || color.size() < 3) {
            return 0xFFA0A0A0;
        }
        int r = clampChannel(color.size() > 0 ? color.get(0) : 160);
        int g = clampChannel(color.size() > 1 ? color.get(1) : 160);
        int b = clampChannel(color.size() > 2 ? color.get(2) : 160);
        int a = clampChannel(color.size() > 3 ? color.get(3) : 255);
        float scale = Mth.clamp(chargeRatio, 0.15f, 1f);
        a = clampChannel(Math.round(a * scale));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public RVP_LaserVisualData withChargeRatio(float chargeRatio) {
        RVP_LaserVisualData copy = new RVP_LaserVisualData();
        copy.color = this.color;
        copy.width = this.width;
        copy.durationTick = this.durationTick;
        copy.pulsate = this.pulsate;
        copy.renderStartDistance = this.renderStartDistance;
        copy.segmentLength = this.segmentLength;
        copy.chargeRatio = Mth.clamp(chargeRatio, 0.15f, 1f);
        return copy;
    }

    private transient float chargeRatio = 1f;

    public float getChargeRatio() {
        return chargeRatio;
    }

    public float getWidth() {
        return width <= 0f ? 0.2f : width;
    }

    public int getDurationTick() {
        return Math.max(durationTick, 2);
    }

    public boolean isPulsate() {
        return pulsate;
    }

    public double getRenderStartDistance() {
        return Math.max(renderStartDistance, 0.0);
    }

    public float getSegmentLength() {
        return segmentLength <= 0f ? 0.4f : segmentLength;
    }

    public int getMaxSegments() {
        return DEFAULT_MAX_SEGMENTS;
    }

    private static int clampChannel(int value) {
        return Math.max(0, Math.min(255, value));
    }
}
