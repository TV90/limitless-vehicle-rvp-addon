package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

/**
 * 鱼雷水中动力学与瞄水发射条件，供 {@code rvp:torpedo} 公开类型使用。
 *
 * <p>JSON 键 {@code torpedo_data}，仅 {@code type: "rvp:torpedo"} 武器解析。鱼雷
 * 出管段复用 {@link RVP_ProjectileData} 弹道（初速/重力/阻力/继承载具速度），有效入水后
 * 由本数据接管水中动力学：定速直航（独立于 {@code constant_speed} 峰值回填体系）+
 * 垂直速度衰减被动摆平（深度保持）。运行时状态机见
 * {@link org.ywzj.rvp.entity.projectile.RVP_TorpedoEntity}。</p>
 *
 * <p>现行字段手册：{@code docs/RVP武器数据模型/RVP 鱼雷武器数据模型文档.md}。</p>
 */
public class RVP_TorpedoData {

    /** 水中巡航速度，单位格/Tick，默认 1.5（30 格/秒）；仅有效入水过渡完成后维持定速，非正值回退 1.5，不受空气段 max_speed/constant_speed 影响。 */
    @SerializedName("water_speed")
    private float waterSpeed = 1.5f;

    /** 入水速度过渡时长，单位 Tick，默认 10；从入水实际速度线性过渡到 water_speed，负值按 0，0 表示立即定速。 */
    @SerializedName("water_entry_lerp_tick")
    private int waterEntryLerpTick = 10;

    /** 水中 Y 速度每 Tick 的保留比例，无单位，默认 0.8，读取时限制为 0～1；0 立即压平、1 不衰减，仅鱼雷水中运动生效。 */
    @SerializedName("depth_damping")
    private float depthDamping = 0.8f;

    /** 判定完全入水时检查实体中心上方的距离，单位格，默认 0.5；该处仍为水才进入水中状态，负值回退 0.5。 */
    @SerializedName("water_entry_min_depth")
    private float waterEntryMinDepth = 0.5f;

    /** 鱼雷瞄水发射门，无单位，默认 false；true 时服务端射线必须命中流体方块才允许发射，否则拒绝且不耗弹。 */
    @SerializedName("require_aim_water")
    private boolean requireAimWater = false;

    /** 瞄水射线的最大距离，单位格，默认 150；仅 require_aim_water=true 时生效，非正值回退 150。 */
    @SerializedName("require_aim_water_range")
    private float requireAimWaterRange = 150f;

    /** 巡航速度（防呆钳制：≤0 回默认）。 */
    public float getWaterSpeed() {
        return waterSpeed > 0f ? waterSpeed : 1.5f;
    }

    /** 入水过渡时长（负值归 0，0 = 立即定速）。 */
    public int getWaterEntryLerpTick() {
        return Math.max(0, waterEntryLerpTick);
    }

    /** 垂直速度保留比（钳制 [0,1]）。 */
    public float getDepthDamping() {
        return Math.max(0f, Math.min(1f, depthDamping));
    }

    /** 有效入水深度（负值回默认 0.5）。 */
    public float getWaterEntryMinDepth() {
        return waterEntryMinDepth >= 0f ? waterEntryMinDepth : 0.5f;
    }

    /** 是否启用瞄水发射门。 */
    public boolean isRequireAimWater() {
        return requireAimWater;
    }

    /** 瞄水检测距离（≤0 回默认 150）。 */
    public float getRequireAimWaterRange() {
        return requireAimWaterRange > 0f ? requireAimWaterRange : 150f;
    }
}
