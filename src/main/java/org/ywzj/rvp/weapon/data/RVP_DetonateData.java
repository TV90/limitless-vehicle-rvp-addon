package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import net.minecraft.util.Mth;
import java.util.List;
/**
 * 弹体落点效果：爆炸与自定义落点逻辑。JSON 键 {@code detonate_data}。
 *
 * <p>{@link #effectsBeforeExplosion} 控制火焰、药水云等自定义效果与 {@link #explosionData}
 * 的触发顺序。爆炸字段见 {@link RVP_Explosion}（继承本体 {@link org.ywzj.vehicle.vehicle.pojo.Explosion}）。</p>
 */
public class RVP_DetonateData {

    /** 自定义落点效果与爆炸的执行顺序开关，无单位，默认 true；true 先执行点火、药水等效果再爆炸，false 顺序相反，仅有相应效果时生效。 */
    @SerializedName("effects_before_explosion")
    private boolean effectsBeforeExplosion = true;

    /** 爆炸参数对象，无单位，默认 null；只有非空且 explode=true 才执行，字段语义见 RVP_Explosion。 */
    @SerializedName("explosion_data")
    private RVP_Explosion explosionData;

    /** 爆心烟幕。留空时不生成，配置后仅在实际爆炸结算时生成一次。 */
    @SerializedName("smoke_screen_data")
    private SmokeScreenData smokeScreenData;

    /** 选配的持续地面燃烧，仅在实际爆炸结算时创建一次。 */
    @SerializedName("napalm_data")
    private RVP_NapalmData napalmData;

    /** 方块点火参数对象，无单位，默认 null；非空且点火概率为正、命中类型开关允许时执行，不配置则不点火。 */
    @SerializedName("fire_data")
    private FireEffectData fireData;

    /** 区域药水云参数对象，无单位，默认 null；非空且 effect 为有效效果 ID 时生成 AreaEffectCloud，不配置则不生成。 */
    @SerializedName("potion_cloud_data")
    private PotionCloudEffectData potionCloudData;

    /** 直接施加药水效果的参数对象，无单位，默认 null；非空且 effect 为有效效果 ID 时作用于范围内目标，不生成药水云。 */
    @SerializedName("potion_effect_data")
    private PotionCloudEffectData potionEffectData;

    /** 落点放置方块参数对象，无单位，默认 null；非空且 block 为有效方块 ID 时执行，不配置则不放置。 */
    @SerializedName("place_block_data")
    private PlaceBlockEffectData placeBlockData;

    /** 落点闪电参数对象，无单位，默认 null；配置非空对象即尝试生成闪电，未配置时不生成。 */
    @SerializedName("lightning_data")
    private LightningEffectData lightningData;

    /** 范围内实体点燃参数对象，无单位，默认 null；非空且 seconds、radius 均为正时执行。 */
    @SerializedName("ignite_entity_data")
    private IgniteEntityEffectData igniteEntityData;

    /** 范围击退参数对象，无单位，默认 null；非空且 strength、radius 均为正时执行。 */
    @SerializedName("knockback_data")
    private KnockbackEffectData knockbackData;

    /** 清除落点附近可替换植物的参数对象，无单位，默认 null；非空且 radius 为正时执行。 */
    @SerializedName("clear_plants_data")
    private RadiusEffectData clearPlantsData;

    /** 大威力爆炸扩展参数对象，无单位，默认 null；非空且 enabled=true、存在有效效果时执行，null 访问时回退关闭的默认对象。 */
    @SerializedName("hbm_effect_data")
    private RVP_HbmEffectData hbmEffectData;

    /** 独立爆炸视觉列表，无单位，默认空列表；只有启用且类型有效的项发布，null 按空列表处理、空项滤除，不改变伤害和方块破坏。 */
    @SerializedName("visual_effect_data")
    private List<RVP_VisualEffectData> visualEffectData = List.of();

    public boolean isEffectsBeforeExplosion() {
        return effectsBeforeExplosion;
    }

    public RVP_Explosion getExplosionData() {
        return explosionData;
    }

    public boolean hasExplosion() {
        return explosionData != null && explosionData.explode;
    }

    public SmokeScreenData getSmokeScreenData() {
        return smokeScreenData;
    }

    public RVP_NapalmData getNapalmData() {
        return napalmData;
    }

    /** 是否配置了任意自定义落点效果（不含爆炸）。 */
    public boolean hasAnyEffect() {
        return hasFire() || hasPotionCloud() || hasPotionEffect() || hasPlaceBlock()
                || hasLightning() || hasIgniteEntity() || hasKnockback()
                || hasClearPlants();
    }

    public boolean hasFire() {
        return fireData != null && fireData.isActive();
    }

    public FireEffectData getFireData() {
        return fireData == null ? new FireEffectData() : fireData;
    }

    public boolean hasPotionCloud() {
        return potionCloudData != null && potionCloudData.isActive();
    }

    public PotionCloudEffectData getPotionCloudData() {
        return potionCloudData == null ? new PotionCloudEffectData() : potionCloudData;
    }

