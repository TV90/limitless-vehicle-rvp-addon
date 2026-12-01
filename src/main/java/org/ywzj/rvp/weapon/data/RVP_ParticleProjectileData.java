package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

/**
 * {@code effects_data.particle_projectile_data} 的纯粒子弹体视觉配置。
 */
public class RVP_ParticleProjectileData {

    /** 无单位；是否启用纯粒子弹体，默认 false；启用后类型化 Renderer 不绘制弹体模型。 */
    @SerializedName("enabled")
    private boolean enabled = false;

    /** 无单位；粒子类型资源 ID，默认空；启用且 ID 已注册客户端发射器时生成主体和尾迹。 */
    @SerializedName("particle_type")
    private String particleType = "";

    /** 无单位；主体和尾迹是否使用全亮光照，默认 true；纯粒子弹体启用时生效。 */
    @SerializedName("full_bright")
    private boolean fullBright = true;

    /** 无单位；主体粒子尺寸倍率，默认 0.4；纯粒子弹体启用时限制为非负有限值。 */
    @SerializedName("body_scale")
    private float bodyScale = 0.4f;

    /** 主体出生尺寸倍率，默认 0（禁用）；正值且主体寿命至少 2 Tick 时平滑长到随机目标尺寸。 */
    @SerializedName("body_start_scale")
    private float bodyStartScale = 0.0f;

    /** 单个主体粒子寿命，单位 Tick，默认 3；纯粒子弹体启用时至少为 1。 */
    @SerializedName("body_lifetime_ticks")
    private int bodyLifetimeTicks = 3;

    /** 无单位；主体 RGB 十六进制颜色，默认 {@code #FFC247}；非法值回退默认颜色。 */
    @SerializedName("body_color")
    private String bodyColor = "#FFC247";

    /** 无单位；主体寿命末端 RGB 十六进制颜色，默认空（沿用 body_color）；纯粒子主体渐变时生效。 */
    @SerializedName("body_end_color")
    private String bodyEndColor = "";

    /** 无单位；主体尺寸随机闪烁比例，范围 0～1，默认 0.08；按闪动间隔刷新随机尺寸。 */
    @SerializedName("body_flicker")
    private float bodyFlicker = 0.08f;

    /** 主体水平随机目标偏移幅度，单位格，默认 0；X/Z 在闪动间隔内平滑到达目标，非负有限值有效。 */
    @SerializedName("body_horizontal_flicker")
    private float bodyHorizontalFlicker = 0.0f;

    /** 主体尺寸与水平目标的刷新间隔，单位 Tick，默认 1；也是 X/Z 平滑过渡时长，至少为 1。 */
    @SerializedName("body_flicker_interval_ticks")
    private int bodyFlickerIntervalTicks = 1;

    /** 主体粒子采样生成间隔，单位 Tick，默认 1；纯粒子主体生成时至少为 1。 */
    @SerializedName("body_sample_interval_ticks")
    private int bodySampleIntervalTicks = 1;

    /** 是否把连续客户端 Tick 的上一主体位置沉积为尾迹，默认 true；纯粒子弹体启用时生效。 */
    @SerializedName("trail_enabled")
    private boolean trailEnabled = true;

    /** 初段每个成功移动尾迹 Tick 的额外粒子数，默认 0（禁用）；启用尾迹时限制为 0～16。 */
    @SerializedName("trail_initial_extra_count")
    private int trailInitialExtraCount = 0;

    /** 初段增密持续的成功移动尾迹 Tick 数，默认 0（禁用）；启用尾迹时限制为 0～100。 */
    @SerializedName("trail_initial_extra_ticks")
    private int trailInitialExtraTicks = 0;

    /** 初段附加尾迹相对原尾迹点的均匀球体积散布半径，单位格，默认 0（禁用）；非有限值回退 0，限制为 0～16。 */
    @SerializedName("trail_initial_spread")
    private float trailInitialSpread = 0.0f;

    /** 单个尾迹粒子寿命，单位 Tick，默认 24；启用尾迹时至少为 1。 */
    @SerializedName("trail_lifetime_ticks")
    private int trailLifetimeTicks = 24;

    /** 无单位；尾迹寿命是否从对应主体落地后开始计时，默认 false；启用尾迹时生效。 */
    @SerializedName("trail_lifetime_start_on_landing")
    private boolean trailLifetimeStartOnLanding = false;

    /** 尾迹出生后的高温火光阶段时长，单位 Tick，默认 0（禁用）；启用尾迹时取非负值。 */
    @SerializedName("trail_hot_phase_ticks")
    private int trailHotPhaseTicks = 0;

