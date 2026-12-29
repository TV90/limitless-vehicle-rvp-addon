package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;

/**
 * 开火、点射、霰弹与过热配置。JSON 键 {@code fire_data}。
 */
public class RVP_FireData {

    /** 单发武器的快速弹架，默认不启用，容量单位发，时间单位 tick；载具槽位可覆盖。 */
    @SerializedName("ready_rack")
    private org.ywzj.rvp.config.RVP_ReadyRackConfig readyRack;

    public org.ywzj.rvp.config.RVP_ReadyRackConfig getReadyRack() { return readyRack; }

    /** 发射锁定门开关，无单位，默认 true；仅需要导引头锁定的发射段检查有效目标，不替代各制导类型自身的目标或照射条件。 */
    @SerializedName("require_lock")
    private boolean requireLock = true;

    /** 开火模式，无单位，默认 FULL_AUTO，null 同样回退该模式；控制扳机、点射、蓄力及转管的发射节奏。 */
    @SerializedName("fire_mode")
    @JsonAdapter(RVP_EnumFireModeAdapter.class)
    private RVP_EnumFireMode fireMode = RVP_EnumFireMode.FULL_AUTO;

    /** 发射角散布覆盖值，单位度，默认 null；有值时优先于武器顶层 inaccuracy，实际散布的负值按 0。 */
    @SerializedName("spread")
    private Float spread;

    /** 机枪动态散布起始值，单位度，默认 null（按 spread 上限的十分之一解析）；仅 rvp:machinegun 生效，有值时限制在 0 与 spread 上限之间。 */
    @SerializedName("spread_min")
    private Float spreadMin;

    /** 机枪每次成功出弹增加的散布比例，单位为 spread 与 spread_min 差值的百分比/发，默认 10，负值按 0；仅 rvp:machinegun 生效，10 表示连射 10 发涨到 spread 上限。 */
    @SerializedName("spread_growth")
    private float spreadGrowth = 10f;

    /** 机枪停火后每秒恢复的散布比例，单位为 spread 与 spread_min 差值的百分比/秒，默认 30，负值按 0；仅 rvp:machinegun 生效，恢复期间保留中间精度供下一发使用。 */
    @SerializedName("spread_recovery")
    private float spreadRecovery = 30f;

    /** 机枪停火后开始恢复精度前的延迟，单位 Tick，默认 6，负值按 0；仅 rvp:machinegun 生效，停火超过该延迟才按 spread_recovery 逐步恢复。 */
    @SerializedName("spread_recovery_delay")
    private int spreadRecoveryDelay = 6;

    /** 每轮点射发数，无单位，默认 1，读取时至少为 1；仅 BURST 模式生效，轮内仍按 shoot_interval 间隔发射。 */
    @SerializedName("burst_count")
    private int burstCount = 1;

    /** 点射轮间暂停时间，单位毫秒，默认 0，负值按 0；仅 BURST 模式在一轮结束后生效。 */
    @SerializedName("burst_delay")
    private long burstDelay = 0L;

    /** 蓄力或转管达到满状态所需时间，单位 Tick，默认 10，负值按 0；CHARGE、MINIGUN、RAILGUN 使用，0 表示不等待蓄力。 */
    @SerializedName("charge_tick")
    private int chargeTick = 10;

    /** 满蓄力或满转速退回零所需时间，单位 Tick，默认 2，读取时至少为 1；停止对应蓄力或转管输入后生效。 */
    @SerializedName("charge_decay_tick")
    private int chargeDecayTick = 2;

    /** 满蓄力时伤害与初速的倍率，无单位，默认 1，负值按 0；蓄力/转速比例在 1 与本值间插值，值不大于 1 时不放大。 */
    @SerializedName("charge_power_scale")
    private float chargePowerScale = 1f;

    /** 每次成功射击增加的热量，单位热量点，默认 0，负值按 0；武器级 max_heat_count 为正且未被载具级过热配置覆盖时生效。 */
    @SerializedName("heat_count")
    private int heatCount = 0;

