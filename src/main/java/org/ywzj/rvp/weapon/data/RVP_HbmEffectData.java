package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

public class RVP_HbmEffectData {

    /** 大威力爆炸扩展总开关，无单位，默认 false；开启且至少配置一种有效实际爆炸、视觉或附加效果时才执行。 */
    @SerializedName("enabled")
    private boolean enabled = false;

    /** 实际爆炸类型，无单位，默认 none，null 回退 none；enabled=true 时支持 HBM 的 vnt/nuclear，依赖对应模组及方法可用。 */
    @SerializedName("real_explosion")
    private String realExplosion = "none";

    /** 爆炸视觉预设名，无单位，默认 none，null 回退 none；enabled=true 时支持 shell/bomb/nuclear（nuke 同属核视觉），实际爆炸自带同类视觉时避免重复生成。 */
    @SerializedName("visual_preset")
    private String visualPreset = "none";

    /** 视觉尺寸倍率，无单位，默认 1，读取时最小为 0.1；启用有效视觉预设后生效，不直接改变伤害。 */
    @SerializedName("visual_scale")
    private float visualScale = 1.0f;

    /** 视觉密度倍率，无单位，默认 1，读取时限制为 0.1～1；启用有效视觉预设后生效，不直接改变伤害。 */
    @SerializedName("visual_density")
    private float visualDensity = 1.0f;

    /** 视觉后端，无单位，默认 auto；rvp 使用内置视觉，hbm 仅尝试 HBM，auto 优先 HBM 后回退内置，其他值及 null 回退 auto。 */
    @SerializedName("visual_backend")
    private String visualBackend = "auto";

    /** 内置 RVP 视觉音效开关，无单位，默认 true；使用 RVP 视觉后端时生效，核视觉还需 nuclear_sound=true。 */
    @SerializedName("visual_sound")
    private boolean visualSound = true;

    /** 请求抑制原生爆炸视觉的配置开关，无单位，默认 true；当前 getter 未见生产调用，实际抑制范围须按实现偏差核对。 */
    @SerializedName("suppress_native_explosion_effect")
    private boolean suppressNativeExplosionEffect = true;

    /** 内置核爆视觉音效开关，无单位，默认 true；仅 RVP 后端核视觉且 visual_sound=true 时生效。 */
    @SerializedName("nuclear_sound")
    private boolean nuclearSound = true;

    /** 内置核爆视觉闪光开关，无单位，默认 true；仅 RVP 后端核视觉生效。 */
    @SerializedName("nuclear_flash")
    private boolean nuclearFlash = true;

    /** 内置核爆视觉镜头震动开关，无单位，默认 true；仅 RVP 后端核视觉生效。 */
    @SerializedName("nuclear_shake")
    private boolean nuclearShake = true;

    /** 实际爆炸与视觉使用的效果当量参数，无单位，默认 0，读取时最小为 0；enabled=true 时按对应效果换算尺寸、范围或数量，VNT 尺寸至少 0.5，视觉当量至少 1。 */
    @SerializedName("effect_yield")
    private float effectYield = 0.0f;

    /** HBM 破片效果开关，无单位，默认 false；仅 enabled=true 且对应 HBM 功能可用时生效。 */
    @SerializedName("spawn_frag")
    private boolean spawnFrag = false;

    /** HBM 白磷效果开关，无单位，默认 false；仅 enabled=true 且对应 HBM 功能可用时生效。 */
    @SerializedName("white_phosphorus")
    private boolean whitePhosphorus = false;

    /** HBM 氯气云规模参数，无单位，默认 0，读取时最小为 0；enabled=true 且为正数、对应 HBM 功能可用时生效。 */
    @SerializedName("chlorine_yield")
    private float chlorineYield = 0.0f;

    /** HBM VNT 实际爆炸的方块破坏开关，无单位，默认 true；仅启用 vnt 实际爆炸时传给 HBM，不控制其他爆炸路径。 */
    @SerializedName("destroy_block")
    private boolean destroyBlock = true;

    public boolean isEnabled() {
        return enabled;
    }

    public String getRealExplosion() {
        return realExplosion == null ? "none" : realExplosion.trim();
    }

    public String getVisualPreset() {
        return visualPreset == null ? "none" : visualPreset.trim();
    }

    public float getEffectYield() {
        return Math.max(effectYield, 0.0f);
    }

    public float getVisualScale() {
        return Math.max(visualScale, 0.1f);
    }

    public float getVisualDensity() {
        return Math.max(0.1f, Math.min(visualDensity, 1.0f));
    }

    public String getVisualBackend() {
        String backend = visualBackend == null ? "auto" : visualBackend.trim().toLowerCase(java.util.Locale.ROOT);
        return switch (backend) {
            case "hbm", "rvp" -> backend;
            default -> "auto";
        };
    }

    public boolean isNuclearSound() {
        return nuclearSound;
    }

    public boolean isVisualSound() {
        return visualSound;
    }

    public boolean isSuppressNativeExplosionEffect() {
        return suppressNativeExplosionEffect;
    }

    public boolean isNuclearFlash() {
        return nuclearFlash;
    }

    public boolean isNuclearShake() {
        return nuclearShake;
    }

    public boolean isSpawnFrag() {
        return spawnFrag;
    }

    public boolean isWhitePhosphorus() {
        return whitePhosphorus;
    }

    public float getChlorineYield() {
        return Math.max(chlorineYield, 0.0f);
    }

    public boolean isDestroyBlock() {
        return destroyBlock;
    }

    public boolean hasRealExplosion() {
        return isEnabled() && !"none".equalsIgnoreCase(getRealExplosion());
    }

    public boolean hasVisualPreset() {
        return isEnabled() && !"none".equalsIgnoreCase(getVisualPreset());
    }

    public boolean hasFragEffect() {
        return isEnabled() && spawnFrag;
    }

    public boolean hasWhitePhosphorus() {
        return isEnabled() && whitePhosphorus;
    }

    public boolean hasChlorineEffect() {
        return isEnabled() && getChlorineYield() > 0.0f;
    }

    public boolean hasAnyEffect() {
        return hasRealExplosion() || hasVisualPreset()
                || hasFragEffect() || hasWhitePhosphorus() || hasChlorineEffect();
    }
}
