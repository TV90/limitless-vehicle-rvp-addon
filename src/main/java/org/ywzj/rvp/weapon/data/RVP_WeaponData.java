package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import com.google.gson.annotations.JsonAdapter;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_EnumHitlControlMode;
import org.ywzj.rvp.guidance.RVP_GuidanceActiveConfig;
import org.ywzj.rvp.guidance.RVP_GuidanceLaunchConfig;
import org.ywzj.rvp.guidance.RVP_GuidanceModelResolver;
import org.ywzj.rvp.guidance.RVP_GuidancePhase;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeGeometry;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.weapon.data.BaseVehicleWeaponData;

import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * 八个公开 {@code rvp:*} 武器类型共用的数据模型（{@code data/rvp/weapons/<id>.json}）。
 *
 * <p>配置应使用 {@code *_data} 分组字段；语义访问统一通过本类 getter。
 * 各分组字段的 JavaDoc 以对应 {@code RVP_*Data} 类为准（样板见 {@link RVP_FireData}）。</p>
 */
public class RVP_WeaponData extends BaseVehicleWeaponData {

    /** 本弹药 HUD 菱形与距离指示开关，无单位，默认 false；客户端跟踪本弹药时生效。 */
    @SerializedName("show_msl_indicator")
    private boolean showMslIndicator = false;

    /** 中文显示名，无单位，默认空串；仅中文语言环境优先使用，空值回退基类 name，其他语言继续使用 name。 */
    @SerializedName("name_CN")
    private String nameCn = "";

    /** 工坊图标覆盖路径，无单位，默认空串；相对 apricityui:apricity/icons/workshop/ 的 PNG 路径，仅客户端工坊使用，空值回退按武器 ID 查找图标。 */
    @SerializedName("workshop_icon")
    private String workshopIcon = "";

    /** 战术地图武器图标资源路径，无单位，默认空串；仅客户端地图使用，空值或无效图标回退自动选择的武器图标。 */
    @SerializedName("tactical_map_icon")
    private String tacticalMapIcon = "";
    /** 根级 {@code caliber} 是否在当前武器 JSON 中实际配置且不为 null；用于区分基类默认 5.8 mm。 */
    private transient boolean rootCaliberConfigured;
    private transient RVP_EnumWeaponKind weaponKind = RVP_EnumWeaponKind.ROCKET;

    /** 弹药子类型标签，无单位，默认空串，null 按空串读取；当前生产未读取此标签，不作为弹种分支依据。 */
    @SerializedName("sub_type")
    private String subType = "";

    /** 开火配置对象，无单位，默认使用完整默认对象；武器发射时读取点射、蓄力、散布等参数，null 回退默认对象。 */
    @SerializedName("fire_data")
    private RVP_FireData fireData = new RVP_FireData();

    /** 弹体运动配置对象，无单位，默认使用完整默认对象；RVP 弹体生成和运动时生效，null 回退默认对象，具体单位和默认值见 RVP_ProjectileData。 */
    @SerializedName("projectile_data")
    private RVP_ProjectileData projectileData = new RVP_ProjectileData();

    /** 引信配置对象，无单位，默认使用完整默认对象；弹体飞行和引爆判定生效，null 回退默认对象。 */
    @SerializedName("fuse_data")
    private RVP_FuseData fuseData = new RVP_FuseData();

    /** 直击、衰减、穿透和跳弹配置对象，无单位，默认使用完整默认对象；弹体碰撞路径生效，null 回退默认对象。 */
    @SerializedName("collision_data")
    private RVP_CollisionData collisionData = new RVP_CollisionData();

    /** 弹体轨迹、命中、水中特效与曳光配置对象，无单位，默认使用完整默认对象；相应视觉或粒子路径生效，null 回退默认对象。 */
    @SerializedName("effects_data")
    private RVP_EffectsData effectsData = new RVP_EffectsData();

    /** CCIP 地面落点标记外观对象，无单位，默认使用完整默认对象；仅客户端 CCIP 标记绘制生效，null 回退 RVP_CcipMarkerData.DEFAULT。 */
    @SerializedName("ccip_marker_data")
    private RVP_CcipMarkerData ccipMarkerData = new RVP_CcipMarkerData();