    /** 武器级过热阈值，单位热量点，默认 0，负值按 0；0 关闭武器级过热，载具级配置存在时优先采用载具配置。 */
    @SerializedName("max_heat_count")
    private int maxHeatCount = 0;

    /** 达到过热阈值时额外追加的热量，单位热量点，默认 30，负值按 0；仅当前过热配置启用时生效。 */
    @SerializedName("overheat_extra_heat")
    private int overheatExtraHeat = 30;

    /** 过热提示的默认翻译键或文本，无单位，默认 null（读取为空串）；过热启用时使用，空值可回退中文文案或默认“过热”。 */
    @SerializedName("heat_label")
    private String heatLabel;

    /** 过热提示的中文翻译键或文本，无单位，默认 null（读取为空串）；中文界面使用，空值回退 heat_label。 */
    @SerializedName("heat_label_CN")
    private String heatLabelCn;

    /** 停火冷却加速量，单位为每停火一秒增加的热量点/Tick，默认 0，负值按 0；停火超过 20 Tick 后生效，最终冷却速度封顶 20 热量点/Tick。 */
    @SerializedName("heat_decay_accel")
    private double heatDecayAccel = 0.0;

    /** 允许发射的最大离轴角，单位度，默认 null（不增加此发射限制）；有值时负值按 0，并在发射前对发射方向检查。 */
    @SerializedName("max_off_axis_shoot_angle")
    private Integer maxOffAxisShootAngle;

    /** 霰弹单批弹丸数，无单位，默认 0；读取数量至少为 1，原始值大于 1 才启用霰弹散布，实际总数还乘 canister_burst_count。 */
    @SerializedName("canister_count")
    private int canisterCount = 0;

    /** 霰弹散布方式，无单位，默认 1，读取限制为 0～2；0 使用出生位置散布，1 使用角度散布，2 还读取分批延时参数。 */
    @SerializedName("canister_type")
    private int canisterType = 1;

    /** 霰弹采样分布，无单位，默认 uniform；仅霰弹散布生效，null 或未知值回退枚举默认分布。 */
    @SerializedName("canister_distribution")
    private String canisterDistribution = RVP_EnumSpreadDistribution.UNIFORM.getSerializedName();

    /** 霰弹散布轮廓，无单位，默认 circle；仅霰弹采样生效，不支持的形状由霰弹形状解析器回退。 */
    @SerializedName("canister_shape")
    private String canisterShape = RVP_EnumSpreadShape.CIRCLE.getSerializedName();

    /** 霰弹散布幅度，默认 0.3，负值按 0；canister_type 为 0 时单位格，为 1 或 2 时单位度，仅启用霰弹散布时生效。 */
    @SerializedName("canister_diff")
    private float canisterDiff = 0.3f;

    /**
     * 霰弹分批延时参数，约定单位 Tick，默认 0，负值按 0；仅 canister_type 为 2 且值为正时读取。
     * 当前调用方将本值用于弹丸出生点前移，与延时约定不一致，实际语义待核对，见 docs/README.md 的待核对实现偏差。
     */
    @SerializedName("canister_burst_delay_time")
    private float canisterBurstDelayTime = 0f;

    /**
     * 霰弹批次数，无单位，默认 1，读取时至少为 1；与 canister_count 共同决定发射数量。
     * 当前实现将两者相乘后在同一次发射生成，分批时序与 canister_burst_delay_time 的约定一并待核对。
     */
    @SerializedName("canister_burst_count")
    private int canisterBurstCount = 1;

    /**
     * 载具原地自爆开关，无单位，默认 false；仅 rvp:bomb 生效。
     * true 时消耗一枚弹药并使用该武器战斗部终结当前载具；RVP 部署实例先回传真玩家，
     * 普通有人载具不保护乘员。回传失败时不消耗弹药、不启动冷却、不起爆。
     */
    @SerializedName("self_destruct_vehicle")
    private boolean selfDestructVehicle = false;

