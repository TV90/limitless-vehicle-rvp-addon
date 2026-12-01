package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

/**
 * {@code rvp:laser} 专用参数。JSON 键 {@code laser_data}。
 * 伤害在服务端射线检测；光束绘制见 {@link RVP_LaserVisualData}（仅客户端）。
 */
public class RVP_LaserData {

    /** 激光射线最大距离，单位格，默认 512，读取时最小为 1；仅激光射击及吊舱未配置 block_range 的方块射线生效。 */
    @SerializedName("range")
    private float range = 512f;

    /** 致盲所需累计命中次数，无单位，默认 0；大于 0 且命中符合致盲条件的目标时才累计，非正值关闭致盲。 */
    @SerializedName("blind_hit_count")
    private int blindHitCount = 0;

    /** 致盲命中的累计窗口，单位 Tick，默认 100，读取时最小为 1；启用致盲后超出窗口会重新累计。 */
    @SerializedName("blind_hit_window_tick")
    private int blindHitWindowTick = 100;

    /** 触发致盲后的持续时间，单位 Tick，默认 200，读取时最小为 0；需满足命中次数，0 关闭致盲。 */
    @SerializedName("blind_duration_tick")
    private int blindDurationTick = 200;

    /** 激光光束视觉参数对象，无单位，默认使用完整默认对象；仅客户端绘制生效，显式 null 也回退默认对象。 */
    @SerializedName("visual_data")
    private RVP_LaserVisualData visualData = new RVP_LaserVisualData();

    public float getRange() {
        return Math.max(range, 1f);
    }

    /** 激光致盲触发所需命中次数；默认 0 = 功能关闭。 */
    public int getBlindHitCount() {
        return blindHitCount;
    }

    /** 激光致盲命中累计窗口（tick）。 */
    public int getBlindHitWindowTick() {
        return Math.max(blindHitWindowTick, 1);
    }

    /** 激光致盲时长（tick）；0 = 关闭。 */
    public int getBlindDurationTick() {
        return Math.max(blindDurationTick, 0);
    }

    public RVP_LaserVisualData getVisualData() {
        return visualData == null ? new RVP_LaserVisualData() : visualData;
    }
}
