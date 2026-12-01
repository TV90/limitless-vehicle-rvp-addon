package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

/**
 * 引信参数。JSON 键 {@code fuse_data}；子弹、火箭、导弹、炸弹、布撒弹共用。
 */
public class RVP_FuseData {

    /** 定时引信的飞行时间，单位 Tick，默认 0，负值按 0；正值到时在当前位置起爆，0 不启用该引信。 */
    @SerializedName("delay_tick")
    private int delayTick = 0;

    /** 手动定距空爆开关，无单位，默认 false；完成有效测距后，沿弹道累计距离达到测距值加 airburst_offset 时起爆，与 AHEAD 自动装订独立。 */
    @SerializedName("programmable_airburst")
    private boolean programmableAirburst = false;

    /** AHEAD 自动可编程空爆开关，无单位，默认 false；仅 rvp:machinegun 的自动装订入口使用，不替代手动 programmable_airburst 开关。 */
    @SerializedName("ahead_enabled")
    private boolean aheadEnabled = false;

    /** AHEAD 预瞄点前的提前起爆距离，单位格（米），默认 3，负值按 0；自动装订时从解算航程减去本值，最终距离仍须通过测距上下限。 */
    @SerializedName("ahead_burst_offset_meters")
    private float aheadBurstOffsetMeters = 3f;

    /** AHEAD 自动装订是否必须有有效锁定解算，无单位，默认 true；false 时无预瞄解可回退当前命中点，仍需有效参考点和装订距离。 */
    @SerializedName("ahead_require_lock")
    private boolean aheadRequireLock = true;

    /** AHEAD 起爆点的最低离地高度，单位格（米），默认 0，负值按 0；0 不限制，低于正阈值时取消此次自动空爆并继续飞行或碰撞。 */
    @SerializedName("ahead_min_ground_clearance")
    private float aheadMinGroundClearance = 0f;

    /** 手动定距空爆相对测距值的附加航程，单位格（米），默认 3，负值按 0；仅有效手动测距与对应空爆链路使用。 */
    @SerializedName("airburst_offset")
    private float airburstOffset = 3f;

    /** 允许装订的测距下限，单位格（米），默认 5，负值按 0；手动测距与 AHEAD 共用，AHEAD 装订距离须严格大于本值。 */
    @SerializedName("airburst_measure_min")
    private int airburstMeasureMin = 5;

    /** 允许装订的测距上限，单位格（米），默认 300，非正值回退 300；手动测距与 AHEAD 共用，AHEAD 装订距离须严格小于本值。 */
    @SerializedName("airburst_measure_max")
    private int airburstMeasureMax = 300;

    /** 手动可编程空爆是否允许对实体碰撞箱测距，无单位，默认 true；false 时仅保留方块测距，不改变 AHEAD 自动目标解算。 */
    @SerializedName("airburst_measure_entities")
    private boolean airburstMeasureEntities = true;

    /** 定距空爆专用爆炸伤害，单位伤害点，默认 null，回退 detonate_data.explosion_data.damage；非 null 时直接覆盖对应空爆伤害。 */
    @SerializedName("airburst_explosion_damage")
    private Float airburstExplosionDamage;

    /** 定距空爆专用爆炸半径，单位格，默认 null，回退 detonate_data.explosion_data.radius；非 null 时直接覆盖对应空爆半径。 */
    @SerializedName("airburst_explosion_radius")
    private Float airburstExplosionRadius;

    /** 实体近炸的最早启用飞行时间，单位 Tick，默认 -1；负值不增加解保限制，非负值在到时后才允许相应近炸检测。 */
    @SerializedName("proximity_fuse_tick")
    private int proximityFuseTick = -1;

    /** 普通近炸目标的最低离地高度检查深度，单位格，默认 20，负值按 0；近地或该深度内有实心方块时拒绝触发，反鱼雷模式跳过该门控。 */
    @SerializedName("proximity_fuse_height")
    private int proximityFuseHeight = 20;

    /** 反鱼雷近炸开关，无单位，默认 false；有效近炸半径为正时生效，只允许鱼雷弹体触发并跳过普通近地保护，不允许其他实体触发。 */
    @SerializedName("proximity_fuse_anti_torpedo")
    private boolean proximityFuseAntiTorpedo = false;

    /** 本组近炸检测半径，单位格（米），默认 0，负值按 0；为正时优先使用本值，否则武器解析仍可回退爆炸组已启用的近炸半径。 */
    @SerializedName("proximity_radius")
    private float proximityRadius = 0f;

    /** 针对导弹、火箭、炸弹、鱼雷目标的近炸半径倍率，无单位，默认 1，读取时至少为 1；仅有效近炸检测且命中这些 RVP 弹药类别时放大，不改变伤害。 */
    @SerializedName("proximity_radius_ammo_factor")
    private float proximityRadiusAmmoFactor = 1.0f;

