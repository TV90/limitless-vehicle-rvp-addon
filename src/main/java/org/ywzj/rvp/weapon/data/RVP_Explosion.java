package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import org.ywzj.vehicle.vehicle.pojo.Explosion;

/**
 * RVP 武器 {@code detonate_data.explosion_data}，继承载具包 {@link Explosion} 字段。
 *
 * <p>运行时引爆使用本体 {@link org.ywzj.vehicle.util.VehicleExplosion}。</p>
 */
public class RVP_Explosion extends Explosion {

    /**
     * RVP 核爆视觉开关，无单位，默认 false。有效爆炸启用后，按最后结算的爆炸半径
     * 显示本体风格蘑菇云与 HBM 冲击波，爆炸伤害及普通地形破坏由本对象的其他字段控制。
     */
    @SerializedName("rvp_nuclear_visual")
    private boolean rvpNuclearVisual;

    public boolean isRvpNuclearVisual() {
        return rvpNuclearVisual;
    }

    /**
     * 方块破坏半径（对生物杀伤半径 {@code radius} 之外独立可配，语义对齐 MCHeli 的 ExplosionBlock）：
     * <ul>
     *   <li>{@code null}（缺省）——继承 {@code radius}，破坏范围 = 杀伤范围（历史行为）；
     *   <li>{@code 0}——不破坏方块（{@code destroy_block=true} 时只伤人不破坏地形）；
     *   <li>{@code >0}——地形破坏使用独立半径，{@code radius} 只管对实体杀伤与视觉档位。
     *       超过 32 时能否分批处理取决于服务端配置，RVP 核爆视觉使用普通地形破坏。
     * </ul>
     * 仅在 {@code destroy_block=true} 时生效；不等、有效时引爆走"地形爆炸 + 杀伤爆炸"双爆炸路径。
     */
    @SerializedName("destroy_radius")
    private Float destroyRadius;

    /** {@code null} 表示未配置（继承 {@code radius}）。 */
    public Float getDestroyRadius() {
        return destroyRadius;
    }

    /**
     * 弹药爆炸对载具的伤害倍率（2026-09-20 拆分新增，武器侧参数；2026-10-12 支持按机型）：
     * 作用于本体核心距离衰减之后的爆炸伤害（面板 300 → 命中偏差衰减 270 → ×2 = 540）。
     * 仅对<b>载具目标</b>生效（经 {@code RVP_VehicleHurtScalingHandler} 爆炸分支按受击载具
     * 实体类型求值乘算，生物目标不乘）；与受击载具侧的 {@code vehicle_explosion_damage_factor}
     * （per-bone）独立相乘。两种 JSON 写法（经 {@link RVP_DamageFactorAdapter}，键名不变）：
     * <ul>
     *   <li>数字 {@code 2.0} —— 对所有载具统一 ×2（旧语义，等价 {@code vehicle_default}）；</li>
     *   <li>对象 {@code {"vehicle_default":1.0,"vehicles":{"ywzj_vehicle:rotary_wing_vehicle":2.0}}}
     *       —— 未命中 {@code vehicles} 的机型回退 {@code vehicle_default}。</li>
     * </ul>
     * 未写 / {@code null} / 数字 ≤0 = 1.0（不缩放）。
     */
    @JsonAdapter(RVP_DamageFactorAdapter.class)
    @SerializedName("explosion_damage_factor")
    private RVP_DamageFactor explosionDamageFactor;

    /** {@code null} 表示未配置（1.0，不缩放）。 */
    public RVP_DamageFactor getExplosionDamageFactor() {
        return explosionDamageFactor;
    }

    /**
     * 爆炸药水效果列表（2026-09-22 新增）：爆炸结算后对杀伤半径内 LivingEntity（含载具乘员）
     * 施加，时长按<b>离爆心距离线性衰减</b>——爆心 = {@code duration_ticks} 满时长，
     * 杀伤半径边缘 = 0（不足 20t 视为 0 不施加）。与直击药水
     * （{@code collision_data.hit_potion_effects}，满时长）独立；与
     * {@code detonate_data.potion_effect_data}（落点范围均匀时长）互补，互不替代。
     * 未配置 = 无爆炸药水（历史行为）。
     */
    @SerializedName("potion_effects")
    private java.util.List<RVP_PotionEffectEntry> potionEffects = new java.util.ArrayList<>();

    /** 爆炸药水效果（只读快照，未配置返回空列表）。 */
    public java.util.List<RVP_PotionEffectEntry> getPotionEffects() {
        if (potionEffects == null || potionEffects.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        return potionEffects;
    }

    /**
     * 自定义爆炸音效（2026-09-22）：音效事件 ID（如 {@code rvp:114514}，需在 sounds.json 注册）。
     * 配置后随默认爆炸视觉事件（preset_data 通道）下发客户端，替换按武器类别选择的
     * {@code mchr_explosion_*_near/far} 爆音（传播距离与音高抖动仍按原类别档案）。
     * 未配置 = 使用类别默认音色。
     */
    @SerializedName("explosion_sound")
    private String explosionSound;

    /** 自定义爆炸音效事件 ID（{@code null}/空白表示未配置）。 */
    public String getExplosionSound() {
        return explosionSound == null || explosionSound.isBlank() ? null : explosionSound.trim();
    }

    /**
     * [RVP] 爆心在水下时的爆炸伤害（2026-10-02，鱼雷专用，MCHeli {@code ExplosionInWater}
     * 语义对齐）：爆心方块为水时 {@code triggerExplosion} 改用本值替代 {@code damage}。
     * 适用于直击引爆、近炸引爆与寿终自爆（全部经同一参数解析点）。对实体（舰船/乘员）
     * 伤害不受水衰减；{@code explosion_damage_factor} 在水下组同样生效。
     * {@code null}（未配置）= 复用 {@code damage}。
     */
    @SerializedName("damage_in_water")
    private Float damageInWater;

    /**
     * [RVP] 爆心在水下时的爆炸杀伤半径（格）。{@code null}（未配置）= 复用 {@code radius}。
     * 注意：方块破坏不受本字段影响——原版水爆炸抗性 100 会天然吸收爆炸射线，水下基本
     * 炸不动固体方块（原版固有行为），鱼雷建议 {@code destroy_block: false}。
     */
    @SerializedName("radius_in_water")
    private Float radiusInWater;

    /** 爆心在水下时的爆炸伤害（{@code null} = 未配置，复用 {@code damage}）。 */
    public Float getDamageInWater() {
        return damageInWater;
    }

    /** 爆心在水下时的爆炸杀伤半径（{@code null} = 未配置，复用 {@code radius}）。 */
    public Float getRadiusInWater() {
        return radiusInWater;
    }

    public static RVP_Explosion disabled() {
        RVP_Explosion explosion = new RVP_Explosion();
        explosion.explode = false;
        return explosion;
    }
}

