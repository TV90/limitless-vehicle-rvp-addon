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
 * 七个公开 {@code rvp:*} 武器类型共用的数据模型（{@code data/rvp/weapons/<id>.json}）。
 *
 * <p>配置应使用 {@code *_data} 分组字段；语义访问统一通过本类 getter。
 * 各分组字段的 JavaDoc 以对应 {@code RVP_*Data} 类为准（样板见 {@link RVP_FireData}）。</p>
 */
public class RVP_WeaponData extends BaseVehicleWeaponData {

    /** 是否在 HUD 中显示 MSL 导弹指示器（菱形框+距离）。 */
    @SerializedName("show_msl_indicator")
    private boolean showMslIndicator = false;

    /**
     * 中文名（可选，2026-09-28 数据文件双语名机制）：中文环境（zh_*）客户端 UI 显示本字段，
     * 其它语言显示基类 {@code name}。经 S2C 资产全量同步客户端自动可得，零网络改动。
     * 解析统一走 {@code RVP_LangHelper.resolveWeaponName}（服务端恒返回 name）。
     */
    @SerializedName("name_CN")
    private String nameCn = "";

    /**
     * 工坊武器图标覆盖（可选）：相对 {@code apricityui:apricity/icons/workshop/} 的 PNG 路径，
     * 例如 {@code "tank_ammo_pele_outline.png"}。同一张图可被多个武器复用，无需按武器 ID 复制；
     * 留空时回退到按武器注册 ID 的 {@code <namespace>/<path>.png}。仅客户端工坊界面消费。
     */
    @SerializedName("workshop_icon")
    private String workshopIcon = "";

    @SerializedName("tactical_map_icon")
    private String tacticalMapIcon = "";
    /** 根级 {@code caliber} 是否在当前武器 JSON 中实际配置且不为 null；用于区分基类默认 5.8 mm。 */
    private transient boolean rootCaliberConfigured;
    private transient RVP_EnumWeaponKind weaponKind = RVP_EnumWeaponKind.ROCKET;

    /** 子类型标签（如 incendiary），供逻辑分支或显示；非 MCH 迁移字段。 */
    @SerializedName("sub_type")
    private String subType = "";

    /** 开火模式、散布、点射/蓄力等，见 {@link RVP_FireData}。 */
    @SerializedName("fire_data")
    private RVP_FireData fireData = new RVP_FireData();

    /** 弹体初速、重力、阻力、火箭发动机等，见 {@link RVP_ProjectileData}。 */
    @SerializedName("projectile_data")
    private RVP_ProjectileData projectileData = new RVP_ProjectileData();

    /** 定时/近炸/空爆等引信，见 {@link RVP_FuseData}。 */
    @SerializedName("fuse_data")
    private RVP_FuseData fuseData = new RVP_FuseData();

    /** 直击伤害、伤害衰减、穿透与跳弹，见 {@link RVP_CollisionData}。 */
    @SerializedName("collision_data")
    private RVP_CollisionData collisionData = new RVP_CollisionData();

    /** 轨迹/命中/爆炸粒子与机枪曳光，见 {@link RVP_EffectsData}。 */
    @SerializedName("effects_data")
    private RVP_EffectsData effectsData = new RVP_EffectsData();

    /** CCIP 地面落点标记外观（圆环/引线尺寸与颜色），见 {@link RVP_CcipMarkerData}。 */
    @SerializedName("ccip_marker_data")
    private RVP_CcipMarkerData ccipMarkerData = new RVP_CcipMarkerData();

    /** 多挂点 CCIP：先把全部 cube 发射点平均成一个，再解算一次落点（默认 false = 逐发射点解算后平均落点）。
     *  <p>适用于两侧火箭巢相隔较远的固定翼；默认 false 保持现有逐点口径不变。</p> */
    @SerializedName("ccip_average_launch_points")
    private boolean ccipAverageLaunchPoints = false;

    /** 落点爆炸与火焰/药水等自定义效果，见 {@link RVP_DetonateData}。 */
    @SerializedName("detonate_data")
    private RVP_DetonateData detonateData = new RVP_DetonateData();

    /** 子母弹 / 空中布撒（触发器、载荷、散布），见 {@link RVP_SubmunitionData}。 */
    @SerializedName("submunition_data")
    private RVP_SubmunitionData submunitionData = new RVP_SubmunitionData();

    /** 落点布撒物品与散布（任意武器类型可用），见 {@link RVP_DispenserPayloadData}。 */
    @SerializedName("dispenser_data")
    private RVP_DispenserPayloadData dispenserData = new RVP_DispenserPayloadData();

    /** 主制导与可选末段参数（含 ARM/TV 专用配置），见 {@link RVP_GuidanceData}。 */
    @SerializedName("guidance_data")
    @JsonAdapter(RVP_GuidanceDataAdapter.class)
    private RVP_GuidanceData guidanceData = new RVP_GuidanceData();