    /**
     * 对弹药目标的近炸半径倍率（见 {@link #proximityRadiusAmmoFactor} 字段注释）。
     * 仅支持放大：写入 &lt;1 的值一律按 {@code 1.0} 生效（探测盒第一遍查询需保持旧版
     * 载具行为逐位一致，故不支持缩小语义）。
     */
    public float getProximityRadiusAmmoFactor() {
        return Math.max(1.0f, proximityRadiusAmmoFactor);
    }

    /** 反鱼雷近炸引信开关（见 {@link #proximityFuseAntiTorpedo} 字段注释）。 */
    public boolean isProximityFuseAntiTorpedo() {
        return proximityFuseAntiTorpedo;
    }

    /** 近炸是否仅允许当前有效雷达锁定目标触发，无单位，默认 false；有效近炸检测中使用手动或外置雷达锁口径，TWS 和导引头自锁不算。 */
    @SerializedName("proximity_fuse_require_radar_lock")
    private boolean proximityFuseRequireRadarLock = false;

    /** 近地引信的检测高度，单位格，默认 0，非有限值或负值按 0；正值时沿世界 -Y 检测可碰撞方块、忽略流体，并受解保时间限制。 */
    @SerializedName("ground_proximity_fuse_distance")
    private float groundProximityFuseDistance = 0f;

    /** 近地引信的解保时间，单位 Tick，默认 0，负值按 0；仅 ground_proximity_fuse_distance 为正时生效，0 允许出生后立即检测。 */
    @SerializedName("ground_proximity_fuse_arm_tick")
    private int groundProximityFuseArmTick = 0;

    /** 攻顶引信开关，无单位，默认 false；开启后在弹体正下方世界 -Y 半锥中检测实体，满足解保、距离与视场条件后进入起爆或智能引信流程。 */
    @SerializedName("top_attack_fuse_enabled")
    private boolean topAttackFuseEnabled = false;

    /** 攻顶引信向正下方的最大检测距离，单位格（米），默认 6，负值按 0；仅攻顶引信启用后生效。 */
    @SerializedName("top_attack_fuse_distance")
    private float topAttackFuseDistance = 6f;

    /** 攻顶引信的检测半锥角，单位度，默认 25，负值按 0；仅攻顶引信启用后限制目标相对世界正下方向的偏角。 */
    @SerializedName("top_attack_fuse_fov")
    private float topAttackFuseFov = 25f;

    /** 普通攻顶引信探测成功到起爆的延迟，单位 Tick，默认 0，负值按 0；0 立即触发，智能引信接管时由目标到达条件决定起爆。 */
    @SerializedName("top_attack_fuse_delay_tick")
    private int topAttackFuseDelayTick = 0;

    /** 攻顶引信的最早启用飞行时间，单位 Tick，默认 0，负值按 0；仅攻顶引信启用时生效，0 不额外等待。 */
    @SerializedName("top_attack_fuse_arm_tick")
    private int topAttackFuseArmTick = 0;

    /** 智能攻顶引信开关，无单位，默认 true；仅攻顶探测命中后生效，改飞向检测目标上方的选定点并在到达后起爆。 */
    @SerializedName("top_attack_smart_enabled")
    private boolean topAttackSmartEnabled = true;

    /** 智能攻顶目标点的水平随机半径，单位格（米），默认 0.5，负值按 0；仅智能攻顶引信选定目标点时使用。 */
    @SerializedName("top_attack_smart_target_radius")
    private float topAttackSmartTargetRadius = 0.5f;

    /** 智能攻顶引信的水平到达距离，单位格（米），默认 0.5，负值按 0；须与垂直到达条件同时满足后起爆。 */
    @SerializedName("top_attack_smart_arrive_horizontal")
    private float topAttackSmartArriveHorizontal = 0.5f;

    /** 智能攻顶引信的垂直到达距离，单位格（米），默认 1，负值按 0；仅智能引信接管后与水平到达条件同时判定。 */
    @SerializedName("top_attack_smart_arrive_vertical")
    private float topAttackSmartArriveVertical = 1.0f;

    /** 近炸选中实体的直接伤害覆盖值，单位伤害点，默认 null，实际回退 0，显式负值按 0；仅对应实体近炸命中结算使用。 */
    @SerializedName("proximity_fuse_damage")
    private Float proximityFuseDamage;

    /** 实体近炸的专用爆炸伤害，单位伤害点，默认 null，回退 detonate_data.explosion_data.damage；非 null 时覆盖对应近炸爆炸伤害。 */
    @SerializedName("proximity_fuse_explosion_damage")
    private Float proximityFuseExplosionDamage;

    /** 实体近炸的专用爆炸半径，单位格，默认 null，回退 detonate_data.explosion_data.radius；非 null 时覆盖对应近炸爆炸半径。 */
    @SerializedName("proximity_fuse_explosion_radius")
    private Float proximityFuseExplosionRadius;

