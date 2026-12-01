package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 单条伤害衰减规则，写在 {@link RVP_CollisionData#getDamageDecayRules()}。
 */
public class RVP_DamageDecayRuleData {

    /** 衰减取样域，无单位，默认 distance，null 同样回退 distance；angle 使用入射角（度）且分段互斥，其他值按飞行距离（格）相乘计算。 */
    @SerializedName("domain")
    private String domain = "distance";

    /** 衰减曲线类型，无单位，默认 none，null 或未知值不衰减；支持 constant、segmented、linear、exponential/exp、curve/polynomial。 */
    @SerializedName("type")
    private String type = "none";

    /** 分段阈值与倍率数组，默认空列表；仅 segmented 生效，每项为[取样阈值,无单位倍率]，阈值单位随 domain，空表返回 1，最终倍率限制为 0～1。 */
    @SerializedName("segments")
    private List<float[]> segments = new ArrayList<>();

    /** 曲线起点及角度分段下界，默认 0；distance 域单位格，angle 域单位度，linear/curve 在本值以前使用起点倍率。 */
    @SerializedName("start_distance")
    private float startDistance = 0f;

    /** 曲线终点及角度分段上界，默认 256；单位随 domain，linear/curve 使用；不大于起点时曲线至少留 0.001 区间，角度段归属另按 getBandEnd 回退。 */
    @SerializedName("end_distance")
    private float endDistance = 256f;

    /** 曲线起点或 constant 类型的倍率，无单位，默认 null，实际回退 1；配置值限制为 0～1，仅相应曲线类型使用。 */
    @SerializedName("start_factor")
    private Float startFactor;

    /** 曲线终点或指数/距离曲线的最低倍率，无单位，默认 null，实际回退 min_factor；配置值限制为 0～1。 */
    @SerializedName("end_factor")
    private Float endFactor;

    /** end_factor 缺省时的最低倍率，无单位，默认 null，实际回退 0.25；显式 end_factor 优先，使用时最终倍率限制为 0～1。 */
    @SerializedName("min_factor")
    private Float minFactor;

    /** 未配置最低倍率时的无单位回退值。 */
    private static final float DEFAULT_MIN_FACTOR = 0.25f;

    /** 指数衰减系数，单位为取样单位的倒数，默认 0.002，负值按 0；仅 exponential/exp 生效，按 exp(-rate×取样值) 计算。 */
    @SerializedName("rate")
    private float rate = 0.002f;

    /** 未显式配置起终倍率的距离 curve/polynomial 衰减尺度，单位格，默认 256；使用时至少为 0.001，角度域或显式分段曲线不使用本值。 */
    @SerializedName("range")
    private float range = 256f;

    /** curve/polynomial 的幂指数，无单位，默认 2，使用时至少为 0.01；控制衰减曲率，其他类型不使用。 */
    @SerializedName("power")
    private float power = 2f;

    public String getType() {
        return type == null ? "none" : type;
    }

    public String getDomain() {
        return domain == null ? "distance" : domain;
    }

    public boolean isAngleDomain() {
        return "angle".equalsIgnoreCase(getDomain());
    }

    public float getStartDistance() {
        return startDistance;
    }

    public float getBandEnd() {
        if (endDistance > startDistance + 1e-4f) {
            return endDistance;
        }
        if (isAngleDomain()) {
            return startDistance + 1e-3f;
        }
        return Float.MAX_VALUE;
    }

    public float evaluateSample(float sample) {
        float value = Math.max(sample, 0f);
        return switch (getType().toLowerCase(Locale.ROOT)) {
            case "constant" -> resolveStartFactor();
            case "segmented" -> evaluateSegmented(value);
            case "linear" -> evaluateLinear(value);
            case "exponential", "exp" -> evaluateExponential(value);
            case "curve", "polynomial" -> evaluateCurve(value);
            case "none" -> 1f;
            default -> 1f;
        };
    }

    private float resolveStartFactor() {
        if (startFactor != null) {
            return Mth.clamp(startFactor, 0f, 1f);
        }
        return 1f;
    }

    private float resolveEndFactor() {
        if (endFactor != null) {
            return Mth.clamp(endFactor, 0f, 1f);
        }
        return Mth.clamp(resolveMinFactor(), 0f, 1f);
    }

    private float resolveMinFactor() {
        return minFactor != null ? minFactor : DEFAULT_MIN_FACTOR;
    }

    private float evaluateSegmented(float distance) {
        if (segments == null || segments.isEmpty()) {
            return 1f;
        }
        float factor = 1f;
        for (float[] pair : segments) {
            if (pair == null || pair.length < 2) {
                continue;
            }
            if (distance >= pair[0]) {
                factor = pair[1];
            }
        }
        return Mth.clamp(factor, 0f, 1f);
    }

    private float evaluateLinear(float value) {
        float start = startDistance;
        float end = Math.max(endDistance, start + 1e-3f);
        float factorStart = resolveStartFactor();
        float factorEnd = resolveEndFactor();
        if (value <= start) {
            return factorStart;
        }
        if (value >= end) {
            return factorEnd;
        }
        float t = (value - start) / (end - start);
        return Mth.clamp(Mth.lerp(t, factorStart, factorEnd), 0f, 1f);
    }

    private float evaluateExponential(float distance) {
        float r = Math.max(rate, 0f);
        float factor = (float) Math.exp(-r * distance);
        return Mth.clamp(Math.max(factor, resolveEndFactor()), 0f, 1f);
    }

    private float evaluateCurve(float value) {
        if (isAngleDomain() || (hasExplicitBandFactors() && endDistance > startDistance + 1e-3f)) {
            float start = startDistance;
            float end = Math.max(endDistance, start + 1e-3f);
            float factorStart = resolveStartFactor();
            float factorEnd = resolveEndFactor();
            if (value <= start) {
                return factorStart;
            }
            if (value >= end) {
                return factorEnd;
            }
            float t = Mth.clamp((value - start) / (end - start), 0f, 1f);
            float p = Math.max(power, 0.01f);
            float curved = (float) Math.pow(t, p);
            return Mth.clamp(Mth.lerp(curved, factorStart, factorEnd), 0f, 1f);
        }
        float maxRange = Math.max(range, 1e-3f);
        float p = Math.max(power, 0.01f);
        float t = Mth.clamp(value / maxRange, 0f, 1f);
        float factor = 1f - (float) Math.pow(t, p);
        return Mth.clamp(Math.max(factor, resolveEndFactor()), 0f, 1f);
    }

    private boolean hasExplicitBandFactors() {
        return startFactor != null || endFactor != null;
    }
}