    /**
     * 载具被击毁时是否引爆这枚自爆炸弹，无单位，默认 false；仅 {@code rvp:bomb} 生效。
     * true 时载具被其他伤害打爆后，服务端按本武器战斗部在原位补一次爆炸；不消耗弹药、
     * 不回传乘客，也不参与主动自爆的冷却与热量结算。
     */
    @SerializedName("self_destruct_on_vehicle_destroy")
    private boolean selfDestructOnVehicleDestroy = false;

    public RVP_EnumFireMode getFireMode() {
        return fireMode == null ? RVP_EnumFireMode.FULL_AUTO : fireMode;
    }

    public boolean isRequireLock() {
        return requireLock;
    }

    public int getChargeTick() {
        return Math.max(chargeTick, 0);
    }

    public float getChargePowerScale() {
        return Math.max(chargePowerScale, 0f);
    }

    public int getChargeDecayTick() {
        return Math.max(chargeDecayTick, 1);
    }

    public int getHeatCount() {
        return Math.max(heatCount, 0);
    }

    public int getMaxHeatCount() {
        return Math.max(maxHeatCount, 0);
    }

    public int getOverheatExtraHeat() {
        return Math.max(overheatExtraHeat, 0);
    }

    public String getHeatLabel() {
        return heatLabel == null ? "" : heatLabel.trim();
    }

    public String getHeatLabelCn() {
        return heatLabelCn == null ? "" : heatLabelCn.trim();
    }

    public double getHeatDecayAccel() {
        return Math.max(heatDecayAccel, 0.0);
    }

    public Integer getMaxOffAxisShootAngle() {
        if (maxOffAxisShootAngle == null) {
            return null;
        }
        return Math.max(maxOffAxisShootAngle, 0);
    }

    public int getCanisterCount() {
        return Math.max(canisterCount, 1);
    }

    public Float getSpreadOverride() {
        return spread;
    }

    public boolean hasSpreadOverride() {
        return spread != null;
    }

    /** 解析机枪动态散布下限：spread_min 为空时取散布上限的十分之一，有值时限制在 0 与上限之间。 */
    public float resolveSpreadMin(float spreadUpper) {
        float upper = Math.max(spreadUpper, 0f);
        if (spreadMin == null) {
            return upper * 0.1f;
        }
        return Math.max(0f, Math.min(spreadMin, upper));
    }

    public float getSpreadGrowth() {
        return Math.max(spreadGrowth, 0f);
    }

    public float getSpreadRecovery() {
        return Math.max(spreadRecovery, 0f);
    }

    public int getSpreadRecoveryDelay() {
        return Math.max(spreadRecoveryDelay, 0);
    }

    public boolean isCanister() {
        return canisterCount > 1;
    }

    public int getCanisterType() {
        return Math.max(0, Math.min(canisterType, 2));
    }

    public RVP_EnumSpreadDistribution getCanisterDistribution() {
        return RVP_EnumSpreadDistribution.fromString(canisterDistribution);
    }

    public RVP_EnumSpreadShape getCanisterShape() {
        return RVP_EnumSpreadShape.forCanister(canisterShape);
    }

    public float getCanisterDiff() {
        return Math.max(canisterDiff, 0f);
    }

    public float getCanisterBurstDelayTime() {
        return Math.max(canisterBurstDelayTime, 0f);
    }

    public int getCanisterBurstCount() {
        return Math.max(canisterBurstCount, 1);
    }

    public int getBurstCount() {
        return Math.max(burstCount, 1);
    }

    public long getBurstDelay() {
        return Math.max(burstDelay, 0L);
    }

    /** 是否请求通过 rvp:bomb 终结当前部署载具。 */
    public boolean isSelfDestructVehicle() {
        return selfDestructVehicle;
    }

    /** 载具被击毁时是否按本武器战斗部补发自爆。 */
    public boolean isSelfDestructOnVehicleDestroy() {
        return selfDestructOnVehicleDestroy;
    }
}