    /** 多发射点 CCIP 平均开关，无单位，默认 false；true 先平均所有 cube 发射点后只解算一次，false 分别解算后平均，仅客户端 CCIP 预瞄生效。 */
    @SerializedName("ccip_average_launch_points")
    private boolean ccipAverageLaunchPoints = false;

    /**
     * 当前武器在本站 bolts 中使用的零基索引，按列出的顺序轮流发射。缺省使用武器站原有发射点。
     * 同站具备多个枪口或独立弹箱且发射点不共用时，由服务端按当前弹量选择。
     */
    @SerializedName("rvp_bolt_indices")
    private java.util.List<Integer> launchBoltIndices;

    /** 落点爆炸与自定义效果对象，无单位，默认使用完整默认对象；对应碰撞或引信引爆路径生效，null 回退默认对象。 */
    @SerializedName("detonate_data")
    private RVP_DetonateData detonateData = new RVP_DetonateData();

    /** 子弹药释放配置对象，无单位，默认使用空释放列表的默认对象；有有效释放方案时生效，null 回退默认对象。 */
    @SerializedName("submunition_data")
    private RVP_SubmunitionData submunitionData = new RVP_SubmunitionData();

    /** 命中后布撒物品的配置对象，无单位，默认使用未指定 item 的默认对象；有效 item 且允许命中布撒时生效，null 回退默认对象。 */
    @SerializedName("dispenser_data")
    private RVP_DispenserPayloadData dispenserData = new RVP_DispenserPayloadData();

    /** 主制导与可选末段制导对象，无单位，默认使用 NONE 主制导；由当前制导类型选择对应数据模型，null 回退默认对象，不接受旧分段包装。 */
    @SerializedName("guidance_data")
    @JsonAdapter(RVP_GuidanceDataAdapter.class)
    private RVP_GuidanceData guidanceData = new RVP_GuidanceData();

    /** 虚拟中段配置对象，无单位，默认使用关闭的默认对象；仅服务器符合资格的 RVP 导弹显式启用后生效，null 回退默认对象。 */
    @SerializedName("virtual_midcourse_data")
    private RVP_VirtualMidcourseData virtualMidcourseData = new RVP_VirtualMidcourseData();

    /** HUD/雷达名称、弹药 RCS 和炮兵地图配置对象，无单位，默认使用完整默认对象；按各读取方使用对应字段，null 回退默认对象。 */
    @SerializedName("misc_data")
    private RVP_MiscData miscData = new RVP_MiscData();

    /** 激光参数对象，无单位，默认使用完整默认对象；激光伤害和视觉读取，吊舱也可读取其 range 作为方块射线回退，null 回退默认对象。 */
    @SerializedName("laser_data")
    private RVP_LaserData laserData = new RVP_LaserData();

    /** 目标指示吊舱参数对象，无单位，默认使用完整默认对象；仅 rvp:targetingpod 的标记与内联火力支援生效，null 回退默认对象。 */
    @SerializedName("targeting_pod_data")
    private RVP_TargetingPodData targetingPodData = new RVP_TargetingPodData();

    /** 鱼雷水中动力学对象，无单位，默认 null；仅 rvp:torpedo 消费，未配置或 null 时回退完整默认对象，其他武器不使用此对象。 */
    @SerializedName("torpedo_data")
    private RVP_TorpedoData torpedoData;

    /** 可部署（待发）配置对象，无单位，默认 null（未启用）；仅 RVP_BombEntity 在 enabled=true 时读取，其他弹种不读取，null 或 enabled=false 保持原碰撞起爆行为。 */
    @SerializedName("deployment_data")
    private RVP_DeploymentData deploymentData;

    /** 动态传感器模式，无单位，默认空串；eo_ccip 在观瞄镜内使用 EO、镜外使用 CCIP，服务端按 CCIP 处理，其他值不切换并继续读取传感器覆盖或站级配置。 */
    @SerializedName("rvp_fire_control_sensor_mode")
    private String fireControlSensorMode = "";

    /** 武器级火控传感器覆盖，无单位，默认 null；当前武器选中且未使用 eo_ccip 动态模式时生效，null 沿用武器站传感器。 */
    @SerializedName("fire_control_sensor_type_override")
    private WeaponUnitData.FireControlSensorType fireControlSensorTypeOverride;

