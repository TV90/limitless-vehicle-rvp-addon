package org.ywzj.rvp.weapon.data;

import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/**
 * 一次爆炸视觉事件的通用数据配置。该类只描述公共配置，不包含任何客户端渲染类型。
 */
public final class RVP_VisualEffectData {

    /** 无单位；为 {@code true} 时启用该视觉；默认 {@code false}，且仅在 {@link #effectType} 合法时生效。 */
    @SerializedName("enabled")
    private boolean enabled = false;

    /** 无单位；效果类型资源 ID；默认空，仅作为客户端工厂类型，不得用于区分武器 ID。 */
    @SerializedName("effect_type")
    private String effectType = "";

    /** 无单位；客户端预设资源 ID；默认 {@code rvp:default}，工厂无法识别时由对应工厂回退。 */
    @SerializedName("preset")
    private String preset = "rvp:default";

    /** 无单位；视觉尺寸倍率；默认 {@code 1.0}，接受大于等于 {@code 0} 的有限值，不改变爆炸伤害与半径。 */
    @SerializedName("scale")
    private float scale = 1.0F;

    /** 无单位；服务端允许的视觉密度倍率；默认 {@code 1.0}，接受大于等于 {@code 0} 的有限值。 */
    @SerializedName("density")
    private float density = 1.0F;

    /** 持续时间（tick）；默认 {@code -1} 使用预设，非负值直接覆盖预设且不设人为上限。 */
    @SerializedName("duration_ticks")
    private int durationTicks = -1;

    /** 服务端广播距离（格）；默认 {@code 8192}，接受大于等于 {@code 0} 的有限值，不影响伤害范围。 */
    @SerializedName("broadcast_range")
    private double broadcastRange = 8192.0D;

    /** 无单位；是否允许客户端播放该视觉的声音；默认 {@code true}，客户端设置仍可关闭。 */
    @SerializedName("sound")
    private boolean sound = true;

    /** 无单位；是否允许客户端显示近距离闪光；默认 {@code true}，客户端无障碍设置仍可关闭。 */
    @SerializedName("flash")
    private boolean flash = true;

    /** 无单位；是否允许客户端施加镜头震动；默认 {@code true}，客户端设置仍可关闭或缩放。 */
    @SerializedName("shake")
    private boolean shake = true;

    /**
     * 无单位。
     * 视觉事件成功发布后是否屏蔽本体普通爆炸视觉；默认 {@code true}，不影响本体伤害与方块破坏。
     */
    @SerializedName("suppress_native_explosion_effect")
    private boolean suppressNativeExplosionEffect = true;

    /**
     * 无单位。
     * 为 true 时屏蔽 RVP 内置默认爆炸视觉（MCHR 风格，按爆炸半径自动计算），
     * 该武器改走本体 ywzj_vehicle 爆炸视觉；默认 {@code false}。
     * 该标记的读取不受 {@code enabled} 门控——本条目可以只作为屏蔽标记存在（无 effect_type）。
     */
    @SerializedName("suppress_rvp_default_explosion")
    private boolean suppressRvpDefaultExplosion = false;

    /**
     * 无单位。
     * 当前 schema 的实验性视觉行为配置；默认所有实验均关闭。仅显式配置的当前字段生效，
     * 为 {@code null} 或缺失时必须保持既有视觉行为。
     */
    @SerializedName("experimental")
    private RVP_VisualEffectExperimentalData experimental =
            new RVP_VisualEffectExperimentalData();

    /**
     * 无单位。
     * 与 {@link #preset} 所指预设使用相同 schema 的稀疏覆盖对象；默认空对象，仅由对应客户端工厂类型化校验。
     */
    @SerializedName("preset_data")
    private JsonObject presetData = new JsonObject();

    public boolean isEnabled() {
        return enabled;
    }

    public Optional<ResourceLocation> getEffectType() {
        return parseLocation(effectType);
    }

    public ResourceLocation getPreset() {
        return parseLocation(preset).orElseGet(() -> new ResourceLocation("rvp", "default"));
    }

    public float getScale() {
        return Float.isFinite(scale) ? Math.max(0.0F, scale) : 1.0F;
    }

    public float getDensity() {
        return Float.isFinite(density) ? Math.max(0.0F, density) : 1.0F;
    }

    public int getDurationTicks() {
        return durationTicks < 0 ? -1 : durationTicks;
    }

    public double getBroadcastRange() {
        // 调用非有限值回退：与字段默认值保持一致，避免旧配置写坏时把事件限制在极小范围。
        double finiteRange = Double.isFinite(broadcastRange) ? broadcastRange : 8192.0D;
        return Math.max(0.0D, finiteRange);
    }

    public boolean isSound() {
        return sound;
    }

    public boolean isFlash() {
        return flash;
    }

    public boolean isShake() {
        return shake;
    }

    /** 是否屏蔽 RVP 内置默认爆炸视觉（读取不受 enabled 门控）。 */
    public boolean isSuppressRvpDefaultExplosion() {
        return this.suppressRvpDefaultExplosion;
    }

    public boolean isSuppressNativeExplosionEffect() {
        return suppressNativeExplosionEffect;
    }

    /** 返回动态粒子预算实验开关；实验对象缺失或为 {@code null} 时安全回退为关闭。 */
    public boolean isExperimentalDynamicParticleBudget() {
        return experimental != null && experimental.isDynamicParticleBudget();
    }

    /** 返回独立副本，避免调用方修改武器数据模型中保存的 JSON 对象。 */
    public JsonObject copyPresetData() {
        return presetData == null ? new JsonObject() : presetData.deepCopy();
    }

    private static Optional<ResourceLocation> parseLocation(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(ResourceLocation.tryParse(value.trim()));
    }
}
