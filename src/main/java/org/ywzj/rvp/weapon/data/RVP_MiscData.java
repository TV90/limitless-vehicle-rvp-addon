package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 弹药 HUD/雷达名称、分角度雷达信号与炮兵地图配置。雷达信号仅使用
 * {@code ammo_radar_rcs_factor}，不支持均匀距离分区信号倍率。
 */
public class RVP_MiscData {

    /** 按观测距离选择的 HUD 名称表，距离单位格、名称无单位；默认 0～500 格显示 MSL、500 格以上为空，null 回退默认表，空表不显示，最新弹跟踪可回退此前非空名称。 */
    @SerializedName("missile_name_on_hud")
    private Map<RVP_Range<Float>, String> missileNameOnHud = createDefaultHudNames();

    /** 按观测距离选择的雷达名称表，距离单位格、名称无单位；默认 20 格及以上显示 MSL，null 回退默认表，空表或未命中区间时不显示名称。 */
    @SerializedName("missile_name_on_radar")
    private Map<RVP_Range<Float>, String> missileNameOnRadar = createDefaultRadarNames();

    /**
     * 弹药分角度雷达信号倍率 [迎头,侧向,尾向]，无单位，默认 null（等效 [1,1,1]）。
     * 雷达探测距离按弹体方向插值倍率缩放；每档限制为 0.01～10，可大于 1。数组少于三项或含非有限值时整体回退默认倍率。
     */
    @SerializedName("ammo_radar_rcs_factor")
    private float[] ammoRadarRcsFactor;

    /** 炮兵地图火控开关，无单位，默认 false；启用时开放对应地图/HUD入口，并使用地图目标点进行火控、弹道和初始速度处理。 */
    @SerializedName("artillery_map")
    private boolean artilleryMap;

    public Map<RVP_Range<Float>, String> getMissileNameOnHud() {
        return missileNameOnHud == null ? createDefaultHudNames() : missileNameOnHud;
    }

    public Map<RVP_Range<Float>, String> getMissileNameOnRadar() {
        return missileNameOnRadar == null ? createDefaultRadarNames() : missileNameOnRadar;
    }

    /** 弹药分角度雷达信号因子；未配置返回 [1,1,1]，单档钳 [0.01, 10]，非法回退 1。 */
    public float[] getAmmoRadarRcsFactor() {
        float[] resolved = clampAmmoRadarRcsFactor(ammoRadarRcsFactor);
        return resolved != null ? resolved : new float[]{1.0f, 1.0f, 1.0f};
    }

    /** 弹药是否配置了分角度雷达信号因子（未配置走 [1,1,1] 中性路径）。 */
    public boolean hasAmmoRadarRcsFactor() {
        return clampAmmoRadarRcsFactor(ammoRadarRcsFactor) != null;
    }

    @Nullable
    private static float[] clampAmmoRadarRcsFactor(float[] factor) {
        if (factor == null || factor.length < 3) {
            return null;
        }
        float[] clamped = new float[3];
        for (int i = 0; i < 3; i++) {
            float value = factor[i];
            if (Float.isNaN(value) || Float.isInfinite(value)) {
                return null;
            }
            clamped[i] = Math.max(0.01f, Math.min(10.0f, value));
        }
        return clamped;
    }

    public boolean isArtilleryMap() {
        return artilleryMap;
    }

    @Nullable
    public String resolveMissileNameOnHud(float distance) {
        return resolveByRange(getMissileNameOnHud(), distance, null);
    }

    /**
     * 返回导弹在 HUD 上显示的名称，超出配置范围时回退至上一个非 null 区间的值。
     * 用于自己最晚发射的导弹超距离跟踪时保持文案不断。
     */
    @Nullable
    public String resolveMissileNameOnHudWithFallback(float distance) {
        String resolved = resolveMissileNameOnHud(distance);
        if (resolved != null && !resolved.isBlank()) {
            return resolved;
        }
        // 超出所有配置范围或当前区间值为 null，往前找最后一个非 null 的区间值
        float sample = normalizeDistance(distance);
        String lastNonNull = null;
        for (Map.Entry<RVP_Range<Float>, String> entry : getMissileNameOnHud().entrySet()) {
            RVP_Range<Float> range = entry.getKey();
            if (range == null) continue;
            // 只看上界 <= 当前距离的区间（即该范围完全在当前距离之前）
            Float upperBound = resolveRangeUpperBound(range);
            if (upperBound != null && upperBound <= sample) {
                if (entry.getValue() != null && !entry.getValue().isBlank()) {
                    lastNonNull = entry.getValue();
                }
            }
        }
        return lastNonNull;
    }

    /**
     * 返回范围的上界（所有区间上界的最大值），若任一区间上界为 null（正无穷）则返回 null。
     */
    @Nullable
    private static Float resolveRangeUpperBound(RVP_Range<Float> range) {
        if (range == null) return null;
        Float maxUpper = null;
        for (RVP_Range.Interval<Float> interval : range.intervals()) {
            if (interval == null) continue;
            Float upper = interval.upper();
            if (upper == null) return null;
            if (maxUpper == null || upper > maxUpper) {
                maxUpper = upper;
            }
        }
        return maxUpper;
    }

    @Nullable
    public String resolveMissileNameOnRadar(float distance) {
        return resolveByRange(getMissileNameOnRadar(), distance, null);
    }

    @Nullable
    private static <T> T resolveByRange(
            Map<RVP_Range<Float>, T> values,
            float distance,
            @Nullable T fallback
    ) {
        if (values == null || values.isEmpty()) {
            return fallback;
        }
        float sample = normalizeDistance(distance);
        for (Map.Entry<RVP_Range<Float>, T> entry : values.entrySet()) {
            RVP_Range<Float> range = entry.getKey();
            if (range == null || !range.contains(sample)) {
                continue;
            }
            return entry.getValue();
        }
        return fallback;
    }

    private static float normalizeDistance(float distance) {
        if (Float.isNaN(distance)) {
            return 0f;
        }
        if (Float.isInfinite(distance)) {
            return distance > 0f ? Float.MAX_VALUE : 0f;
        }
        return Math.max(distance, 0f);
    }

    private static Map<RVP_Range<Float>, String> createDefaultHudNames() {
        Map<RVP_Range<Float>, String> values = new LinkedHashMap<>();
        values.put(RVP_Range.closed(0f, 500f), "MSL");
        values.put(RVP_Range.of(new RVP_Range.Interval<>(500f, null)), null);
        return values;
    }

    private static Map<RVP_Range<Float>, String> createDefaultRadarNames() {
        Map<RVP_Range<Float>, String> values = new LinkedHashMap<>();
        values.put(RVP_Range.of(new RVP_Range.Interval<>(20f, null)), "MSL");
        return values;
    }
}