    /** 武器级准星样式覆盖，无单位，默认 null；仅客户端选中武器 HUD 生效，null 沿用武器站样式，取值为本体 CrosshairStyle 的 none/circle/square/cross/big_cross。 */
    @SerializedName("crosshair_style_override")
    private WeaponUnitData.CrosshairStyle crosshairStyleOverride;

    /** 导引头圈 RGB 十六进制颜色覆盖，无单位，默认 null；仅客户端选中武器的未锁定导引头圈生效，锁定仍使用锁定颜色。支持 0xRRGGBB、#RRGGBB 或 RRGGBB，空值或非法值按未配置处理。 */
    @SerializedName("seeker_color")
    private String seekerColor;

    /** {@link #seekerColor} 的解析缓存：null=未解析；负值=解析失败按未配置处理。 */
    private transient Integer seekerColorRgbCache;

    /** 母武器站瞄准锚点覆盖，无单位，默认 null；仅客户端预瞄和准心使用，true 用母站、false 用自身挂架位置，null 继承站级配置。 */
    @SerializedName("parent_weapon_unit_aim_override")
    private Boolean parentWeaponUnitAimOverride;

    /** 观瞄镜作为激光起点的开关，无单位，默认 false；LBR 光束及 LH/SALH 照射线使用该设置，true 从炮手观瞄镜而非默认发射锚点发出。 */
    @SerializedName("laser_from_optical_sight")
    private boolean laserFromOpticalSight;

    /** 弹药冷发射豁免开关，无单位，默认 null；仅 RVP 弹体生成时生效，true 跳过武器站冷发射，false 使用站级配置；null 时火箭弹、炸弹默认豁免，其他类型不豁免。 */
    @SerializedName("cold_launch_exempt")
    private Boolean coldLaunchExempt;

    /**
     * 载具速度门（可选）：允许发射的载具速度区间，单位 **格/刻**（载具 3D 速度模长，
     * 与弹道数据同口径；30 km/h ≈ 0.4167 格/刻）。写法沿用 {@link RVP_Range} 闭区间并集：
     * {@code "[[0.4167,inf]]"} 只允许 0.4167 格/刻以上、{@code "[[inf,0.7]]"} 只允许低速、
     * {@code "[[inf,0.7],[4.2,inf]]"} 两端均可。null（未配置）=不限制。
     * 配置后每次发射都检查，速度不在区间内拒射且不扣弹
     * （{@code RVP_ProjectileWeapon#prepareShot}）。
     */
    @SerializedName("launch_speed_range")
    private RVP_Range<Float> launchSpeedRange;

    /** 导引头锁定音效资源 ID，无单位，默认 null；仅客户端锁定音播放生效，空白或非法 ID 回退全局默认 RVP_Sounds.IR_TRACK_ALARM。 */
    @SerializedName("lock_tone_sound")
    private String lockToneSound;

    @Nullable
    public ResourceLocation getLockToneSound() {
        if (lockToneSound == null || lockToneSound.isBlank()) {
            return null;
        }
        return ResourceLocation.tryParse(lockToneSound);
    }

    public RVP_EnumWeaponKind getWeaponKind() {
        return weaponKind;
    }

    public boolean isShowMslIndicator() {
        return showMslIndicator;
    }

    public String getTacticalMapIcon() {
        return tacticalMapIcon == null ? "" : tacticalMapIcon;
    }

    /** 工坊图标覆盖路径（相对 {@code icons/workshop/}）；空串表示沿用武器 ID 命名约定。 */
    public String getWorkshopIcon() {
        return workshopIcon == null ? "" : workshopIcon.trim();
    }

    /** CCIP 地面落点标记外观；未配置/显式为 null 时回退 {@link RVP_CcipMarkerData#DEFAULT}。 */
    public RVP_CcipMarkerData getCcipMarkerData() {
        return ccipMarkerData == null ? RVP_CcipMarkerData.DEFAULT : ccipMarkerData;
    }

    /** 是否先把多个 cube 发射点平均成一个再解算 CCIP；默认 false。 */
    public boolean isCcipAverageLaunchPoints() {
        return ccipAverageLaunchPoints;
    }

    public void setWeaponKind(RVP_EnumWeaponKind weaponKind) {
        this.weaponKind = weaponKind == null ? RVP_EnumWeaponKind.ROCKET : weaponKind;
    }

    /** 根级 {@code caliber} 是否实际配置；false 时声音口径解析才允许回退到 effects_data.caliber。 */
    public boolean hasRootCaliberOverride() {
        return rootCaliberConfigured;
    }

