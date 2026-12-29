package org.ywzj.rvp.config;

import com.google.gson.annotations.SerializedName;

/**
 * 炮塔局部扇区的最低仰角。省略整个 rvp_rear_depression_block 时不限位。
 * 本体负俯仰值代表向上，最低仰角 20° 对应 x_rot_max = -20°。
 */
public class RVP_RearDepressionBlockConfig {

    /** 受限扇区中心，单位度，默认 180°。相对武器站零位，允许跨越 ±180°。 */
    @SerializedName("center_yaw_deg")
    private float centerYawDeg = 180.0f;

    /** 核心区最低仰角，单位度，默认 0°（最低水平），仅在声明限位的武器站生效。 */
    @SerializedName("min_elevation_deg")
    private float minElevationDeg;

    /** 核心半角，单位度，默认 28°。 */
    @SerializedName("half_angle_deg")
    private float halfAngleDeg = 28.0f;

    /** 核心区外恢复正常俯角的过渡宽度（度），默认 8°；0 表示在核心边界直接切换。 */
    @SerializedName("blend_deg")
    private float blendDeg = 8.0f;

    public float halfAngleDeg() {
        return Math.max(0.0f, Math.min(180.0f, halfAngleDeg));
    }

    public float blendDeg() {
        return Math.max(0.0f, blendDeg);
    }

    public float minElevationDeg() {
        return Math.max(0.0f, Math.min(90.0f, minElevationDeg));
    }

    /** 在局部角的圆周上量距，跨正负 180° 时保持连续。 */
    public float pitchLimit(float yaw, float baseMax, float normalMax) {
        float delta = Math.abs((yaw - centerYawDeg) % 360.0f);
        float distance = Math.min(delta, 360.0f - delta) - halfAngleDeg();
        // 核心区始终服从机械上限，观瞄补偿只能在过渡区外完全恢复。
        float blocked = Math.min(baseMax, 0.0f - minElevationDeg());
        if (distance <= 0.0f) return blocked;
        if (distance >= blendDeg()) return normalMax;
        return blocked + (normalMax - blocked) * (distance / blendDeg());
    }
}
