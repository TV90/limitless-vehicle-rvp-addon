package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 可部署（待发）弹体配置。JSON 键 {@code deployment_data}（写在武器 JSON 顶层）。
 *
 * <p>默认 {@code null}（未启用），仅 {@link org.ywzj.rvp.entity.projectile.RVP_BombEntity} 读取；
 * {@code enabled=false} 或未配置时炸弹保持原有碰撞起爆行为，其他弹种不读取本对象。</p>
 */
public class RVP_DeploymentData {

    /** 总开关，无单位，默认 false；仅 true 时其余部署字段对 RVP_BombEntity 生效，false 时逐项保持原炸弹行为。 */
    @SerializedName("enabled")
    private boolean enabled = false;

    /** 吸附方块开关，无单位，默认 true；启用后撞方块不再起爆或消失，改在命中面外移约 0.05 格处停住进入已部署态，仅部署总开关启用后生效。 */
    @SerializedName("stick_to_block")
    private boolean stickToBlock = true;

    /** 吸附载具开关，无单位，默认 true；启用后飞行段撞到载具（含分件 PartEntity）不再起爆、不结算直击伤害，改为附着宿主并跟随移动，仅部署总开关启用后生效。 */
    @SerializedName("stick_to_vehicle")
    private boolean stickToVehicle = true;

    /** 部署后的武装等待时间，单位 Tick，默认 0，负值按 0；进入已部署态后经过该 Tick 数才允许接近触发，遥控起爆不受此限。 */
    @SerializedName("arm_ticks")
    private int armTicks = 0;

    /** 接近触发开关，无单位，默认 false；已武装且 trigger_radius 为正时每服务端 Tick 检测附近目标，仅部署总开关启用后生效。 */
    @SerializedName("proximity_trigger")
    private boolean proximityTrigger = false;

    /** 接近触发半径，单位格，默认 0，负值或非有限值按 0；仅在 proximity_trigger=true 且值大于 0 时参与实体搜索，0 表示不触发。 */
    @SerializedName("trigger_radius")
    private float triggerRadius = 0f;

    /** 接近触发目标名列表，无单位，默认 ["living","vehicle"]；living=LivingEntity（不含载具），vehicle=AbstractVehicle 碰撞根，未知值忽略，空列表不触发任何目标；仅 proximity_trigger 启用时读取。 */
    @SerializedName("trigger_targets")
    private List<String> triggerTargets = List.of("living", "vehicle");

    /** 己方免疫开关，无单位，默认 true；true 时接近触发忽略 owner 本身、owner 当前乘坐载具及弹体发射载具，仅 proximity_trigger 启用时读取。 */
    @SerializedName("owner_immune")
    private boolean ownerImmune = true;

    /** 出生即部署开关，无单位，默认 false；true 时服务端首个 Tick 直接把炸弹置为已部署态（不依赖落地命中），仅部署总开关启用后生效。 */
    @SerializedName("deploy_on_spawn")
    private boolean deployOnSpawn = false;

    /**
     * 爆炸殉爆开关，无单位，默认 false；仅部署总开关启用且本字段为 true 时生效：
     * 该武器弹体（RVP_BombEntity）在服务端结算真实爆炸后，会把爆炸实际半径内其他处于已部署待发态、
     * 且同样开启本开关的 RVP_BombEntity 入队，延迟 2 Tick 后依次走各自原生起爆链；其自身处于待发态时
     * 也会被其他开启本开关的待发弹殉爆。未配置或 false 时保持原有行为，不影响 RVP 其他弹药。
     */
    @SerializedName("chain_detonation")
    private boolean chainDetonation = false;

    /** 部署总开关（见 {@code enabled} 字段注释）。 */
    public boolean isEnabled() {
        return enabled;
    }

    /** 是否在撞方块时停住部署（见 {@code stick_to_block} 字段注释）。 */
    public boolean isStickToBlock() {
        return stickToBlock;
    }

    /** 是否在撞载具时附着部署（见 {@code stick_to_vehicle} 字段注释）。 */
    public boolean isStickToVehicle() {
        return stickToVehicle;
    }

    /** 部署后武装等待 Tick 数（见 {@code arm_ticks} 字段注释）。 */
    public int getArmTicks() {
        return Math.max(armTicks, 0);
    }

    /** 接近触发开关（见 {@code proximity_trigger} 字段注释）。 */
    public boolean isProximityTrigger() {
        return proximityTrigger;
    }

    /** 接近触发半径，单位格（见 {@code trigger_radius} 字段注释）。 */
    public float getTriggerRadius() {
        return Float.isFinite(triggerRadius) ? Math.max(triggerRadius, 0f) : 0f;
    }

    /** 接近触发目标名列表；null 按默认 ["living","vehicle"]，其余原样返回小写去空白后的只读列表。 */
    public List<String> getTriggerTargets() {
        if (triggerTargets == null) {
            return List.of("living", "vehicle");
        }
        List<String> result = new ArrayList<>();
        for (String target : triggerTargets) {
            if (target == null || target.isBlank()) {
                continue;
            }
            String normalized = target.trim().toLowerCase(Locale.ROOT);
            if (!result.contains(normalized)) {
                result.add(normalized);
            }
        }
        return List.copyOf(result);
    }

    /** 是否允许以 LivingEntity（不含载具）作为接近触发目标。 */
    public boolean triggersLiving() {
        return getTriggerTargets().contains("living");
    }

    /** 是否允许以 AbstractVehicle 碰撞根作为接近触发目标。 */
    public boolean triggersVehicle() {
        return getTriggerTargets().contains("vehicle");
    }

    /** 己方免疫开关（见 {@code owner_immune} 字段注释）。 */
    public boolean isOwnerImmune() {
        return ownerImmune;
    }

    /** 出生即部署开关（见 {@code deploy_on_spawn} 字段注释）。 */
    public boolean isDeployOnSpawn() {
        return deployOnSpawn;
    }

    /** 爆炸殉爆开关（见 {@code chain_detonation} 字段注释）。 */
    public boolean isChainDetonation() {
        return chainDetonation;
    }
}