    /** 记录根级 {@code caliber} 的配置存在性，供 RVP JSON 加载器区分缺省值与显式值。 */
    public void setRootCaliberConfigured(boolean configured) {
        this.rootCaliberConfigured = configured;
    }

    public String getSubType() {
        return subType == null ? "" : subType;
    }

    public RVP_FireData getFireData() {
        return fireData == null ? new RVP_FireData() : fireData;
    }

    public RVP_ProjectileData getProjectileData() {
        return projectileData == null ? new RVP_ProjectileData() : projectileData;
    }

    public RVP_FuseData getFuseData() {
        return fuseData == null ? new RVP_FuseData() : fuseData;
    }

    public java.util.List<Integer> getLaunchBoltIndices() {
        return launchBoltIndices == null ? java.util.List.of() : launchBoltIndices;
    }

    public RVP_CollisionData getCollisionData() {
        return collisionData == null ? new RVP_CollisionData() : collisionData;
    }

    public RVP_EffectsData getEffectsData() {
        return effectsData == null ? new RVP_EffectsData() : effectsData;
    }

    public RVP_DetonateData getDetonateData() {
        return detonateData == null ? new RVP_DetonateData() : detonateData;
    }

    public RVP_SubmunitionData getSubmunitionData() {
        return submunitionData == null ? new RVP_SubmunitionData() : submunitionData;
    }

    public RVP_DispenserPayloadData getDispenserData() {
        return dispenserData == null ? new RVP_DispenserPayloadData() : dispenserData;
    }

    public RVP_GuidanceData getGuidanceData() {
        return guidanceData == null ? new RVP_GuidanceData() : guidanceData;
    }

    public RVP_VirtualMidcourseData getVirtualMidcourseData() {
        return virtualMidcourseData == null ? new RVP_VirtualMidcourseData() : virtualMidcourseData;
    }

    public RVP_MiscData getMiscData() {
        return miscData == null ? new RVP_MiscData() : miscData;
    }

    /** 发射前 UI 用；飞行中优先当前激活阶段。 */
    public RVP_LaserData getLaserData() {
        return laserData == null ? new RVP_LaserData() : laserData;
    }

    /** 目标指示吊舱参数。 */
    public RVP_TargetingPodData getTargetingPodData() {
        return targetingPodData == null ? new RVP_TargetingPodData() : targetingPodData;
    }

    /**
     * [RVP] 鱼雷水中动力学参数。仅 {@code rvp:torpedo} 消费；未配置（null）时返回
     * 全默认值实例——调用方按 kind 判断是否为鱼雷，这里不区分（空 JSON 也能用默认
     * 鱼雷行为发射）。
     */
    public RVP_TorpedoData getTorpedoData() {
        return torpedoData == null ? new RVP_TorpedoData() : torpedoData;
    }

    /** 可部署（待发）配置；未配置返回 null，仅 RVP_BombEntity 消费，调用方需再判断 isEnabled()。 */
    @Nullable
    public RVP_DeploymentData getDeploymentData() {
        return deploymentData;
    }

    @Nullable
    public String resolveMissileNameOnHud(float distance) {
        return getMiscData().resolveMissileNameOnHud(distance);
    }

    @Nullable
    public String resolveMissileNameOnHudWithFallback(float distance) {
        return getMiscData().resolveMissileNameOnHudWithFallback(distance);
    }

    @Nullable
    public String resolveMissileNameOnRadar(float distance) {
        return getMiscData().resolveMissileNameOnRadar(distance);
    }

    /** 弹药分角度雷达信号因子 [迎头, 侧向, 尾向]（未配置返回 [1,1,1]，见 RVP_MiscData）。 */
    public float[] getAmmoRadarRcsFactor() {
        return getMiscData().getAmmoRadarRcsFactor();
    }

    /** 弹药是否配置了分角度雷达信号因子。 */
    public boolean hasAmmoRadarRcsFactor() {
        return getMiscData().hasAmmoRadarRcsFactor();
    }

    public RVP_Explosion getExplosionData() {
        return getDetonateData().getExplosionData();
    }

    public float resolveAirburstExplosionDamage() {
        if (getFuseData().hasAirburstExplosionDamageOverride()) {
            return getFuseData().getAirburstExplosionDamage();
        }
        RVP_Explosion ex = getExplosionData();
        return ex != null ? ex.damage : 0f;
    }