    public boolean hasPotionEffect() {
        return potionEffectData != null && potionEffectData.isActive();
    }

    public PotionCloudEffectData getPotionEffectData() {
        return potionEffectData == null ? new PotionCloudEffectData() : potionEffectData;
    }

    public boolean hasPlaceBlock() {
        return placeBlockData != null && placeBlockData.isActive();
    }

    public PlaceBlockEffectData getPlaceBlockData() {
        return placeBlockData == null ? new PlaceBlockEffectData() : placeBlockData;
    }

    public boolean hasLightning() {
        return lightningData != null && lightningData.isActive();
    }

    public LightningEffectData getLightningData() {
        return lightningData == null ? new LightningEffectData() : lightningData;
    }

    public boolean hasIgniteEntity() {
        return igniteEntityData != null && igniteEntityData.isActive();
    }

    public IgniteEntityEffectData getIgniteEntityData() {
        return igniteEntityData == null ? new IgniteEntityEffectData() : igniteEntityData;
    }

    public boolean hasKnockback() {
        return knockbackData != null && knockbackData.isActive();
    }

    public KnockbackEffectData getKnockbackData() {
        return knockbackData == null ? new KnockbackEffectData() : knockbackData;
    }

    public boolean hasClearPlants() {
        return clearPlantsData != null && clearPlantsData.isActive();
    }

    public RadiusEffectData getClearPlantsData() {
        return clearPlantsData == null ? new RadiusEffectData() : clearPlantsData;
    }

    public boolean hasHbmEffect() {
        return hbmEffectData != null && hbmEffectData.hasAnyEffect();
    }

    public RVP_HbmEffectData getHbmEffectData() {
        return hbmEffectData == null ? new RVP_HbmEffectData() : hbmEffectData;
    }

    /** 返回非空的只读快照，避免运行时修改反序列化后的武器配置。 */
    public List<RVP_VisualEffectData> getVisualEffectData() {
        if (visualEffectData == null || visualEffectData.isEmpty()) {
            return List.of();
        }
        return visualEffectData.stream().filter(java.util.Objects::nonNull).toList();
    }

    /** 炮弹爆炸生成的烟幕采用现有 RVP 烟幕实体及红外遮蔽。 */
    public static final class SmokeScreenData {
        /** 云团各轴的完整边长，单位格，默认 5；有限正数才会生成。 */
        @SerializedName("size")
        private float size = 5.0F;

        /** 爆炸后存活时长，单位 tick，默认 80；非正值关闭烟幕。 */
        @SerializedName("lifetime_tick")
        private int lifetimeTick = 80;

        public float getSize() {
            return size;
        }

        public int getLifetimeTick() {
            return lifetimeTick;
        }

        public boolean isActive() {
            return Float.isFinite(size) && size > 0.0F && lifetimeTick > 0;
        }
    }

    public static class FireEffectData {
        /** 方块点火的水平半径，单位格，默认 0，读取时最小为 0；点火效果启用后生效，0 仅尝试命中面相邻点。 */
        @SerializedName("radius")
        private int radius = 0;

        /** 每个候选方块的点火概率，无单位，默认 1，读取时限制为 0～1；原始值非正时点火效果不启用。 */
        @SerializedName("chance")
        private float chance = 1f;

        /** 灵魂火开关，无单位，默认 false；方块点火效果启用后选择灵魂火，否则使用普通火。 */
        @SerializedName("soul_fire")
        private boolean soulFire = false;

        /** 方块命中时执行点火的开关，无单位，默认 true；需同时配置有效点火效果。 */
        @SerializedName("on_block")
        private boolean onBlock = true;

        /** 实体命中时执行点火的开关，无单位，默认 true；需同时配置有效点火效果，在命中实体脚下扩散。 */
        @SerializedName("on_entity")
        private boolean onEntity = true;

        public boolean isActive() {
            return chance > 0f && (onBlock || onEntity);
        }

        public int getRadius() {
            return Math.max(radius, 0);
        }

        public float getChance() {
            return Mth.clamp(chance, 0f, 1f);
        }

        public boolean isSoulFire() {
            return soulFire;
        }

        public boolean isOnBlock() {
            return onBlock;
        }

        public boolean isOnEntity() {
            return onEntity;
        }
    }

  /**
     * 药水云与直接施加状态效果的共用字段；外层配置键决定执行路径，云寿命仅在药水云路径使用。
     */
    public static class PotionCloudEffectData {
        /** 药水效果资源 ID，无单位，默认空串；空白或未注册 ID 不生效，可省略 minecraft 命名空间，药水云和直接效果均使用。 */
        @SerializedName("effect")
        private String effect = "";

        /** 药水效果等级索引，无单位，默认 0（一级），读取时最小为 0；有效药水云或直接效果生效。 */
        @SerializedName("amplifier")
        private int amplifier = 0;

        /** 施加给实体的药水效果持续时间，单位 Tick，默认 100，读取时最小为 1；有效药水云或直接效果生效。 */
        @SerializedName("duration_ticks")
        private int durationTicks = 100;