    /** 无单位；尾迹高温阶段出生 RGB 十六进制颜色，默认 {@code #FFC247}；高温阶段大于 0 时生效。 */
    @SerializedName("trail_hot_color")
    private String trailHotColor = "#FFC247";

    /** 无单位；尾迹消失尺寸倍率，默认 0.02；启用尾迹时限制为非负有限值。 */
    @SerializedName("trail_end_scale")
    private float trailEndScale = 0.02f;

    /** 无单位；尾迹出生透明度，范围 0～1，默认 0.9；启用尾迹时生效。 */
    @SerializedName("trail_start_alpha")
    private float trailStartAlpha = 0.9f;

    /** 无单位；尾迹消失透明度，范围 0～1，默认 0；启用尾迹时生效。 */
    @SerializedName("trail_end_alpha")
    private float trailEndAlpha = 0f;

    /** 无单位；尾迹出生 RGB 十六进制颜色，默认白色；非法值回退白色。 */
    @SerializedName("trail_start_color")
    private String trailStartColor = "#FFFFFF";

    /** 无单位；尾迹消失 RGB 十六进制颜色，默认白色；非法值回退白色。 */
    @SerializedName("trail_end_color")
    private String trailEndColor = "#FFFFFF";

    public boolean isEnabled() {
        return enabled;
    }

    public String getParticleType() {
        return particleType == null ? "" : particleType.trim();
    }

    public boolean isFullBright() {
        return fullBright;
    }

    public float getBodyScale() {
        return finiteNonNegative(bodyScale, 0.4f);
    }

    public float getBodyStartScale() {
        return finiteNonNegative(bodyStartScale, 0.0f);
    }

    public int getBodyLifetimeTicks() {
        return Math.max(bodyLifetimeTicks, 1);
    }

    public int getBodyColorRgb() {
        return parseRgb(bodyColor, 0xFFC247);
    }

    public int getBodyEndColorRgb() {
        return bodyEndColor == null || bodyEndColor.isBlank()
                ? getBodyColorRgb()
                : parseRgb(bodyEndColor, getBodyColorRgb());
    }

    public float getBodyFlicker() {
        return clamp01(bodyFlicker, 0.08f);
    }

    public float getBodyHorizontalFlicker() {
        return finiteNonNegative(bodyHorizontalFlicker, 0.0f);
    }

    public int getBodyFlickerIntervalTicks() {
        return Math.max(bodyFlickerIntervalTicks, 1);
    }

    public int getBodySampleIntervalTicks() {
        return Math.max(bodySampleIntervalTicks, 1);
    }

    public boolean isTrailEnabled() {
        return trailEnabled;
    }

    public int getTrailInitialExtraCount() {
        return Math.max(0, Math.min(trailInitialExtraCount, 16));
    }

    public int getTrailInitialExtraTicks() {
        return Math.max(0, Math.min(trailInitialExtraTicks, 100));
    }

    public float getTrailInitialSpread() {
        return finiteClamped(trailInitialSpread, 0.0f, 16.0f);
    }

    public int getTrailLifetimeTicks() {
        return Math.max(trailLifetimeTicks, 1);
    }

    public boolean isTrailLifetimeStartOnLanding() {
        return trailLifetimeStartOnLanding;
    }

    public int getTrailHotPhaseTicks() {
        return Math.max(trailHotPhaseTicks, 0);
    }

    public int getTrailHotColorRgb() {
        return parseRgb(trailHotColor, 0xFFC247);
    }

    public float getTrailEndScale() {
        return finiteNonNegative(trailEndScale, 0.02f);
    }

    public float getTrailStartAlpha() {
        return clamp01(trailStartAlpha, 0.9f);
    }

    public float getTrailEndAlpha() {
        return clamp01(trailEndAlpha, 0f);
    }

    public int getTrailStartColorRgb() {
        return parseRgb(trailStartColor, 0xFFFFFF);
    }

    public int getTrailEndColorRgb() {
        return parseRgb(trailEndColor, 0xFFFFFF);
    }

    private static float finiteNonNegative(float value, float fallback) {
        return Float.isFinite(value) ? Math.max(value, 0f) : fallback;
    }

    private static float clamp01(float value, float fallback) {
        return Float.isFinite(value) ? Math.max(0f, Math.min(value, 1f)) : fallback;
    }

    private static float finiteClamped(float value, float fallback, float maximum) {
        return Float.isFinite(value) ? Math.max(0f, Math.min(value, maximum)) : fallback;
    }

    private static int parseRgb(String value, int fallback) {
        if (value == null) {
            return fallback;
        }
        String normalized = value.trim();
        if (normalized.startsWith("#")) {
            normalized = normalized.substring(1);
        }
        if (normalized.length() != 6) {
            return fallback;
        }
        try {
            return Integer.parseInt(normalized, 16) & 0xFFFFFF;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
