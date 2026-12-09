package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

/** 炸弹爆炸后创建的临时地面火场。 */
public final class RVP_NapalmData {
    /** 限定以爆心为中心的地表采样窗口，单位格。 */
    public static final int MAX_RADIUS = 64;
    /** 单个火场最长存在时间，单位 tick。 */
    public static final int MAX_AREA_DURATION = 12_000;

    /** 火场持续时间，单位 tick，缺省关闭。 */
    @SerializedName("area_duration_ticks")
    private int areaDurationTicks;
    /** 火场半径，单位格。缺省继承本次爆炸实际结算半径。 */
    @SerializedName("area_radius")
    private Float areaRadius;
    /** 首次接触后施加的独立燃烧，复用穿燃弹字段。 */
    @SerializedName("burn")
    private RVP_IncendiaryData burn;

    public int getAreaDurationTicks() {
        return Math.min(MAX_AREA_DURATION, Math.max(0, areaDurationTicks));
    }

    public RVP_IncendiaryData getBurn() {
        return burn;
    }

    /** 返回独立火场半径；非法值返回 0，由启用检查关闭火场。 */
    public float resolveAreaRadius(float explosionRadius) {
        float radius = areaRadius == null ? explosionRadius : areaRadius;
        return Float.isFinite(radius) && radius > 0 && radius <= MAX_RADIUS ? radius : 0;
    }

    public boolean isEnabled(float resolvedRadius) {
        return resolveAreaRadius(resolvedRadius) > 0
                && getAreaDurationTicks() > 0 && burn != null && burn.getDurationTicks() >= 20
                && burn.getTotalDamage() > 0 && burn.getIgniteChance() > 0;
    }
}