        /** 药水云存在时间，单位 Tick，默认 200，读取时最小为 1；仅 potion_cloud_data 生成云时使用，不切换直接施加模式。 */
        @SerializedName("cloud_duration_ticks")
        private int cloudDurationTicks = 200;

        /** 药水作用半径，单位格，默认 3，读取时最小为 0.5；药水云用作云半径，直接效果用作目标收集范围。 */
        @SerializedName("radius")
        private float radius = 3f;

        /** 药水云每 Tick 的半径增量，单位格/Tick，默认 0；仅生成药水云时使用，正值扩张、负值收缩。 */
        @SerializedName("radius_per_tick")
        private float radiusPerTick = 0f;

        /** 直接施加药水的目标过滤名，无单位，默认 living；接受 all/living/players/hostile/non_allied，空白回退 living，药水云路径不读取此项。 */
        @SerializedName("targets")
        private String targets = "living";

        public boolean isActive() {
            return effect != null && !effect.isBlank();
        }

        public String getEffect() {
            return effect == null ? "" : effect.trim();
        }

        public int getAmplifier() {
            return Math.max(amplifier, 0);
        }

        public int getDurationTicks() {
            return Math.max(durationTicks, 1);
        }

        public int getCloudDurationTicks() {
            return Math.max(cloudDurationTicks, 1);
        }

        public float getRadius() {
            return Math.max(radius, 0.5f);
        }

        public float getRadiusPerTick() {
            return radiusPerTick;
        }

        public String getTargets() {
            return targets == null || targets.isBlank() ? "living" : targets.trim().toLowerCase();
        }
    }

    /** 在落点周围放置方块（骨粉、TNT 等）。 */
    public static class PlaceBlockEffectData {
        /** 放置方块的资源 ID，无单位，默认空串；空白或未注册 ID 不生效，可省略 minecraft 命名空间。 */
        @SerializedName("block")
        private String block = "";

        /** 放置方块的水平半径，单位格，默认 0，读取时最小为 0；有效放置效果中 0 只尝试落点。 */
        @SerializedName("radius")
        private int radius = 0;

        /** 每个候选位置的放置概率，无单位，默认 1，读取时限制为 0～1；有效放置效果中生效。 */
        @SerializedName("chance")
        private float chance = 1f;

        /** 方块替换模式，无单位，默认 air_only，null 回退 air_only；air_only 仅空气、replaceable 允许可替换方块、always 允许覆盖，其他值按空气条件处理。 */
        @SerializedName("replace_mode")
        private String replaceMode = "air_only";

        public boolean isActive() {
            return block != null && !block.isBlank();
        }

        public String getBlock() {
            return block == null ? "" : block.trim();
        }

        public int getRadius() {
            return Math.max(radius, 0);
        }

        public float getChance() {
            return Mth.clamp(chance, 0f, 1f);
        }

        public String getReplaceMode() {
            return replaceMode == null ? "air_only" : replaceMode.trim().toLowerCase();
        }
    }

    /** 在落点召唤闪电。 */
    public static class LightningEffectData {
        /** 闪电伤害开关，无单位，默认 true；配置 lightning_data 时决定闪电是否仅作视觉。 */
        @SerializedName("damage")
        private boolean damage = true;

        public boolean isActive() {
            return true;
        }

        public boolean dealsDamage() {
            return damage;
        }
    }

    public static class IgniteEntityEffectData extends RadiusEffectData {
        /** 实体着火时间，单位秒，默认 5；原始值为正且继承的 radius 为正时生效，访问值最小为 1。 */
        @SerializedName("seconds")
        private int seconds = 5;

        @Override
        public boolean isActive() {
            return seconds > 0 && super.isActive();
        }

        public int getSeconds() {
            return Math.max(seconds, 1);
        }
    }

    public static class KnockbackEffectData extends RadiusEffectData {
        /** 范围击退强度，单位格/Tick 的速度增量，默认 1.2；原始值为正且 radius 为正时生效，读取时最小为 0.05。 */
        @SerializedName("strength")
        private float strength = 1.2f;

        @Override
        public boolean isActive() {
            return strength > 0f && super.isActive();
        }

        public float getStrength() {
            return Math.max(strength, 0.05f);
        }
    }

    public static class RadiusEffectData {
        /** 范围效果半径，单位格，默认 3；原始值为正时效果启用，读取时最小为 0.5，供点燃、击退与植物清除使用。 */
        @SerializedName("radius")
        private float radius = 3f;

        /** 范围实体效果的目标过滤名，无单位，默认 living；空白回退 living，点燃和击退读取，植物清除不读取。 */
        @SerializedName("targets")
        private String targets = "living";

        public boolean isActive() {
            return radius > 0f;
        }

        public float getRadius() {
            return Math.max(radius, 0.5f);
        }

        public String getTargets() {
            return targets == null || targets.isBlank() ? "living" : targets.trim().toLowerCase();
        }
    }
}