    /** 弹体寿命耗尽时是否起爆，无单位，默认 false；true 进入寿终爆炸链，false 仅消失，实际寿命由武器 life 配置。 */
    @SerializedName("detonate_on_life_end")
    private boolean detonateOnLifeEnd = false;

    /** 实体碰撞与实体近炸的安全时间覆盖值，单位 Tick，默认 null；缺省导弹 3、炸弹 20、其他 0，Gunner 垂发至少 10；显式值负数按 0，可覆盖类型默认值。 */
    @SerializedName("entity_collision_safe_tick")
    private Integer entityCollisionSafeTick;

    public int getDelayTick() {
        return Math.max(delayTick, 0);
    }

    public boolean isProgrammableAirburst() {
        return programmableAirburst;
    }

    public boolean isAheadEnabled() {
        return aheadEnabled;
    }

    public float getAheadBurstOffsetMeters() {
        return Math.max(aheadBurstOffsetMeters, 0f);
    }

    public boolean isAheadRequireLock() {
        return aheadRequireLock;
    }

    public float getAheadMinGroundClearance() {
        return Math.max(aheadMinGroundClearance, 0f);
    }

    public float getAirburstOffset() {
        return Math.max(airburstOffset, 0f);
    }

    public int getAirburstMeasureMin() {
        return Math.max(airburstMeasureMin, 0);
    }

    public int getAirburstMeasureMax() {
        return airburstMeasureMax > 0 ? airburstMeasureMax : 300;
    }

    /** 当前弹种是否允许以实体碰撞箱入射点装订定距空爆。 */
    public boolean isAirburstMeasureEntities() {
        return airburstMeasureEntities;
    }

    public Float getAirburstExplosionDamage() {
        return airburstExplosionDamage;
    }

    public boolean hasAirburstExplosionDamageOverride() {
        return airburstExplosionDamage != null;
    }

    public Float getAirburstExplosionRadius() {
        return airburstExplosionRadius;
    }

    public boolean hasAirburstExplosionRadiusOverride() {
        return airburstExplosionRadius != null;
    }

    public int getProximityFuseTick() {
        return proximityFuseTick;
    }

    public boolean isTopAttackFuseEnabled() {
        return topAttackFuseEnabled;
    }

    public float getTopAttackFuseDistance() {
        return Math.max(topAttackFuseDistance, 0f);
    }

    public float getTopAttackFuseFov() {
        return Math.max(topAttackFuseFov, 0f);
    }

    public int getTopAttackFuseDelayTick() {
        return Math.max(topAttackFuseDelayTick, 0);
    }

    public int getTopAttackFuseArmTick() {
        return Math.max(topAttackFuseArmTick, 0);
    }

    public boolean isTopAttackSmartEnabled() {
        return topAttackSmartEnabled;
    }

    public float getTopAttackSmartTargetRadius() {
        return Math.max(topAttackSmartTargetRadius, 0f);
    }

    public float getTopAttackSmartArriveHorizontal() {
        return Math.max(topAttackSmartArriveHorizontal, 0f);
    }

    public float getTopAttackSmartArriveVertical() {
        return Math.max(topAttackSmartArriveVertical, 0f);
    }

    public int getProximityFuseHeight() {
        return Math.max(proximityFuseHeight, 0);
    }

    /** 近炸引信是否要求目标为当前有效雷达锁定目标（SARH 照射口径）；默认 {@code false}。 */
    public boolean isProximityFuseRequireRadarLock() {
        return proximityFuseRequireRadarLock;
    }

    public float getProximityRadius() {
        return Math.max(proximityRadius, 0f);
    }

    public float getGroundProximityFuseDistance() {
        return Float.isFinite(groundProximityFuseDistance)
                ? Math.max(groundProximityFuseDistance, 0f)
                : 0f;
    }

    public int getGroundProximityFuseArmTick() {
        return Math.max(groundProximityFuseArmTick, 0);
    }

    public Float getProximityFuseDamageOverride() {
        return proximityFuseDamage;
    }

    public float getProximityFuseDamage() {
        return proximityFuseDamage == null ? 0f : Math.max(proximityFuseDamage, 0f);
    }

    public boolean hasProximityFuseDamageOverride() {
        return proximityFuseDamage != null;
    }

    public Float getProximityFuseExplosionDamage() {
        return proximityFuseExplosionDamage;
    }

    public boolean hasProximityFuseExplosionDamageOverride() {
        return proximityFuseExplosionDamage != null;
    }

    public Float getProximityFuseExplosionRadius() {
        return proximityFuseExplosionRadius;
    }

    public boolean hasProximityFuseExplosionRadiusOverride() {
        return proximityFuseExplosionRadius != null;
    }

    public boolean isDetonateOnLifeEnd() {
        return detonateOnLifeEnd;
    }

    public boolean hasEntityCollisionSafeTickOverride() {
        return entityCollisionSafeTick != null;
    }

    public int getEntityCollisionSafeTick() {
        return entityCollisionSafeTick == null ? 0 : Math.max(entityCollisionSafeTick, 0);
    }
}