    public float resolveAirburstExplosionRadius() {
        if (getFuseData().hasAirburstExplosionRadiusOverride()) {
            return getFuseData().getAirburstExplosionRadius();
        }
        RVP_Explosion ex = getExplosionData();
        return ex != null ? ex.radius : 0f;
    }

    public float resolveProximityFuseExplosionDamage() {
        if (getFuseData().hasProximityFuseExplosionDamageOverride()) {
            return getFuseData().getProximityFuseExplosionDamage();
        }
        RVP_Explosion ex = getExplosionData();
        return ex != null ? ex.damage : 0f;
    }

    public float resolveProximityFuseExplosionRadius() {
        if (getFuseData().hasProximityFuseExplosionRadiusOverride()) {
            return getFuseData().getProximityFuseExplosionRadius();
        }
        RVP_Explosion ex = getExplosionData();
        return ex != null ? ex.radius : 0f;
    }

    public float getProximityFuseDirectDamage() {
        return getFuseData().getProximityFuseDamage();
    }

    public boolean isRequireLock() {
        return getFireData().isRequireLock();
    }

    public boolean isEnableIrHmd() {
        return getGuidanceData().isEnableIrHmd();
    }

    public String getFireControlSensorMode() {
        return fireControlSensorMode == null ? "" : fireControlSensorMode;
    }

    @Nullable
    public Boolean getParentWeaponUnitAimOverride() {
        return parentWeaponUnitAimOverride;
    }

    /**
     * 弹药侧冷发射豁免：显式配置优先；未配置时火箭弹/炸弹默认豁免，
     * 导弹等其它弹种沿用武器站冷发射配置。
     */
    public boolean isColdLaunchExempt() {
        if (coldLaunchExempt != null) {
            return coldLaunchExempt;
        }
        return weaponKind == RVP_EnumWeaponKind.ROCKET || weaponKind == RVP_EnumWeaponKind.BOMB;
    }

    /** 载具速度门；null 表示不限制，见字段 JavaDoc。 */
    @Nullable
    public RVP_Range<Float> getLaunchSpeedRange() {
        return launchSpeedRange;
    }

    @Nullable
    public WeaponUnitData.FireControlSensorType getFireControlSensorTypeOverride() {
        return fireControlSensorTypeOverride;
    }

    /**
     * [RVP] {@link #crosshairStyleOverride} 存取器。null = 未配置（沿用武器站样式）。
     */
    @Nullable
    public WeaponUnitData.CrosshairStyle getCrosshairStyleOverride() {
        return crosshairStyleOverride;
    }

    /**
     * 解析 {@code seeker_color} 为 RGB 整数（低 24 位）。
     *
     * @return 未配置或解析失败返回 null（按本体默认颜色处理）；支持 {@code 0xRRGGBB}、{@code #RRGGBB}、{@code RRGGBB}
     */
    @Nullable
    public Integer getSeekerColorRgb() {
        Integer cached = seekerColorRgbCache;
        if (cached == null) {
            cached = parseSeekerColor(seekerColor);
            seekerColorRgbCache = cached;
        }
        return cached >= 0 ? cached : null;
    }

