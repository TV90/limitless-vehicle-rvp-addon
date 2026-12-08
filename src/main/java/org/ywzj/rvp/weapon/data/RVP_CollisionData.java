package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 直击伤害、伤害衰减、穿透与跳弹。JSON 键 {@code collision_data}。
 */
public class RVP_CollisionData {

    /** 直击伤害覆盖值，单位伤害点，默认 null；未配置时回退武器顶层 damage，仅实体直接命中结算使用。 */
    @SerializedName("direct_damage")
    private Float directDamage;

    /** 直击伤害的目标类别倍率，无单位，默认 null；缺省采用 RVP_DamageFactor.DEFAULT，仅实体直击结算使用。 */
    @SerializedName("direct_damage_factor")
    private RVP_DamageFactor directDamageFactor;

    /** 直击点燃配置，无单位，默认 null；仅命中生物或有效击穿载具时使用。 */
    @SerializedName("incendiary_data")
    private RVP_IncendiaryData incendiaryData;

    /** 直击与碰撞爆炸使用的衰减规则列表，无单位，默认空列表，null 同样视为空；距离规则相乘，入射角规则分段互斥且只作用于直击。 */
    @SerializedName("damage_decay")
    private List<RVP_DamageDecayRuleData> damageDecay = new ArrayList<>();

    /** 直击命中施加的药水条目，无单位，默认空列表，null 同样关闭；普通生物施加给本体，载具命中施加给乘员，条目各自配置时长与强度。 */
    @SerializedName("hit_potion_effects")
    private List<RVP_PotionEffectEntry> hitPotionEffects = new ArrayList<>();

    /** 允许穿透的生物命中次数，无单位，默认 0，负值按 0；实体命中路径消耗预算，0 不允许继续穿透生物。 */
    @SerializedName("living_penetration")
    private int livingPenetration = 0;

    /** 允许穿透的方块次数，无单位，默认 0，负值按 0；仅方块碰撞穿透路径消耗，0 不允许穿墙。 */
    @SerializedName("wall_penetration")
    private int wallPenetration = 0;

    /** 每次已完成穿透对后续命中的伤害保留倍率，无单位，默认 1，读取限制为 0.01～1；首次命中不衰减，仅穿透后生效。 */
    @SerializedName("penetration_damage_multiplier")
    private float penetrationDamageMultiplier = 1f;

    /** 每次穿透后的速度保留倍率，无单位，默认 1，读取限制为 0.01～1；成功穿透后缩放弹体速度，1 不减速。 */
    @SerializedName("penetration_speed_multiplier")
    private float penetrationSpeedMultiplier = 1f;

    /** 可用跳弹次数，无单位，默认 0，负值按 0；正值开启跳弹预算，方块及载具还需满足各自的硬度、角度与目标门控。 */
    @SerializedName("bounce")
    private int bounce = 0;

    /** 跳弹后速度保留倍率，无单位，默认 null，实际回退 0.6；有值时限制为 0.05～1，仅跳弹成功时生效。 */
    @SerializedName("bounce_strength")
    private Float bounceStrength;

    /** 首次跳弹后起爆倒计时，单位 Tick，默认 0，负值按 0；正值在跳弹后启动引信，0 不增加该定时引信。 */
    @SerializedName("bounce_fuse_tick")
    private int bounceFuseTick = 0;

    /** 跳弹所需的最小入射角，单位度，默认 0，读取限制为 0～90；0 不设角门槛，实际比较角还受被命中载具的入射角上界限制。 */
    @SerializedName("bounce_incidence_angle")
    private float bounceIncidenceAngle = 0f;

    /** 载具实体是否可触发跳弹，无单位，默认 false；开启后仍需有跳弹预算并通过角度判定，其他实体不因此启用跳弹。 */
    @SerializedName("bounce_on_vehicle")
    private boolean bounceOnVehicle = false;

    /** 允许方块跳弹的硬度下限，单位为方块 destroySpeed 值，默认 2.1，负值按 0；仅严格大于本值的方块可触发跳弹。 */
    @SerializedName("bounce_min_block_hardness")
    private float bounceMinBlockHardness = DEFAULT_BOUNCE_MIN_BLOCK_HARDNESS;

    /** 方块跳弹采用的默认硬度阈值。 */
    public static final float DEFAULT_BOUNCE_MIN_BLOCK_HARDNESS = 2.1f;

    public Float getDirectDamageOverride() {
        return directDamage;
    }

    public boolean hasDirectDamageOverride() {
        return directDamage != null;
    }

    public RVP_DamageFactor getDirectDamageFactor() {
        return directDamageFactor == null ? RVP_DamageFactor.DEFAULT : directDamageFactor;
    }

    @Nullable
    public RVP_IncendiaryData getIncendiaryData() {
        return incendiaryData;
    }

    public boolean hasDirectDamageFactor() {
        return directDamageFactor != null && directDamageFactor.isConfigured();
    }

    public List<RVP_DamageDecayRuleData> getDamageDecayRules() {
        if (damageDecay == null || damageDecay.isEmpty()) {
            return Collections.emptyList();
        }
        return damageDecay;
    }

    public boolean hasDamageDecay() {
        return !getDamageDecayRules().isEmpty();
    }

    /** 直击命中药水效果（只读快照，未配置返回空列表）。 */
    public List<RVP_PotionEffectEntry> getHitPotionEffects() {
        if (hitPotionEffects == null || hitPotionEffects.isEmpty()) {
            return Collections.emptyList();
        }
        return hitPotionEffects;
    }

    public boolean hasHitPotionEffects() {
        return !getHitPotionEffects().isEmpty();
    }

    public boolean isSpecified() {
        return directDamage != null || hasDirectDamageFactor() || incendiaryData != null || hasDamageDecay()
                || hasHitPotionEffects()
                || livingPenetration > 0 || wallPenetration > 0 || bounce > 0 || bounceFuseTick > 0
                || bounceStrength != null || bounceIncidenceAngle > 0f || bounceOnVehicle
                || penetrationDamageMultiplier > 0f && penetrationDamageMultiplier < 0.999f
                || penetrationSpeedMultiplier > 0f && penetrationSpeedMultiplier < 0.999f;
    }

    public int getLivingPenetration() {
        return Math.max(livingPenetration, 0);
    }

    public int getWallPenetration() {
        return Math.max(wallPenetration, 0);
    }

    public float getPenetrationDamageMultiplier() {
        return Mth.clamp(penetrationDamageMultiplier, 0.01f, 1f);
    }

    public float getPenetrationSpeedMultiplier() {
        return Mth.clamp(penetrationSpeedMultiplier, 0.01f, 1f);
    }

    public int getBounce() {
        return Math.max(bounce, 0);
    }

    public boolean hasBounceStrengthOverride() {
        return bounceStrength != null;
    }

    public float getBounceStrength() {
        if (bounceStrength != null) {
            return Mth.clamp(bounceStrength, 0.05f, 1f);
        }
        return 0.6f;
    }

    public int getBounceFuseTick() {
        return Math.max(bounceFuseTick, 0);
    }

    public float getBounceIncidenceAngle() {
        return Mth.clamp(bounceIncidenceAngle, 0f, 90f);
    }

    public boolean isBounceOnVehicle() {
        return bounceOnVehicle;
    }

    /** 方块硬度下限（{@code getDestroySpeed}）；仅严格大于该值的方块可触发跳弹。 */
    public float getBounceMinBlockHardness() {
        return Math.max(bounceMinBlockHardness, 0f);
    }
}