    /** 服务器固定 GPS 目标虚拟中段参数，默认关闭，见 {@link RVP_VirtualMidcourseData}。 */
    @SerializedName("virtual_midcourse_data")
    private RVP_VirtualMidcourseData virtualMidcourseData = new RVP_VirtualMidcourseData();

    @SerializedName("misc_data")
    private RVP_MiscData miscData = new RVP_MiscData();

    /** {@code rvp:laser} 射程与光束外观，见 {@link RVP_LaserData}。 */
    @SerializedName("laser_data")
    private RVP_LaserData laserData = new RVP_LaserData();

    /** 目标指示吊舱参数，见 {@link RVP_TargetingPodData}。 */
    @SerializedName("targeting_pod_data")
    private RVP_TargetingPodData targetingPodData = new RVP_TargetingPodData();

    /**
     * [RVP] 鱼雷水中动力学参数（2026-10-02），仅 {@code type: "rvp:torpedo"} 消费，
     * 见 {@link RVP_TorpedoData}。null（未配置）= 鱼雷运行时回退全默认值；其他武器类型
     * 写该键会被 Gson 解析但无任何消费点。
     */
    @SerializedName("torpedo_data")
    private RVP_TorpedoData torpedoData;

    /**
     * 发射前是否要求火控锁定目标（导弹等）；为 true 且无锁时客户端提示
     * {@code ui.need_lock_entity}。
     */
    @SerializedName("rvp_fire_control_sensor_mode")
    private String fireControlSensorMode = "";

    /**
     * Optional per-weapon override for the firing unit sensor type.
     * Lets one shared weapon station behave as RF/EO/IR depending on the currently selected weapon.
     */
    @SerializedName("fire_control_sensor_type_override")
    private WeaponUnitData.FireControlSensorType fireControlSensorTypeOverride;

    /**
     * [RVP] 可选的武器级准星样式覆盖：按当前选中武器覆盖所属武器站的准星样式
     * （{@code crosshair_style}），适配"同一武器站内不同挂架武器需要不同准星"的场景。
     * 枚举值与本体 {@code WeaponUnitData.CrosshairStyle} 一致：
     * {@code none}（隐藏准星）/ {@code circle} / {@code square} / {@code cross} / {@code big_cross}。
     * 未配置（null）= 沿用武器站 {@code crosshair_style}。仅客户端 HUD 消费
     * （{@code VehicleAimAtOverlay} 准星样式读取点，经 MixinExtras 字段包装拦截）。
     */
    @SerializedName("crosshair_style_override")
    private WeaponUnitData.CrosshairStyle crosshairStyleOverride;

    /**
     * 导引头圈 HUD 颜色覆盖（RGB 十六进制字符串，如 {@code "0x30FF30"} / {@code "#FFAA00"}）。
     * 配置后该武器处于选中状态时，{@code VehicleAimAtOverlay} 的导引头圈（含大圈）
     * 用此颜色绘制——未锁定显示该颜色，锁定时统一红色指示；未配置走本体机型基色
     * （直升机绿 / 固定翼白，绿色无红通道会导致锁定后变黑）。仅客户端渲染消费。
     */
    @SerializedName("seeker_color")
    private String seekerColor;

    /** {@link #seekerColor} 的解析缓存：null=未解析；负值=解析失败按未配置处理。 */
    private transient Integer seekerColorRgbCache;

    /**
     * 覆盖所属武器站的 {@code parent_weapon_unit_aim}：true=弹着点预测与准心锚定到母武器站，
     * false=使用自身挂架位置；null（未配置）=继承站级静态配置。
     * 消费点仅客户端（{@code WeaponUnit.currentWeaponHitPosition} 与 {@code VehicleAimAtOverlay}）。
     */
    @SerializedName("parent_weapon_unit_aim_override")
    private Boolean parentWeaponUnitAimOverride;

    /** LBR 的光束和 LH/SALH 的照射线从炮手观瞄镜发出。 */
    @SerializedName("laser_from_optical_sight")
    private boolean laserFromOpticalSight;

    /**
     * 弹药侧冷发射豁免：true=即使所属武器站配置了 {@code cold_launch_time_tick/velocity}
     * 也不进入冷发射阶段；false=强制沿用武器站配置。null（未配置）=按弹种默认：
     * 火箭弹/炸弹豁免，其它弹种沿用武器站配置。
     * 仅 RVP 弹体消费（{@code RVP_ProjectileSpawner} → {@code RVP_BaseBullet#initColdLaunch}）。
     */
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

    /**
     * 可选：本武器锁定敌人时播放的导引头锁定音（{@code SoundEvent} 资源位置字符串，
     * 如 {@code "ywzj_rvp:ir_track_alarm"} / {@code "ywzj_vehicle:missile_launch"}）。
     * 不配置则消费方回退全局默认 {@code RVP_Sounds.IR_TRACK_ALARM}。
     * 仅客户端消费（{@code RVP_ClientSeekerTone}）。
     */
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

    public boolean isGpsMissile() {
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