    /** 解析十六进制颜色串；未配置/非法返回 -1（调用方按未配置处理）。 */
    private static int parseSeekerColor(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return -1;
        }
        String hex = raw.trim();
        if (hex.startsWith("#")) {
            hex = hex.substring(1);
        } else if (hex.startsWith("0x") || hex.startsWith("0X")) {
            hex = hex.substring(2);
        }
        try {
            return Integer.parseInt(hex, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public float getProjectileVelocity() {
        if (getProjectileData().hasVelocityOverride()) {
            return getProjectileData().getVelocityOverride();
        }
        return getVelocity();
    }

    /**
     * Blocks-per-tick muzzle speed, aligned with {@link org.ywzj.vehicle.vehicle.weapon.VehicleCannon}
     * ({@code shootFromRotation(..., data.getVelocity(), ...)}) and {@link org.ywzj.vehicle.vehicle.weapon.VehicleRocket}.
     */
    public float resolveMuzzleSpeed(RVP_EnumWeaponKind kind) {
        float fromProjectile = getProjectileData().hasVelocityOverride()
                ? getProjectileData().getVelocityOverride()
                : 0f;
        float top = getVelocity();
        if (kind == RVP_EnumWeaponKind.MACHINEGUN) {
            if (fromProjectile > 0f) {
                return fromProjectile;
            }
            if (top > 0f) {
                return top;
            }
            return 16f;
        }
        if (fromProjectile > 0f) {
            return fromProjectile;
        }
        return Math.max(top, 0.01f);
    }

    /** @deprecated use {@link #resolveMuzzleSpeed(RVP_EnumWeaponKind)} */
    @Deprecated
    public float getCannonMuzzleVelocity() {
        return resolveMuzzleSpeed(RVP_EnumWeaponKind.MACHINEGUN);
    }

    public float getCannonGravity() {
        float g = getProjectileData().getGravity();
        return g == 0f ? 0f : Math.abs(g);
    }

    public float getCannonFriction() {
        float drag = Math.abs(getProjectileData().getDrag());
        if (drag <= 0f) {
            return 0.01f;
        }
        return Math.min(Math.max(drag, 0.001f), 0.4f);
    }

    public int getLivingPenetration() {
        return getCollisionData().getLivingPenetration();
    }

    public int getWallPenetration() {
        return getCollisionData().getWallPenetration();
    }

    public float getPenetrationDamageMultiplier() {
        return getCollisionData().getPenetrationDamageMultiplier();
    }

    public float getPenetrationSpeedMultiplier() {
        return getCollisionData().getPenetrationSpeedMultiplier();
    }

    public int getBounce() {
        return getCollisionData().getBounce();
    }

    public float getBounceStrength() {
        return getCollisionData().getBounceStrength();
    }

    public int getBounceFuseTick() {
        return getCollisionData().getBounceFuseTick();
    }

    public float getBounceIncidenceAngle() {
        return getCollisionData().getBounceIncidenceAngle();
    }

    public boolean isBounceOnVehicle() {
        return getCollisionData().isBounceOnVehicle();
    }

    public float getBounceMinBlockHardness() {
        return getCollisionData().getBounceMinBlockHardness();
    }

    public List<RVP_DamageDecayRuleData> getDamageDecayRules() {
        return getCollisionData().getDamageDecayRules();
    }

    public float getGravity() {
        return getProjectileData().getGravity();
    }

    public float getGravityInWater() {
        return getProjectileData().getGravityInWater();
    }

    public float getDragInAir() {
        return getProjectileData().getDrag();
    }

    public float getDragInWater() {
        return getProjectileData().getDragInWater();
    }

    public boolean isActiveRadar() {
        return usesGuidanceType(RVP_EnumGuidanceType.ARH)
                || usesGuidanceType(RVP_EnumGuidanceType.AIR);
    }

    public boolean isSemiActiveRadar() {
        return usesGuidanceType(RVP_EnumGuidanceType.SARH);
    }

    public boolean isInfrared() {
        return usesGuidanceType(RVP_EnumGuidanceType.IR);
    }

    /** 发射前可手动开关的导引头只看主制导；末段携带寻的器不赋予载具开机能力。 */
    public boolean hasLaunchSeeker() {
        return switch (getGuidanceData().getGuidanceType()) {
            case IR, AIR, SARH, ARM, ARH -> true;
            default -> false;
        };
    }

    /** Whether the missile carries a seeker head that can acquire a target autonomously. */
    public boolean hasSeeker() {
        return isActiveRadar()
                || isSemiActiveRadar()
                || isInfrared()
                || isAntiRadiationMissile();
    }

    public boolean isRadarHoming() {
        return isActiveRadar() || isSemiActiveRadar();
    }

    public boolean isHomingProjectile() {
        return usesGuidanceType(RVP_EnumGuidanceType.IR)
                || isRadarHoming()
                || isAntiRadiationMissile();
    }

    /** 发射前锁定 UI 用；飞行中优先当前激活阶段的导引头。 */
    public RVP_GuidanceLaunchConfig resolveLaunchGuidanceConfig() {
        return RVP_GuidanceModelResolver.resolveLaunch(this);
    }

    public RVP_GuidanceActiveConfig resolveActiveGuidanceConfig(RVP_GuidancePhase phase) {
        return RVP_GuidanceModelResolver.resolveActive(this, phase);
    }

    public int resolveGuidanceScanIntervalTick() {
        Integer interval = getGuidanceData().getScanIntervalTick();
        return interval == null ? 2 : interval;
    }

    public float resolveLaunchLockRange() {
        return (float) RVP_GuidanceRuntimeGeometry.resolveScanRadius(
                resolveLaunchGuidanceConfig().targetDistanceRange());
    }

    public float resolveLaunchSeekerFullFov() {
        return resolveLaunchGuidanceConfig().maxLockAngle();
    }

    public float resolveLaunchOffAxisLockAngle() {
        return resolveLaunchGuidanceConfig().maxOffAxisLockAngle();
    }

    /**
     * 头瞄离轴角是否与武器站旋转叠加。开启后离轴锥跟随武器站当前朝向（含 xRot/yRot），
     * 用于地对空红外导弹——炮塔转到哪，离轴锥就中心跟到哪。
     */
    public boolean resolveLaunchOffAxisStacksWithStationRotation() {
        return resolveLaunchGuidanceConfig().offAxisStacksWithStationRotation();
    }

    /** 瞄准吊舱射线长度；优先 {@link RVP_LaserData}，默认 8192。 */
    public float getTargetingPodRange() {
        if (getLaserData().getRange() > 1f) {
            return getLaserData().getRange();
        }
        return 8192f;
    }

    public boolean isGPSMissile() {
        return usesGuidanceType(RVP_EnumGuidanceType.GPS);
    }

    /**
     * 发射阶段是否依赖导引头实体锁定（IR / AIR / ARH / SARH）。
     *
     * <p>只看主段 {@code guidance_type}，不看末端阶段：GPS 主段 + 末端 ARH 的弹（YJ-20、
     * RGM-109）发射时使用装订点，末端导引头在飞行中自行截获，发射前不需要实体锁。
     * 反辐射（ARM）走独立的预选通道，也不计入本判定；激光/指令/GPS 同样不需要。</p>
     */
    public boolean launchPhaseRequiresSeekerLock() {
        RVP_EnumGuidanceType type = resolveLaunchGuidanceConfig().guidanceType();
        return type == RVP_EnumGuidanceType.IR
                || type == RVP_EnumGuidanceType.AIR
                || type == RVP_EnumGuidanceType.ARH
                || type == RVP_EnumGuidanceType.SARH;
    }

    public int getDelayFuse() {
        return getFuseData().getDelayTick();
    }

    public float getProximityFuseDist() {
        if (getFuseData().getProximityRadius() > 0f) {
            return getFuseData().getProximityRadius();
        }
        RVP_Explosion explosion = getExplosionData();
        if (explosion != null && explosion.proximityFuze && explosion.proximityRadius > 0f) {
            return explosion.proximityRadius;
        }
        return 0f;
    }

    /** 是否使用本体 {@link org.ywzj.vehicle.entity.weapon.MissileEntity} 推力/阻力模型。 */
    public boolean usesPropulsion() {
        return getProjectileData().usesPropulsion();
    }

    public float getResolvedMass() {
        return getProjectileData().getResolvedMass();
    }

    public float getResolvedThrust() {
        return getProjectileData().getResolvedThrust();
    }

    public float getResolvedMotorBurnTime() {
        return getProjectileData().getResolvedMotorBurnTime();
    }

    public int getResolvedIgnitionDelayTick() {
        return getProjectileData().getResolvedIgnitionDelayTick();
    }

    public float getResolvedDragCoefficient() {
        return getProjectileData().getResolvedDragCoefficient();
    }

    public boolean isInheritVehicleVelocity() {
        return getProjectileData().isInheritVehicleVelocity();
    }

    public boolean isAntiRadiationMissile() {
        return usesGuidanceType(RVP_EnumGuidanceType.ARM);
    }

    public float getLaserRange() {
        return getLaserData().getRange();
    }

    public RVP_LaserVisualData getLaserVisual() {
        return getLaserData().getVisualData();
    }

    @Override
    public float getDamage() {
        return getDirectDamage();
    }

    public float getDirectDamage() {
        if (getCollisionData().hasDirectDamageOverride()) {
            return getCollisionData().getDirectDamageOverride();
        }
        return super.getDamage();
    }

    /** 直击伤害的目标类别倍率。 */
    public RVP_DamageFactor getDirectDamageFactor() {
        return getCollisionData().getDirectDamageFactor();
    }

    /** @deprecated use {@link #getDirectDamageFactor()} */
    @Deprecated
    public RVP_DamageFactor getDamageFactor() {
        return getDirectDamageFactor();
    }

    /**
     * 发射角度散布（度）。{@link RVP_FireData#getSpreadOverride()} 优先于顶层 {@code inaccuracy}，
     * 与 {@link #getDirectDamage()} / {@code collision_data.direct_damage} 相对顶层 {@code damage} 的规则一致。
     */
    @Override
    public float getInaccuracy() {
        if (getFireData().hasSpreadOverride()) {
            return Math.max(getFireData().getSpreadOverride(), 0f);
        }
        return super.getInaccuracy();
    }

    public boolean usesGuidanceType(RVP_EnumGuidanceType type) {
        return getGuidanceData().usesGuidanceType(type);
    }

    public boolean hasHumanInTheLoop() {
        RVP_GuidanceData guidance = getGuidanceData();
        return guidance instanceof RVP_GuidanceDataHITL;
    }

    public boolean isSaclosTvGuided() {
        RVP_GuidanceData guidance = getGuidanceData();
        return guidance instanceof RVP_GuidanceDataHITL
                && guidance.getGuidanceType() == RVP_EnumGuidanceType.HITL_TV;
    }

    /** Laser-spot weapons that need the vehicle laser-designation client state. */
    public boolean isVehicleLaserGuided() {
        RVP_GuidanceData guidance = getGuidanceData();
        return guidance.getGuidanceType() == RVP_EnumGuidanceType.LH
                || guidance.getGuidanceType() == RVP_EnumGuidanceType.SALH;
    }

    /**
     * 激光系制导（LBR 驾束 / LH 激光指令 / SALH 半主动激光）。
     * 激光照射告警（{@code RVP_LaserWarnService}）仅对这类武器的照射会话生效；
     * SACLOS 视线指令等其他操作手制导不视为激光照射。
     */
    public boolean isLaserGuidanceType() {
        RVP_EnumGuidanceType type = getGuidanceData().getGuidanceType();
        return type == RVP_EnumGuidanceType.LBR
                || type == RVP_EnumGuidanceType.LH
                || type == RVP_EnumGuidanceType.SALH;
    }

    public boolean isLaserFromOpticalSight() {
        return laserFromOpticalSight;
    }

    /**
     * 视线类制导（SACLOS 视线指令 / LBR 驾束）：光束与视线严格跟随操作手鼠标瞄准线，
     * 武器站锁定实体不吸附瞄准点（与 LH/SALH 的"锁定=照射承诺"语义区分）。
     */
    public boolean isLineOfSightGuided() {
        RVP_EnumGuidanceType type = getGuidanceData().getGuidanceType();
        return type == RVP_EnumGuidanceType.SACLOS
                || type == RVP_EnumGuidanceType.LBR;
    }

    /** 需要操作手持续提供世界瞄准点的制导类型（激光点、驾束或视线指令）。 */
    public boolean isOperatorGuided() {
        return isOperatorGuidanceType(getGuidanceData().getGuidanceType());
    }

    /** 判断制导类型是否需要客户端或 AI 持续同步世界瞄准点。 */
    static boolean isOperatorGuidanceType(@Nullable RVP_EnumGuidanceType guidanceType) {
        return guidanceType == RVP_EnumGuidanceType.LH
                || guidanceType == RVP_EnumGuidanceType.SALH
                || guidanceType == RVP_EnumGuidanceType.LBR
                || guidanceType == RVP_EnumGuidanceType.SACLOS;
    }

    public boolean isHitlClosTvGuided() {
        RVP_GuidanceData guidance = getGuidanceData();
        return guidance.getGuidanceType() == RVP_EnumGuidanceType.HITL_CLOS_TV;
    }

    /** New SACLOS is an operator line-of-sight command, not a laser seeker. */
    public boolean isCommandGuided() {
        RVP_GuidanceData guidance = getGuidanceData();
        return guidance.getGuidanceType() == RVP_EnumGuidanceType.SACLOS
                || guidance.getGuidanceType() == RVP_EnumGuidanceType.HITL_CLOS_TV;
    }

    /** 中文名 getter（{@code name_CN}，缺省空串）。显示解析走 {@code RVP_LangHelper.resolveWeaponName}。 */
    public String getNameCn() {
        return this.nameCn;
    }
}
