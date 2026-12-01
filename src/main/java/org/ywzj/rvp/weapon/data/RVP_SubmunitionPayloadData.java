package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/**
 * 一次 {@link RVP_SubmunitionReleaseData} 释放事件中的一类子体载荷。
 */
public class RVP_SubmunitionPayloadData {

    /** 载荷种类，无单位，默认 rvp_weapon；子体生成时选择 RVP 武器或已注册实体载荷，合法值见 RVP_EnumSubmunitionPayloadKind，非法值回退 rvp_weapon。 */
    @SerializedName("kind")
    private String kind = "rvp_weapon";

    /** 子武器资源 ID，无单位，默认空串；仅 rvp_weapon 载荷生效，空白复用母武器配置，无命名空间时使用 rvp，非法 ID 不生成子武器。 */
    @SerializedName("weapon_id")
    private String weaponId = "";

    /** 实体类型资源 ID，无单位，默认空串；仅实体载荷生效，空白或非法 ID 不生成实体。 */
    @SerializedName("entity_type")
    private String entityType = "";

    /** 额外实体 SNBT，无单位，默认空串，null 按空串处理；仅实体载荷生成前应用，空白或解析失败时不追加 NBT。 */
    @SerializedName("entity_nbt")
    private String entityNbt = "";

    /** 本载荷每次释放事件的生成数量，单位个，默认 1，读取时最小为 0；有效释放事件生效，0 不生成本载荷。 */
    @SerializedName("count")
    private int count = 1;

    /** 子体位置和速度散布对象，无单位，默认使用完整默认对象；子体生成时生效，null 回退默认对象，具体默认模式见 RVP_SubmunitionSpreadData。 */
    @SerializedName("spread")
    private RVP_SubmunitionSpreadData spread = new RVP_SubmunitionSpreadData();

    /** 继承母弹三维速度的开关，无单位，默认 true；仅子体生成时生效，水平继承开关开启时由其覆盖继承方式。 */
    @SerializedName("inherit_parent_velocity")
    private boolean inheritParentVelocity = true;

    /** 仅继承母弹水平速度的开关，无单位，默认 false；仅子体生成时生效，开启后只追加母弹 X/Z 速度乘 velocity_scale，不继承 Y 速度，也不缩放 launch_speed。 */
    @SerializedName("inherit_parent_horizontal_velocity")
    private boolean inheritParentHorizontalVelocity = false;

    /** 额外叠加发射载具速度的开关，无单位，默认 false；仅子体生成且存在发射载具时生效。 */
    @SerializedName("inherit_vehicle_velocity")
    private boolean inheritVehicleVelocity = false;

    /** 继承或定向生成速度的倍率，无单位，默认 1，读取时最小为 0.01；子体生成时生效，水平继承模式不缩放显式 launch_speed。 */
    @SerializedName("velocity_scale")
    private float velocityScale = 1f;

    /**
     * 子弹药世界系附加速度向量（格/tick），数组顺序为 {@code [x, y, z]}；
     * 默认 {@code [0, 0, 0]}。在速度继承、发射角与散布计算完成后叠加，任意分量非有限或数组长度非 3 时忽略。
     */
    @SerializedName("payloads_velocity")
    private double[] payloadsVelocity = new double[]{0.0D, 0.0D, 0.0D};

    /**
     * 无单位。
     * {@code payloads_velocity} 的随机浮动比例，范围 {@code [0, 1]}，默认 {@code 0}；
     * 每枚子弹药独立抽取 {@code [1-factor, 1+factor]} 的共同倍率，保持配置向量方向不变。
     */
    @SerializedName("payloads_velocity_factor")
    private float payloadsVelocityFactor = 0f;

    /** 子体发射偏航角，单位度，默认 0；与 launch_pitch 或正 launch_speed 任一非默认值时启用，relative 相对母弹姿态、absolute 使用世界姿态，0 朝南、-90 朝东、90 朝西。 */
    @SerializedName("launch_yaw")
    private float launchYaw = 0f;

    /** 子体发射俯仰角，单位度，默认 0；与 launch_yaw 或正 launch_speed 任一非默认值时启用，90 向下、-90 向上，角度基准由 launch_angle_mode 决定。 */
    @SerializedName("launch_pitch")
    private float launchPitch = 0f;

    /** 发射角度基准，无单位，默认 relative；仅发射角度逻辑启用时生效，absolute 使用世界系，其他值均按相对母弹姿态处理。 */
    @SerializedName("launch_angle_mode")
    private String launchAngleMode = "relative";

