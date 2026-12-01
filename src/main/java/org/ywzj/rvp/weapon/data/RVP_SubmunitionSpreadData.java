package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

/**
 * Spread applied when spawning submunition payloads. Reuses the same sampling as
 * {@link RVP_FireData} canister ({@link org.ywzj.rvp.weapon.util.RVP_SpreadDistributionUtil}).
 */
public class RVP_SubmunitionSpreadData {

    /** 子体水平速度轴的随机扰动全宽（竖直轴全宽为其一半），单位格/Tick，默认 0，读取时最小为 0；仅未进入圆锥、云径向或 canister 速度模式时生效。 */
    @SerializedName("box_spread")
    private float boxSpread = 0f;

    public void setBoxSpread(float boxSpread) {
        this.boxSpread = boxSpread;
    }

    /** 散布模式，无单位，默认 box；支持 box/canister/stratified_cone/cloud_radial_horizontal。专用圆锥或云径向模式优先，其他情况下 canister_diff 为正仍使用 canister。 */
    @SerializedName("mode")
    private String mode = "box";

    /** canister 散布作用方式，无单位，默认 1，读取时限制为 0～2；0 改出生位置，1/2 改速度方向，仅 canister 模式生效。 */
    @SerializedName("canister_type")
    private int canisterType = 1;

    /** canister 散布强度，默认 0.3，读取时最小为 0；type=0 时单位格，type=1/2 时单位度；非专用模式中正值也会启用 canister。 */
    @SerializedName("canister_diff")
    private float canisterDiff = 0.3f;

    /** canister 采样分布名，无单位，默认 uniform；仅 canister 模式生效，非法值回退 uniform。 */
    @SerializedName("canister_distribution")
    private String canisterDistribution = RVP_EnumSpreadDistribution.UNIFORM.getSerializedName();

    /** canister 采样形状名，无单位，默认 circle；仅 canister 模式生效，按 RVP_EnumSpreadShape.forCanister 选择可用形状。 */
    @SerializedName("canister_shape")
    private String canisterShape = RVP_EnumSpreadShape.CIRCLE.getSerializedName();

    /** 分层圆锥半角，单位度，默认 60；仅 {@code mode=stratified_cone} 时限制为 0～180。 */
    @SerializedName("cone_half_angle")
    private float coneHalfAngle = 60f;

    /**
     * 分层圆锥最大径向展开速度，单位格/Tick，默认 null（沿用 {@code launch_speed}）；
     * 仅 {@code mode=stratified_cone} 时生效，配置后允许低下落速度仍快速横向展开。
     */
    @SerializedName("cone_radial_speed")
    private Float coneRadialSpeed;

    /** 分层圆锥轴标记，无单位，默认 world_down；当前圆锥模式固定沿世界正下方向，其他配置值同样按 world_down 读取。 */
    @SerializedName("cone_axis")
    private String coneAxis = "world_down";

    /** 分层圆锥采样分布标记，无单位，默认 uniform_area；当前圆锥实现固定使用均匀立体角采样，配置此标记不切换算法。 */
    @SerializedName("radial_distribution")
    private String radialDistribution = "uniform_area";

    /**
     * 无单位。
     * 分层圆锥水平方位来源，默认 {@code golden_angle}；仅 {@code mode=stratified_cone} 时生效。
     * {@code golden_angle} 按子体序号使用黄金角分层，{@code spawn_radial} 使用子体最终出生位置
     * 相对当波释放中心的 X/Z 外向方向。未知值或 null 回退 {@code golden_angle}。
     */
    @SerializedName("cone_azimuth_mode")
    private String coneAzimuthMode = "golden_angle";

    /** 无单位；方位角分层内随机扰动比例，范围 0～1，默认 0；仅分层圆锥模式生效。 */
    @SerializedName("azimuth_jitter")
    private float azimuthJitter = 0f;

    /** 无单位；径向分层内随机扰动比例，范围 0～1，默认 0；仅分层圆锥模式生效。 */
    @SerializedName("radial_jitter")
    private float radialJitter = 0f;

    /**
     * 权威云水平径向方向扰动角，单位度，默认 {@code 0}；仅
     * {@code mode=cloud_radial_horizontal} 时生效。有限值限制为 {@code 0..90}，
     * 非有限值按 {@code 0}，确保扰动后的速度不会反向指回云心。
     */
    @SerializedName("cloud_direction_jitter")
    private float cloudDirectionJitter = 0f;

    /**
     * 无单位。
     * 权威云水平径向速度随机比例，默认 {@code 0}；仅
     * {@code mode=cloud_radial_horizontal} 时生效。每枚子体的 {@code launch_speed}
     * 独立乘以 {@code [1-value, 1+value]} 内的均匀随机倍率；有限值限制为
     * {@code 0..1}，非有限值按 {@code 0}。
     */
    @SerializedName("cloud_speed_jitter")
    private float cloudSpeedJitter = 0f;

    public boolean usesStratifiedCone() {
        return "stratified_cone".equalsIgnoreCase(mode);
    }

    public boolean usesCloudRadialHorizontal() {
        return "cloud_radial_horizontal".equalsIgnoreCase(mode);
    }

    public boolean usesCanister() {
        return "canister".equalsIgnoreCase(mode) || canisterDiff > 0f;
    }

    public float getBoxSpread() {
        return Math.max(boxSpread, 0f);
    }

    public int getCanisterType() {
        return Math.max(0, Math.min(canisterType, 2));
    }

    public float getCanisterDiff() {
        return Math.max(canisterDiff, 0f);
    }

    public RVP_EnumSpreadDistribution getCanisterDistribution() {
        return RVP_EnumSpreadDistribution.fromString(canisterDistribution);
    }

    public RVP_EnumSpreadShape getCanisterShape() {
        return RVP_EnumSpreadShape.forCanister(canisterShape);
    }

    public float getConeHalfAngle() {
        return Float.isFinite(coneHalfAngle) ? Math.max(0f, Math.min(coneHalfAngle, 180f)) : 60f;
    }

    public double resolveConeRadialSpeed(double fallbackSpeed) {
        if (coneRadialSpeed == null || !Float.isFinite(coneRadialSpeed)) {
            return Math.max(fallbackSpeed, 0.0D);
        }
        return Math.max(coneRadialSpeed, 0f);
    }

    public String getConeAxis() {
        return "world_down";
    }

    public String getRadialDistribution() {
        return "uniform_area";
    }

    public String getConeAzimuthMode() {
        return "spawn_radial".equalsIgnoreCase(coneAzimuthMode) ? "spawn_radial" : "golden_angle";
    }

    public float getAzimuthJitter() {
        return clampJitter(azimuthJitter);
    }

    public float getRadialJitter() {
        return clampJitter(radialJitter);
    }

    public float getCloudDirectionJitter() {
        return Float.isFinite(cloudDirectionJitter)
                ? Math.max(0f, Math.min(cloudDirectionJitter, 90f))
                : 0f;
    }

    public float getCloudSpeedJitter() {
        return clampJitter(cloudSpeedJitter);
    }

    private static float clampJitter(float value) {
        return Float.isFinite(value) ? Math.max(0f, Math.min(value, 1f)) : 0f;
    }
}