    /** 定向发射速率，单位格/Tick，默认 0，读取时最小为 0；正值指定速率，0 时使用母弹当前速率乘 velocity_scale，仅 yaw/pitch/正速率任一非默认时执行定向逻辑。 */
    @SerializedName("launch_speed")
    private float launchSpeed = 0f;

    /** 预留的子武器威力倍率，无单位，默认 1，读取时最小为 0.01；当前子体生产生成链未读取本值，不改变伤害或初速。 */
    @SerializedName("power_scale")
    private float powerScale = 1f;

    /** 允许生成的 RVP 子体继续执行自身释放方案的开关，无单位，默认 false；仅 rvp_weapon 载荷生效，false 禁止子体继续布撒。 */
    @SerializedName("allow_submunition")
    private boolean allowSubmunition = false;

    /** 子体直击伤害倍率，无单位，默认 null；仅 RVP 子体生成时生效，null 不覆盖，配置后最终伤害最小为 0.01。 */
    @SerializedName("damage_multiplier")
    private Float damageMultiplier;

    /** 关闭 RVP 子体爆炸的开关，无单位，默认 false；仅子体已有爆炸参数时生效，替换为禁用爆炸配置，不改变直击伤害。 */
    @SerializedName("suppress_explosion")
    private boolean suppressExplosion = false;

    public RVP_EnumSubmunitionPayloadKind getKind() {
        return RVP_EnumSubmunitionPayloadKind.fromString(kind);
    }

    public ResourceLocation resolveWeaponId(ResourceLocation parentWeaponId) {
        if (weaponId == null || weaponId.isBlank()) {
            return parentWeaponId;
        }
        if (weaponId.contains(":")) {
            return ResourceLocation.tryParse(weaponId);
        }
        return new ResourceLocation("rvp", weaponId);
    }

    public ResourceLocation resolveEntityType() {
        if (entityType == null || entityType.isBlank()) {
            return null;
        }
        return ResourceLocation.tryParse(entityType);
    }

    public int getCount() {
        return Math.max(count, 0);
    }

    public RVP_SubmunitionSpreadData getSpread() {
        return spread == null ? new RVP_SubmunitionSpreadData() : spread;
    }

    public boolean isInheritParentVelocity() {
        return inheritParentVelocity;
    }

    public boolean isInheritParentHorizontalVelocity() {
        return inheritParentHorizontalVelocity;
    }

    public boolean isInheritVehicleVelocity() {
        return inheritVehicleVelocity;
    }

    public float getVelocityScale() {
        return Math.max(velocityScale, 0.01f);
    }

    public Vec3 getPayloadsVelocity() {
        if (payloadsVelocity == null || payloadsVelocity.length != 3
                || !Double.isFinite(payloadsVelocity[0])
                || !Double.isFinite(payloadsVelocity[1])
                || !Double.isFinite(payloadsVelocity[2])) {
            return Vec3.ZERO;
        }
        return new Vec3(payloadsVelocity[0], payloadsVelocity[1], payloadsVelocity[2]);
    }

    public float getPayloadsVelocityFactor() {
        if (!Float.isFinite(payloadsVelocityFactor)) {
            return 0f;
        }
        return Math.max(0f, Math.min(payloadsVelocityFactor, 1f));
    }

    public float getLaunchYaw() {
        return launchYaw;
    }

    public float getLaunchPitch() {
        return launchPitch;
    }

    /** 是否启用发射角度逻辑：yaw / pitch / speed 至少一个非默认值。 */
    public boolean isLaunchAnglesEnabled() {
        return launchYaw != 0f || launchPitch != 0f || launchSpeed > 0f;
    }

    /** 发射角度是否为世界系绝对角度；false 时以母弹当前姿态为基准叠加。 */
    public boolean isLaunchAngleAbsolute() {
        return "absolute".equalsIgnoreCase(launchAngleMode);
    }

    public float getLaunchSpeed() {
        return Math.max(launchSpeed, 0f);
    }

    public float getPowerScale() {
        return Math.max(powerScale, 0.01f);
    }

    public boolean isAllowSubmunition() {
        return allowSubmunition;
    }

    public Float getDamageMultiplier() {
        return damageMultiplier;
    }

    public boolean isSuppressExplosion() {
        return suppressExplosion;
    }

    public String getEntityNbt() {
        return entityNbt == null ? "" : entityNbt;
    }
}
