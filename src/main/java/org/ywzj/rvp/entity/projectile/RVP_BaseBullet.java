package org.ywzj.rvp.entity.projectile;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import org.ywzj.rvp.api.RVP_ProjectileAreaApi;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.entity.PartEntity;
import net.minecraftforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.ywzj.rvp.all.RVP_TracerGhostOptions;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureState;
import org.ywzj.rvp.countermeasure.RVP_Decoy;
import org.ywzj.rvp.countermeasure.RVP_SmokeEntity;
import org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_OpticalLock;
import org.ywzj.rvp.guidance.RVP_GuidanceController;
import org.ywzj.rvp.debug.RVP_DebugFlags;
import org.ywzj.rvp.debug.RVP_ProjectileLifecycleDebug;
import org.ywzj.rvp.debug.RVP_TopAttackDebug;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawner;
import org.ywzj.rvp.weapon.data.RVP_GuidanceData;
import org.ywzj.rvp.weapon.data.RVP_GuidanceDataARM;
import org.ywzj.rvp.weapon.effects.RVP_VehicleExplosion;
import org.ywzj.rvp.weapon.effects.RVP_ExplosionWallOcclusion;
import org.ywzj.rvp.weapon.util.RVP_BounceUtil;
import org.ywzj.rvp.weapon.util.RVP_ObbHitUtil;
import org.ywzj.rvp.weapon.util.RVP_WallPenetrationUtil;
import org.ywzj.rvp.weapon.damage.RVP_DamageApplier;
import org.ywzj.rvp.network.RVP_BulletHitDebugNetworking;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.ornament.RVP_OrnamentFireworkManager;
import org.ywzj.rvp.sight.RVP_SightFireDisguise;
import org.ywzj.rvp.network.S2CRvpHitIndicator;
import org.ywzj.rvp.physics.RVP_PhysicsOnlyCollisionHelper;
import org.ywzj.rvp.weapon.util.RVP_DamageDecayUtil;
import org.ywzj.rvp.weapon.damage.RVP_DecayContext;
import org.ywzj.rvp.weapon.damage.RVP_HitVehicleListener;
import org.ywzj.rvp.weapon.damage.RVP_VehicleHitboxFactorManager;
import org.ywzj.rvp.weapon.damage.RVP_VehicleHurtScalingHandler;
import org.ywzj.rvp.guidance.RVP_GuidanceMath;
import org.ywzj.rvp.guidance.RVP_GuidanceActiveConfig;
import org.ywzj.rvp.guidance.RVP_GuidancePhaseState;
import org.ywzj.rvp.guidance.RVP_MissileDatalinks;
import org.ywzj.rvp.guidance.RVP_GuidanceModelResolver;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeMath;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_TargetMotionState;
import org.ywzj.rvp.weapon.data.RVP_CollisionData;
import org.ywzj.rvp.weapon.data.RVP_DamageDecayRuleData;
import org.ywzj.rvp.weapon.data.RVP_DamageFactor;
import org.ywzj.rvp.weapon.data.RVP_EffectsData;
import org.ywzj.rvp.weapon.data.RVP_Explosion;
import org.ywzj.rvp.weapon.data.RVP_ParticleProjectileData;
import org.ywzj.rvp.weapon.data.RVP_FuseData;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.fuse.RVP_AirburstRangeStore;
import org.ywzj.rvp.weapon.fuse.RVP_GroundProximityFuseMath;
import org.ywzj.rvp.weapon.data.RVP_DispenserPayloadData;
import org.ywzj.rvp.weapon.effects.RVP_DetonateApplier;
import org.ywzj.rvp.weapon.effects.RVP_DeployedBombChain;
import org.ywzj.rvp.weapon.effects.RVP_DispenserPlacement;
import org.ywzj.rvp.weapon.effects.RVP_HbmEffectBridge;
import org.ywzj.rvp.weapon.effects.RVP_HitPotionEffectService;
import org.ywzj.rvp.weapon.effects.RVP_IncendiaryFire;
import org.ywzj.rvp.weapon.effects.RVP_NapalmAreas;
import org.ywzj.rvp.weapon.effects.RVP_ExplosionDamageFactor;
import org.ywzj.rvp.weapon.effects.RVP_ExplosionImmediatePath;
import org.ywzj.rvp.weapon.effects.RVP_ExplosionVisualSuppression;
import org.ywzj.rvp.weapon.effects.RVP_ProjectileParticleEffects;
import org.ywzj.rvp.weapon.effects.RVP_TerrainOnlyExplosion;
import org.ywzj.rvp.config.RVP_Config;
import org.ywzj.rvp.config.RVP_VehicleExtendedConfigManager;
import org.ywzj.rvp.weapon.visual.RVP_DefaultExplosionVisualService;
import org.ywzj.rvp.weapon.visual.RVP_NuclearExplosionVisualService;
import org.ywzj.rvp.weapon.visual.RVP_AutomaticShockwaveService;
import org.ywzj.rvp.weapon.visual.RVP_RocketFlameRuntimeTuning;
import org.ywzj.rvp.weapon.visual.RVP_TrailSampling;
import org.ywzj.rvp.weapon.visual.RVP_VisualEffects;
import org.ywzj.rvp.weapon.visual.api.RVP_DetonationVisualContext;
import org.ywzj.rvp.weapon.visual.api.RVP_VisualEffectEvent;
import org.ywzj.rvp.weapon.visual.api.RVP_VisualPublishResult;
import org.ywzj.rvp.weapon.impact.RVP_MissileAirTargetImpactFragmentService;
import org.ywzj.rvp.weapon.sound.RVP_SmallCaliberSoundService;
import org.ywzj.rvp.weapon.data.RVP_EnumSubmunitionTrigger;
import org.ywzj.rvp.weapon.submunition.RVP_SubmunitionRunner;
import org.ywzj.rvp.weapon.physics.RVP_WindDriftUtil;
import org.ywzj.rvp.weapon.physics.RVP_UnguidedBallisticMath;
import org.ywzj.rvp.weapon.physics.RVP_WindDirectionUtil;
import org.ywzj.rvp.weapon.physics.RVP_DeploymentMotionUtil;
import org.ywzj.rvp.util.RVP_RadarContactHelper;
import org.ywzj.rvp.compat.RVP_BaseAmmoCompat;
import org.ywzj.rvp.uav.RVP_DeployableCiws;
import org.ywzj.rvp.util.RVP_ChunkPathLoader;
import org.ywzj.rvp.util.RVP_ChunkPathLoadManager;
import org.ywzj.rvp.guidance.trajectorymath.virtualguidance.RVP_VirtualTrajectoryState;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AttackAngleSolution;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AttackAngleState;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileSnapshot;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileKinematics;
import org.ywzj.vehicle.all.AllDamageTypes;
import org.ywzj.vehicle.api.entity.RemoteTickEntity;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.network.Channel;
import org.ywzj.vehicle.network.message.ServerVehicleHurtEntity;
import org.ywzj.vehicle.entity.weapon.AmmoEntity;
import org.ywzj.vehicle.entity.weapon.BulletEntity;
import org.ywzj.vehicle.particle.BulletHoleOption;
import org.ywzj.rvp.radar.RVP_AmmoRadarRcs;
import org.ywzj.rvp.radar.RVP_RadarRoleHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import org.ywzj.vehicle.util.BulletHitResult;
import org.ywzj.vehicle.util.EntityUtil;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.pojo.AimContext;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;

/**
 * Common runtime base for all new RVP projectile entities.
 *
 * <p>It owns generic projectile mechanics: kinematics, fuses, proximity,
 * submunition timing, impact effects, penetration, ricochet and damage falloff.
 * Guidance-specific motion changes are delegated to {@link RVP_GuidanceController}.</p>
 */
public abstract class RVP_BaseBullet extends AmmoEntity implements RemoteTickEntity {

    private static final double PARTICLE_VIEW_DISTANCE = 512.0D;
    private static final double PARTICLE_VIEW_DISTANCE_SQ = PARTICLE_VIEW_DISTANCE * PARTICLE_VIEW_DISTANCE;
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 弹体每 Tick 请求的未来路径窗口。
     * distance = sqrt(motion.x² + motion.z²) * PROJECTILE_CHUNK_HORIZON_TICKS
     * 取 4：Ticket 要等下一 ServerTick START 才分配，再过 1~2 刻才升到 entity-ticking；
     * 只前瞻 1 刻会在每次跨区块边界时等待门冻结 1~3 刻，表现为周期性一顿一顿。 */
    private static final int PROJECTILE_CHUNK_HORIZON_TICKS = 4;
    /** 区块持续无法进入 entity-ticking 时的安全等待上限。 */
    private static final int MAX_PROJECTILE_CHUNK_WAIT_TICKS = 200;
    /** 目标局部加速度估计的限幅，单位格/Tick^2，防止单次同步跳变制造远距虚假提前量。 */
    private static final double MAX_TARGET_ACCELERATION = 2.0D;
    /** 目标加速度指数平滑中原历史值的权重。 */
    private static final double TARGET_ACCELERATION_HISTORY_WEIGHT = 0.55D;

    static final EntityDataAccessor<Integer> DATA_SECOND_PULSE_START_TICK =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.INT);
    static final EntityDataAccessor<Integer> DATA_SECOND_PULSE_BURN_TIME_TICK =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.INT);
    /** 二段推力是否因过载熄火；同步后客户端焰效、尾迹与远程快照同步结束二段燃烧。 */
    static final EntityDataAccessor<Boolean> DATA_SECOND_PULSE_EXTINGUISHED =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.BOOLEAN);
    static final EntityDataAccessor<Boolean> DATA_ACTIVE_RADAR_ON =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.BOOLEAN);
    static final EntityDataAccessor<Boolean> DATA_ACTIVE_RADAR_CATCH =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.BOOLEAN);
    /** 服务端区块等待状态；同步给客户端以暂停尾迹和飞行时钟。 */
    static final EntityDataAccessor<Boolean> DATA_CHUNK_WAITING =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.BOOLEAN);
    /** 已暂停的飞行 Tick 总数；原生 tickCount 仍随世界 Tick 增长。 */
    static final EntityDataAccessor<Integer> DATA_CHUNK_WAIT_TOTAL =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.INT);
    /** 纯粒子弹体视觉开关；随实体生成数据同步，避免客户端首帧绘制 fallback 模型。 */
    public static final EntityDataAccessor<Boolean> DATA_PARTICLE_PROJECTILE =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.BOOLEAN);

    /** 线导视觉线（effects_data.wire_link_enabled）同步字段，客户端渲染器读取。 */
    public static final EntityDataAccessor<Boolean> DATA_WIRE_ENABLED =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.BOOLEAN);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_X =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_Y =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_Z =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_PREV_X =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_PREV_Y =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_PREV_Z =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    /** 线导锚点所在载具的实体 ID（客户端据此找到渲染中的载具，重建锚点消除相位差抖动）。 */
    public static final EntityDataAccessor<Integer> DATA_WIRE_VEHICLE_ID =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.INT);
    /** 线导锚点在载具本地坐标系的偏移（当前/上一 tick），客户端配合载具渲染变换重建世界锚点。 */
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_LOCAL_X =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_LOCAL_Y =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_LOCAL_Z =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_LOCAL_PREV_X =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_LOCAL_PREV_Y =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Float> DATA_WIRE_PIVOT_LOCAL_PREV_Z =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.FLOAT);
    public static final EntityDataAccessor<Boolean> DATA_WIRE_ACTIVE =
            SynchedEntityData.defineId(RVP_BaseBullet.class, EntityDataSerializers.BOOLEAN);

    protected RVP_WeaponData rvpData;
    /** 原始发射点，供虚拟中段准入、越顶及弧形路线共用。 */
    private Vec3 virtualMidcourseLaunchPosition = Vec3.ZERO;
    /** 弧形高抛首次有效的目标坐标，切换辐射源时不重置航程。 */
    @Nullable private Vec3 arcLoftInitialTarget;
    /** 红外越顶路线的独立阶段。 */
    private OverheadLoftStage overheadLoftStage = OverheadLoftStage.UNDECIDED;

    public enum OverheadLoftStage {
        UNDECIDED, DIRECT, APPROACH, DIVE
    }
    /** 专用转换移除标志，使 remove/debug/HITL 清理可区分普通 discard。 */
    private boolean virtualizingMidcourse;
    /** 世界交互恢复后的短暂冷却，单位飞行刻，防止同一位置连续真实/虚拟切换。 */
    private int virtualReentryFlightTick;
    /** 虚拟制导强制耗尽寿命时延后到已恢复实体的当前位置结算，避免额外移动一刻才引爆。 */
    private boolean virtualLifeEndPending;
    /** 读档后发射车尚未加载时保留的制导武器站名称，等待同车重新出现再绑定。 */
    @Nullable private String virtualShooterWeaponUnitId;
    /** 读档后待重绑的实际发射站名称，线导起点不能改绑到别的枪管。 */
    @Nullable private String virtualLaunchWeaponUnitId;
    /** 仅目标适配器置位：本对象代表一条虚拟飞行记录，不是世界中的真实弹体。 */
    private boolean virtualMidcourseTarget;
    /** 客户端虚拟目标采用服务端同步的地面高度；真实弹和服务端对象不设置此值。 */
    @Nullable private Integer virtualMidcourseGroundHeight;
    private boolean virtualEligibilityRejectionLogged;
    /** Snapshot of {@code collision_data.damage_decay} at spawn (decoupled from shared weapon index data). */
    private List<RVP_DamageDecayRuleData> damageDecayRules = List.of();
    protected RVP_EnumWeaponKind weaponKind = RVP_EnumWeaponKind.ROCKET;
    protected AbstractVehicle shooterVehicle;
    /** 发射瞬间捕获的载机世界速度；仅在生成时启用载机速度继承时写入，冷发射期间保持不变。 */
    protected Vec3 launchVehicleVelocity = Vec3.ZERO;
    protected WeaponUnit shooterWeaponUnit;
    /** 实际发射单元（导弹所在的武器站部件），线导起点跟随其出膛管口。 */
    protected WeaponUnit launchWeaponUnit;
    /** 发射时所用的 bolt 索引（-1 表示未匹配），线缆固定在该发射管口，避免轮射后跳到另一管。 */
    protected int wireBoltIndex = -1;
    /** 线导视觉线的发射枢轴世界坐标（服务端每 tick 更新，随武器站枢轴移动）。 */
    protected Vec3 wirePivot = Vec3.ZERO;
    /** 线导视觉线上一 tick 的发射枢轴世界坐标（客户端渲染 partialTick 插值用，消除 20Hz 同步的跳变抖动）。 */
    protected Vec3 wirePivotPrev = Vec3.ZERO;
    /**
     * 匹配失败时的兜底：发射时刻出膛管口相对武器站枢轴的局部偏移。
     * 每 tick 用 枢轴 + 该偏移 跟随武器站，保证线起点稳定在这发导弹实际出膛的管口附近，
     * 绝不跳到另一根管（避免双线/扇面跳变）。
     */
    protected Vec3 wirePivotBase = Vec3.ZERO;
    /** 线导锚点在载具本地坐标系的偏移（服务端每 tick 更新），客户端配合渲染中的载具变换重建锚点，消除运动相位差抖动。 */
    protected Vec3 wirePivotLocal = Vec3.ZERO;
    /** 线导锚点本地偏移上一 tick 值（客户端 partialTick 插值用）。 */
    protected Vec3 wirePivotLocalPrev = Vec3.ZERO;
    protected int coldLaunchTimeTick;
    protected Vec3 coldLaunchVelocity = new Vec3(0, -1, 0);
    /** 下一 Tick 制导与恒速运动使用的当前速率基准，单位格/Tick；允许随动力学损失下降。 */
    protected double currentFlightSpeed;
    /** 已完成航程中的历史峰值速率，单位格/Tick；仅用于统计与虚拟中段快照。 */
    protected double peakFlightSpeed;
    /** Official cannon-style linear friction (machinegun only). */
    protected float cannonFriction = 0.01f;
    /** Official cannon-style positive-down gravity per tick (machinegun only). */
    protected float cannonGravity;
    protected int updateCount;
    /** 攻顶引信已探测到目标并进入延时的 tick（updateCount）；-1 = 未触发。 */
    protected int topAttackTriggerTick = -1;
    /** 攻顶引信触发的子母弹生成位置覆盖（目标正上方，探测时刻导弹高度）；null = 用导弹当前位置。 */
    @Nullable
    protected Vec3 topAttackSpawnPosition;
    /** 智能引信已触发并接管制导（true 时不再重复攻顶探测，改由 {@link #tickSmartFuseGuidance()} 飞向目标点）。 */
    protected boolean smartFuseActive;
    /** 智能引信目标点：检测点正上方 ±随机半径圆内，y = 触发时刻导弹高度。 */
    @Nullable
    protected Vec3 smartFuseTargetPos;
    /** 智能引信触发时的检测目标（用于近炸全额伤害）。 */
    @Nullable
    protected Entity smartFuseDetectEntity;
    /** 可编程空爆测距（米），来自 MCH {@code airburstDist}。 */
    protected int airburstDist;
    protected double airburstTravelled;
    protected boolean airburstTriggered;
    /** Segment used by this tick's hit-scan before motion; programmable airburst must use the same segment. */
    protected Vec3 programmableAirburstSegmentStart = Vec3.ZERO;
    protected Vec3 programmableAirburstSegmentEnd = Vec3.ZERO;
    /** 自毁距离已触发标记（2026-09-29）：防同一发重复触发。 */
    protected boolean selfDestructTriggered;
    /** 沿弹道累计飞行路程（米，与可编程空爆同口径：每 Tick 累加命中扫掠运动段长）。 */
    protected double selfDestructTravelled;
  @Nullable
    protected RVP_SubmunitionRunner submunitionRunner;
    /** 本发装订或雷达上行的 GPS 原始坐标，独立于散布后的制导瞄准点。 */
    @Nullable private Vec3 submunitionGPSTarget;
    /** Child projectiles increment depth; blocks chains beyond {@link org.ywzj.rvp.weapon.submunition.RVP_SubmunitionSpawner#MAX_DEPTH}. */
    protected int submunitionDepth;
    /** 弹体初始化或子体释放时固化的风向单位向量；来源由 wind_data.direction_mode 决定。 */
    private Vec3 inheritedWindDirection = Vec3.ZERO;
    /** 是否启用子弹药分量化部署运动；仅生成器显式初始化且半衰期为正时开启。 */
    private boolean submunitionDeploymentMotionActive;
    /** 不参与部署半衰期的基础弹道速度；负责 Y、显式冲量及后续外力。 */
    private Vec3 deploymentBaseVelocity = Vec3.ZERO;
    /** 子弹药速度散布与母弹水平继承形成的 X/Z 部署速度；Y 恒为 0。 */
    private Vec3 deploymentHorizontalVelocity = Vec3.ZERO;
    /** 子弹药速度散布形成的 Y 部署速度；X/Z 恒为 0，重力和显式附加速度不进入该分量。 */
    private Vec3 deploymentVerticalVelocity = Vec3.ZERO;
    /** 从零独立收敛的风偏速度贡献；不会反向收敛基础弹道或部署速度。 */
    private Vec3 deploymentWindVelocity = Vec3.ZERO;
    /** 上一 Tick 由四个内部速度分量合成的总速度，用于识别碰撞、穿透等外部改速。 */
    private Vec3 deploymentLastComposedVelocity = Vec3.ZERO;
    protected int livingPenetrationLeft;
    protected int wallPenetrationLeft;
    protected final Set<Integer> piercedLivingIds = new HashSet<>();
    /** 直击命中的目标 ID（近炸与直击互斥：同一目标二选一，避免双倍伤害）。 */
    protected final Set<Integer> directHitIds = new HashSet<>();
    /** 已吃近炸全额伤害的目标 ID（近炸触发即全额，即使目标已逃出范围；且不重复触发/叠加）。 */
    protected final Set<Integer> proximityDamagedIds = new HashSet<>();
    /** Completed penetrations (living or solid wall); drives stacked damage decay. */
    protected int penetrationEventCount;
    protected float penetrationDamageMultiplier = 1f;
    protected float penetrationSpeedMultiplier = 1f;
    protected int bounceLeft;
    /** Bounces already applied this flight (prevents re-granting budget after config hot-reload). */
    protected int bouncesConsumed;
    protected float bounceStrength = 0.6f;
    protected int bounceFuseTick;
    protected int bounceFuseCountdown = -1;
    protected float bounceIncidenceAngleMin;
    protected boolean bounceOnVehicle;
    /** 限制贴面反复跳弹导致的单刻重复扫掠。 */
    private static final int MAX_RICOCHETS_PER_TICK = 8;
    /** 当前碰撞段的起点，未扫掠时为空。 */
    private Vec3 collisionSweepStart;
    /** 当前碰撞段的终点，供法线、命中骨和穿墙查询读取。 */
    private Vec3 collisionSweepEnd;
    /** 本段发生跳弹时的真实接触点，未跳弹时为空。 */
    private Vec3 ricochetContact;
    /** 反弹后实际扫过且允许移动的末段，空值表示正常运动。 */
    private Vec3 ricochetDisplacement;

    protected double flightDistance;
    /** 最近一次撞击的入射角（度），用于落点爆炸伤害衰减。 */
    protected float lastImpactIncidenceAngleDeg = Float.NaN;

    /** 当前弹体是否已经在爆点生成过实体烟幕。 */
    private boolean detonationSmokeSpawned;

    @Nullable
    protected BlockHitResult lastBlockHit;

    @Nullable
    protected Entity targetEntity;
    @Nullable
    protected Vec3 targetPos;
    @Nullable
    protected Vec3 lastGuidancePos;
    /** 当前用于 PIP/PRESET 的目标运动快照所属实体 UUID，目标切换时必须清空历史。 */
    @Nullable
    private UUID guidanceMotionTargetUuid;
    /** 目标运动快照当前采样点位置，主要用于诊断和丢失速度时的连续性判断。 */
    @Nullable
    private Vec3 guidanceMotionPosition;
    /** 目标运动快照中的当前速度，单位格/Tick。 */
    private Vec3 guidanceMotionVelocity = Vec3.ZERO;
    /** 目标运动快照中的滤波加速度，单位格/Tick^2。 */
    private Vec3 guidanceMotionAcceleration = Vec3.ZERO;
    /** 加速度估计置信度，范围 0～1；首个样本只启用恒速预测。 */
    private double guidanceMotionConfidence;
    /** 目标运动快照上一采样对应的飞行 Tick，用于计算速度差时间间隔。 */
    private int guidanceMotionSampleTick = Integer.MIN_VALUE;
    /** 本次目标寻的首次执行 PPN 的飞行刻；-1 表示尚未接管，供短时 PIP 混合退坡。 */
    private int ppnHandoverStartTick = -1;
    /** 本次自主捕获可接续高抛瞄点，失锁或换目标后结束原路线的退坡。 */
    private boolean ppnCaptureLoftHandover;
    /** True when launch captured an entity lock snapshot; prevents accidental post-launch retargeting. */
    protected boolean launchTargetSnapshot;
    /** IR seeker temporary retain window for brief off-axis loss. */
    protected int irSeekerGraceUntilTick = Integer.MIN_VALUE;
    private boolean irSeekerLossGraceStarted;
    private boolean terminalIrTargetAcquired;
    /** 末段曾真实捕获并接管的单向锁存；默认 false，脱锁后仍不交还主制导。 */
    private boolean terminalSeekerCaptured;
    /** 导引头关闭期截止 tick（被干扰失锁后 seekerShutOffTime 内不重新搜索）；MIN_VALUE = 未关闭。 */
    protected int seekerShutOffUntilTick = Integer.MIN_VALUE;
    /** 红外弹受热焰弹干扰后等待重新捕获。此时 lastGuidancePos 保存脱锁时的固定瞄准点。 */
    private boolean infraredFlareReacquiring;
    protected final Map<Long, Integer> radiationPulseTickMap = new HashMap<>();
    protected int antiRadiationNextScanTick;
    protected int antiRadiationMemoryLeftTick;
    protected boolean antiRadiationLostPermanent;
    protected boolean antiRadiationSignalAcquired;
    /** [RVP] ARM 预选独占窗口剩余 tick：&gt;0 期间仅预选辐射源（与 ECM 干扰机）可参与制导选择，
     * 其它辐射源不抢制导；窗口耗尽后恢复自主捕获。纯服务端字段，不同步客户端。 */
    protected int armPreselectExclusiveLeftTick;
    /** [RVP] 预选辐射源最后已知位置：独占窗口内预选不可见时的追踪目标。
     * 独立存储，仅发射预选快照与咬住预选时更新，不受 ECM 记忆抖动污染。 */
    @Nullable
    protected Vec3 armPreselectLastPos;

    /** 发动机熄火的 tick 数（服务端计算，通过生成数据包同步到客户端，解决 rvpData null 时持续出烟的问题）。 */
    protected int motorBurnEndTick = Integer.MAX_VALUE;
    /**
     * 生成数据包同步的"发包时飞行 tick"（2026-10-06 尾焰修复）：飞行中途才进入玩家追踪范围的
     * 导弹（来袭弹/远看弹），客户端实体 tickCount 从 0 重数，若燃烧窗口直接用
     * {@code getFlightTickCount()} 会把整个燃烧窗口重放一遍（动力段结束仍喷焰长达数十秒）。
     * 客户端视觉路径用 {@link #clientVisualFlightTickCount()} = 本值 + 本地 tickCount 重建真实飞行进度。
     */
    private int clientSpawnFlightTick;
    /** 普通克隆最近收包的权威飞行进度；MAX_VALUE 表示样本无效，禁止重放发射段。 */
    private int remoteVisualFlightTick = Integer.MAX_VALUE;
    /** 普通克隆收包时的本地世界刻；只算显示经过时间，不与服务端世界时钟相减。 */
    private long remoteVisualSampleGameTime = Long.MIN_VALUE;
    /** 沿用普通弹体显示位置的最多五刻外推边界；不是授权窗口或存活 TTL。 */
    private static final int REMOTE_VISUAL_EXTRAPOLATION_TICKS = 5;
    /**
     * 发动机点火起点（飞行 tick）：= max(ignition_delay_tick, 冷发射时长)，随生成数据包同步。
     * 客户端焰效/尾迹以此做下界——否则延迟点火的导弹出管即喷焰，与服务端运动学脱节
     * （2026-10-03 用户实测：yj20/hq9b/irist 出管滑行段带尾焰）。
     */
    protected int motorIgnitionStartTick = 0;
    protected int secondPulseStartTick = -1;
    /** 二段推力是否因过载熄火；一旦置位，二段结束且不可重新点燃。 */
    protected boolean secondPulseExtinguished;
    /** 二段燃烧期转向角滑动窗口（度/Tick），随虚拟中段运动记忆交接。 */
    private transient final RVP_ManeuverWindow secondPulseManeuverWindow = new RVP_ManeuverWindow();
    /** 本 Tick 制导实际施加的速度方向转角（度），制导前复位。 */
    private transient double lastManeuverTurnDeg;
    /** 本 Tick 制导开始前的速度快照，用于计算实际转向角。 */
    private transient Vec3 maneuverTurnStartVelocity = Vec3.ZERO;
    /** 上一 Tick 起始的竖直速度（格/Tick）；二脉冲顶端点火用它判断"由爬升转为到达顶点"。 */
    private double previousVerticalSpeed;
    /** previousVerticalSpeed 是否已有一帧历史；生成首 Tick 与复位后为 false，禁止凭空判顶点。 */
    private boolean previousVerticalSpeedValid;
    /** 是否为本体远程广播创建的客户端视觉克隆；仅用于远程渲染门控，不参与物理、制导或伤害计算。 */
    private boolean remoteVisualClone;
    /** 是否在 HUD 显示 MSL 指示器，从 weapon data 同步到客户端。 */
    protected boolean showMslIndicator;

    /** 信号尺寸（= 分角度因子的侧向值）：0=不可被雷达/红外探测；红外虚拟箱沿用此值。 */
    protected float signatureSize = 0f;

    /** 弹药分角度雷达信号因子 [迎头, 侧向, 尾向]（misc_data.ammo_radar_rcs_factor，2026-09-17），经生成数据包同步。 */
    protected float radarRcsFront = 1.0f;
    protected float radarRcsSide = 1.0f;
    protected float radarRcsRear = 1.0f;

    /** 本 tick 内直击命中的载具 ID 集合，用于区分 HE 直击与非直击爆炸的 ERA 破坏。 */
    protected final java.util.Set<Integer> directHitVehicleIds = new java.util.HashSet<>();
    /** 只记录最近一次真实实体碰撞，近炸查询不写入；用于同 tick 直击爆炸的精确骨归属。 */
    private org.ywzj.rvp.weapon.damage.RVP_ExplosionHitboxContext.Impact directExplosionHitbox;

    /** 尾焰粒子上帧位置（对标本体 MissileEntity.particlePosO）。 */
    @Nullable
    protected Vec3 particlePosO;
    protected int trailParticleTickO = Integer.MIN_VALUE;
    protected boolean trailMotorBurningO;

    /** 满足常规轨迹粒子生成条件的次数，供命中补渲判断；导弹由客户端实际生成。 */
    protected int trailBroadcastCount;

    /** ARM preselect target vehicle ID (from HUD selection). -1 = none. */
    protected int preselectedVehicleId = -1;
    /** ARM preselect target radar index. -1 = any. */
    protected int preselectedRadarIndex = -1;

    /** ===== ARH 主动雷达制导状态字段（对标本体的 MissileEntity） ===== */
    /** 弹载雷达是否已开机（主动雷达截获状态）。 */
    protected boolean activeRadarOn;
    /** 弹载雷达是否已成功捕获目标（true 后不再依赖载机雷达续标）。 */
    protected boolean activeRadarCatch;
    /** 主动雷达丢失目标后的倒计时 tick。≥60 自毁。 */
    protected int activeRadarLostTargetTick;
    /** 主动雷达开机距离阈值（JSON 中由 active_radar_activation_range 配置）。 */
    protected double activeRadarActivationRange = 1024.0;
    @Nullable
    private ResourceLocation remoteWeaponId;
    private int remoteOwnerId = -1;
    /** 普通炮弹生成包或远距快照记录的发射载具 ID，早于客户端载具对象可用于碰撞过滤。 */
    private int syncedShooterVehicleId = -1;
    @Nullable
    private Vec3 gpsTargetOffset;
    private boolean gpsTargetOffsetResolved;
    private boolean gpsCruiseVerticalResetApplied;

    /** ===== 观瞄视角射弹原点分离（rvp_sight_fire_disguise）===== */
    /** 服务端伪装数据（visualMuzzle/actualSpawn/时长）；普通出弹为 null。 */
    @Nullable
    private RVP_SightFireDisguise sightFireDisguise;
    /** 客户端渲染平移常量 = visualMuzzle − 生成点（readSpawnData 时按当时 position() 冻结）。 */
    @Nullable
    private Vec3 sightDisguiseRenderOffset;
    /** 客户端伪装期结束 tick（disguiseTicks）。 */
    private int sightDisguiseTicks;
    /** 客户端合流结束 tick（disguiseTicks + blendTicks），此后按真实位置渲染。 */
    private int sightDisguiseEndTick;

    /** 出弹器在 addFreshEntity 前调用：烙上观瞄伪装数据（服务端尾迹门控 + 生成包同步共用）。 */
    public void rvp$applySightFireDisguise(RVP_SightFireDisguise disguise) {
        this.sightFireDisguise = disguise;
    }

    /** 服务端伪装数据（含时长配置）；普通出弹为 null。 */
    @Nullable
    public RVP_SightFireDisguise rvp$getSightFireDisguise() {
        return sightFireDisguise;
    }

    /** 客户端渲染平移常量；未伪装为 null。 */
    @Nullable
    public Vec3 rvp$getSightDisguiseRenderOffset() {
        return sightDisguiseRenderOffset;
    }

    public int rvp$getSightDisguiseTicks() {
        return sightDisguiseTicks;
    }

    public int rvp$getSightDisguiseEndTick() {
        return sightDisguiseEndTick;
    }

    /**
     * 模型、曳光和轨迹粒子共用的观瞄出弹视觉平移；两端均从同一个伪装出生点求差。
     */
    public Vec3 rvp$getSightDisguiseVisualOffset(float partialTick) {
        Vec3 offset = sightDisguiseRenderOffset;
        int startTick = sightDisguiseTicks;
        int endTick = sightDisguiseEndTick;
        if (offset == null && sightFireDisguise != null) {
            offset = sightFireDisguise.visualMuzzle().subtract(sightFireDisguise.actualSpawn());
            startTick = sightFireDisguise.disguiseTicks();
            endTick = startTick + Math.max(1, sightFireDisguise.blendTicks());
        }
        if (offset == null || tickCount + partialTick >= endTick) {
            return Vec3.ZERO;
        }
        float t = Mth.clamp((tickCount + partialTick - startTick)
                / (float) Math.max(1, endTick - startTick), 0.0f, 1.0f);
        return offset.scale(1.0f - t * t * (3.0f - 2.0f * t));
    }

    @Nullable
    private Vec3 topAttackLaunchPos;
    @Nullable
    private Vec3 topAttackInitialTargetPos;
    @Nullable
    private Vec3 topAttackApexPos;
    private boolean topAttackApexReached;

    /** ===== 弹道导弹（PRESET 三段式）轨迹参考点 ===== */
    @Nullable
    private Vec3 presetLaunchPos;
    @Nullable
    private Vec3 presetAscentPos;
    @Nullable
    private Vec3 presetOverheadPos;
    private boolean presetInitialized;

    protected int guidanceStageIndex = -1;
    protected int guidanceStageEnteredTick;
    protected final java.util.Map<Integer, Integer> guidanceStageEnteredTicks = new java.util.HashMap<>();
    protected int guidanceOverlapResolveIndex = -1;
    protected final java.util.Set<Integer> guidanceStickyPhaseIndices = new java.util.HashSet<>();
    protected final RVP_GuidancePhaseState guidancePhaseState = new RVP_GuidancePhaseState();
    private final RVP_MissileDatalinks.Flight datalinkFlight = new RVP_MissileDatalinks.Flight();

    public RVP_MissileDatalinks.Flight datalinkFlight() {
        return datalinkFlight;
    }

    /** ===== SACLOS 半自动修正状态（世界坐标 3D 向量，避免 perp 基旋转导致画圆） ===== */
    public Vec3 saclosOffsetVec = Vec3.ZERO;
    public Vec3 saclosVelVec = Vec3.ZERO;
    public Vec3 saclosLastPhysVec = Vec3.ZERO;

    /** ===== 干扰机干扰状态（服务端 SACLOS 制导评估写入，供瞄准点偏移） ===== */
    /** 干扰缓存到期 tick（{@code tickCount < jammingExpireTick} 时沿用缓存结果）。 */
    public int jammingExpireTick = Integer.MIN_VALUE;

    /** ===== DIRCM 激光干扰状态（服务端 DIRCM 运行时写入，与光电干扰机 jamming* 字段族共用） ===== */
    /** 是否被 DIRCM 干扰（激光照射命中瞬间置 true，普通弹永久/弹体级；HITL 弹 3 秒后复位）。 */
    public boolean dircmJammed;
    /** DIRCM 干扰源载具实体 id（-1 = 未被 DIRCM 干扰）。 */
    public int dircmSourceVehicleId = -1;
    /** DIRCM 干扰剩余 tick：HITL 弹干扰恢复倒计时；普通弹不递减（永久）。 */
    public int dircmJamRemainTick;
    /** DIRCM 是否属「人在回路临时干扰」（干扰结束后需恢复制导）。 */
    public boolean dircmHitlTemporary;
    /** DIRCM 干扰偏转强度倍率（写入 jammingStrength 用，DIRCM 复用光电干扰机参数体系）。 */
    public double dircmDeflectStrength = 1.0;
    /** DIRCM 干扰后的"禁止重新指定目标"倒计时 tick：干扰开始置 6 秒（120），期间拒绝操作员重新指定
     *  目标（HITL 弹强制对地面直飞，无法重新截获）。 */
    public int dircmNoRedesignateTick;
    /** DIRCM 永久干扰弹体的自毁倒计时 tick（归零时伴随爆炸移除，避免无制导弹体长期占用实体资源）。 */
    public int dircmSelfDestructTick;
    /** 下次干扰扫描 tick（未命中时避免每 tick 全量扫描）。 */
    public int jammingNextScanTick = Integer.MIN_VALUE;
    /** 干扰机载具实体 id（-1 = 未被干扰）。 */
    public int jammingSourceVehicleId = -1;
    /** 当前干扰强度（0 = 未被干扰）。 */
    public double jammingStrength = 0.0;
    /** 干扰机左右侧符号（+1 = 左侧干扰机 / -1 = 右侧干扰机，0 = 未被干扰）：决定定向偏航方向。 */
    public double jammingSideSign = 0.0;
    /** 被干扰期间每 tick 直接旋转水平速度方向的角度（度）×强度（由干扰机配置写入）。 */
    public double jammingHeadingRate = 2.0;
    /** 干扰瞄准点横向偏移角度（度）：远距离按 tan(θ)×瞄准距离放大（由干扰机配置写入）。 */
    public double jammingOffsetAngleDeg = 8.0;
    /** 干扰瞄准点横向偏移兜底（格）：近距离最小偏移量（由干扰机配置写入）。 */
    public double jammingOffsetBaseBlocks = 20.0;
    /** 干扰瞄准点向下偏移分量（格）×强度：与横向偏移合成「左下/右下」斜向拉偏（由干扰机配置写入）。 */
    public double jammingOffsetDownBlocks = 12.0;
    /** 干扰瞄准点偏移方向（单位向量，服务端低频刷新，方向稳定期间导弹持续偏航）。 */
    public Vec3 jammingOffsetDir = Vec3.ZERO;
    /** 干扰偏移方向下次刷新 tick。 */
    public int jammingOffsetRefreshTick = Integer.MIN_VALUE;
    /** 干扰滞留到期 tick：导弹离开干扰锥后仍保持被干扰状态的宽限窗口（命中时刷新为 tick+10）。 */
    public int jammingGraceExpireTick = Integer.MIN_VALUE;
    /** 诱饵（干扰物）追踪期间不与载具碰撞的到期 tick：每次转锁诱饵刷新为 tick+60，
     * 避免导弹追诱饵沿玩家航线直击（近炸抑制只挡近炸、挡不住机体碰撞）。
     * 窗口取 60 tick（3 秒）：覆盖干扰物脱锁判定的记忆保留期与转锁后 coast 滑行末段，
     * 防止导弹在干扰失效瞬间恢复机体碰撞直击玩家。 */
    private int jamVehicleNoCollisionUntilTick = Integer.MIN_VALUE;
    /** 诱饵期不碰撞载具的宽限窗口（tick）。 */
    private static final int JAM_VEHICLE_COLLISION_GRACE_TICKS = 60;
    /** 干扰保持期截止 tick：脱锁判定成立（干扰物计数超阈值或光学被挡/入烟）但未找到可重锁干扰物、
     * 进入 coast 滑行期间，仍保持「干扰期」语义（近炸抑制 + 不碰撞载具），
     * 避免导弹失目标滑行末段恢复活弹直击玩家。每 tick 干扰判定成立时刷新为 tick+JAM_VEHICLE_COLLISION_GRACE_TICKS。 */
    private int jamGracePeriodUntilTick = Integer.MIN_VALUE;

    /** 因烟雾/光学视线被挡导致脱锁的永久标记：一旦置位，导弹不再进入任何复锁扫描流程（与诱饵转锁分隔）。 */
    private boolean smokeBreakLock = false;

    /** ===== 主动ECM干扰状态（服务端 RVP_EcmActiveManager 写入） ===== */
    /** 主动ECM干扰剩余 tick（>0 表示正被主动ECM干扰，需阻断中继/照射/链路）。 */
    public int ecmActiveJamRemainTick;
    /** 主动ECM对ARH的"禁止重新截获"标记（ARH 在中继期被干扰后即使导引头开机也不重扫）。 */
    public boolean ecmActiveNoReacquire;
    /** 主动ECM对GPS的落点偏移是否已施加（一次性，避免每 tick 累积抖动）。 */
    public boolean ecmGPSOffsetApplied;

    /**
     * [RVP] RADAR 模式上行改靶标记（2026-10-02，GPS 模式参数化）：发射瞬间射手处于 GPS
     * RADAR 模式且成功标记雷达锁目标（含 25m 离地门）时由 {@code RVP_ProjectileSpawner}
     * 置位；{@code RVP_GPSRadarUplinkManager} 只对置位弹按武器配置周期在途改靶。
     * 运行时标记不入 NBT（存档恢复的旧弹不再参与改靶，保持发射时目标快照）。
     */
    public boolean radarUplinkTargeting;

    /** 烟雾脱锁后的固定惯导落点（脱锁瞬间算一次）：Y 取最后目标高度、X/Z 在烟雾 AABB 内且远离最后目标；无则回退 lastGuidancePos。 */
    @Nullable
    private Vec3 smokeInertialPoint = null;

    @Nullable
    protected RVP_EnumGuidanceType activeSourceType;
    @Nullable
    protected String activeStageName;
    /** Set when MCLOS {@code take_over_motion} applied wire-direct steering this tick. */
    private boolean guidanceWireDirectApplied;
    /** 本 Tick 已提交的气动速度和预算，供推进使用；制导前复位，不持久化或同步。 */
    @Nullable
    private transient RVP_AttackAngleSolution attackAngleSolution;
    /** 跨 Tick 俯仰角速度，度/Tick；仅权威模拟使用，虚拟化时一并交接。 */
    private double attackPitchRateDeg;
    /** 跨 Tick 偏航角速度，度/Tick；无滚转轴，不向客户端增加同步字段。 */
    private double attackYawRateDeg;
    /** 当前服务端 Tick 是否已有 PRESET 制导写入速度，供冷发射与发动机接管重叠时保留制导结果。 */
    private boolean presetGuidanceMotionAppliedThisTick;
    /** 冷发射窗口内是否曾经成功写入过 PRESET 制导速度，防止单 Tick 制导源抖动把弹体掰回竖直。 */
    private boolean presetGuidanceMotionAppliedDuringLaunch;
    /**
     * 本 Tick 气动转向使用率 λ，范围 0～1，默认 0；仅服务端运动结算读取。
     * 该瞬态值每 Tick 制导前复位，不持久化、不参与网络同步。
     */
    private transient double aeroLoadFactor;
    /** 当前一次连续区块等待已经实际暂停的 Tick 数。 */
    private int chunkWaitTicks;
    /** 是否由炮火支援无载具入口显式启用远程 Chunk 路径；普通弹体默认关闭。 */
    private boolean remoteChunkPathEnabled;
    /** 仅记录经服务端核验的吊舱支援来源，独立于远程区块策略、武器 ID 和射手。 */
    private boolean podFireSupport;

    public RVP_BaseBullet(EntityType<? extends Projectile> type, Level level, ResourceLocation weaponId) {
        super(type, level, weaponId);
        this.keepChunkLoaded = false;
    }

    public RVP_BaseBullet(EntityType<? extends Projectile> type, Level level) {
        this(type, level, null);
    }

    @Override
    public void writeData(CompoundTag data) {
        ResourceLocation weaponId = getWeaponId();
        if (weaponId != null) {
            data.putString("weaponId", weaponId.toString());
        }
        data.putString("weaponKind", getWeaponKind().name());
        if (getOwner() != null) {
            data.putInt("ownerId", getOwner().getId());
        }
        if (shooterVehicle != null) {
            data.putInt("shooterVehicleId", shooterVehicle.getId());
        }
        writeRemoteVec3(data, "targetPos", targetPos);
        writeRemoteVec3(data, "lastGuidancePos", lastGuidancePos);
        writeRemoteVec3(data, "gpsTargetOffset", gpsTargetOffset);
        writeRemoteVec3(data, "topAttackLaunchPos", topAttackLaunchPos);
        writeRemoteVec3(data, "topAttackInitialTargetPos", topAttackInitialTargetPos);
        writeRemoteVec3(data, "topAttackApexPos", topAttackApexPos);
        data.putBoolean("topAttackApexReached", topAttackApexReached);
        writeRemoteVec3(data, "presetLaunchPos", presetLaunchPos);
        writeRemoteVec3(data, "presetAscentPos", presetAscentPos);
        writeRemoteVec3(data, "presetOverheadPos", presetOverheadPos);
        data.putBoolean("presetInitialized", presetInitialized);
        data.putInt("coldLaunchTimeTick", coldLaunchTimeTick);
        writeRemoteVec3(data, "coldLaunchVelocity", coldLaunchVelocity);
        data.putBoolean("launchTargetSnapshot", launchTargetSnapshot);
        data.putInt("irSeekerGraceUntilTick", irSeekerGraceUntilTick);
        data.putBoolean("terminalIrTargetAcquired", terminalIrTargetAcquired);
        data.putBoolean("terminalSeekerCaptured", terminalSeekerCaptured);
        data.putBoolean("remoteChunkPathEnabled", remoteChunkPathEnabled);
        // 调用权威飞行时钟，发送已扣除区块等待的显示样本；一级窗口不混用最终燃尽保持期。
        data.putInt("displayFlightTick", getFlightTickCount());
        data.putInt("motorBurnEndTick", motorBurnEndTick);
        data.putBoolean("secondPulseExtinguished", secondPulseExtinguished);
    }

    @Override
    public void readData(CompoundTag data) {
        // 每次真实远程/雷达数据读取只登记本地接收版本，供虚拟显示交接区分同一客户端刻的更新。
        remoteVisualUpdateRevision++;
        // 调用本体 RemoteTickEntity 的远程数据接收入口：标记当前对象为超视距客户端视觉克隆，
        // 供 RVP 类型化弹体渲染器改用服务端燃烧快照，避免读取未同步的本地发动机默认状态。
        remoteVisualClone = true;
        // 只替换视觉采样基准，不把上次本地经过时间再加一次，也不写入实体 tickCount。
        int sampledFlight = data.contains("displayFlightTick", Tag.TAG_INT) ? data.getInt("displayFlightTick") : -1;
        remoteVisualFlightTick = sampledFlight >= 0 ? sampledFlight : Integer.MAX_VALUE;
        int sampledEnd = data.contains("motorBurnEndTick", Tag.TAG_INT) ? data.getInt("motorBurnEndTick") : -1;
        motorBurnEndTick = sampledEnd > 0 ? sampledEnd : Integer.MAX_VALUE;
        secondPulseExtinguished = data.getBoolean("secondPulseExtinguished");
        entityData.set(DATA_SECOND_PULSE_EXTINGUISHED, secondPulseExtinguished);
        remoteVisualSampleGameTime = level().getGameTime();
        if (data.contains("weaponId")) {
            ResourceLocation weaponId = ResourceLocation.tryParse(data.getString("weaponId"));
            if (weaponId != null) {
                remoteWeaponId = weaponId;
            }
        }
        if (data.contains("weaponKind")) {
            try {
                this.weaponKind = RVP_EnumWeaponKind.valueOf(data.getString("weaponKind"));
            } catch (IllegalArgumentException ignored) {
                this.weaponKind = RVP_EnumWeaponKind.ROCKET;
            }
        }
        remoteOwnerId = data.contains("ownerId") ? data.getInt("ownerId") : -1;
        syncedShooterVehicleId = data.contains("shooterVehicleId") ? data.getInt("shooterVehicleId") : -1;
        targetPos = readRemoteVec3(data, "targetPos");
        lastGuidancePos = readRemoteVec3(data, "lastGuidancePos");
        gpsTargetOffset = readRemoteVec3(data, "gpsTargetOffset");
        topAttackLaunchPos = readRemoteVec3(data, "topAttackLaunchPos");
        topAttackInitialTargetPos = readRemoteVec3(data, "topAttackInitialTargetPos");
        topAttackApexPos = readRemoteVec3(data, "topAttackApexPos");
        topAttackApexReached = data.getBoolean("topAttackApexReached");
        presetLaunchPos = readRemoteVec3(data, "presetLaunchPos");
        presetAscentPos = readRemoteVec3(data, "presetAscentPos");
        presetOverheadPos = readRemoteVec3(data, "presetOverheadPos");
        presetInitialized = data.getBoolean("presetInitialized");
        coldLaunchTimeTick = Math.max(data.getInt("coldLaunchTimeTick"), 0);
        Vec3 readColdLaunchVelocity = readRemoteVec3(data, "coldLaunchVelocity");
        coldLaunchVelocity = readColdLaunchVelocity != null ? readColdLaunchVelocity : new Vec3(0, -1, 0);
        gpsTargetOffsetResolved = gpsTargetOffset != null;
        launchTargetSnapshot = data.getBoolean("launchTargetSnapshot");
        irSeekerGraceUntilTick = data.contains("irSeekerGraceUntilTick") ? data.getInt("irSeekerGraceUntilTick") : Integer.MIN_VALUE;
        terminalIrTargetAcquired = data.getBoolean("terminalIrTargetAcquired");
        terminalSeekerCaptured = data.getBoolean("terminalSeekerCaptured");
        remoteChunkPathEnabled = data.getBoolean("remoteChunkPathEnabled");
        // 广播克隆继承分角度雷达因子（2026-09-19）：克隆 radarRcs* 字段默认恒 1，会使隐身弹
        // （如 [0.08,0.35,0.18]）的超视距广播克隆以标称 RCS 出现在雷达上（隐身失效）；
        // remoteWeaponId 已随广播数据同步，此处按客户端武器配置解析并写入克隆因子
        if (remoteWeaponId != null) {
            RVP_WeaponData remoteConfig = getResolvedWeaponConfig();
            if (remoteConfig != null) {
                float[] rcs = remoteConfig.getAmmoRadarRcsFactor();
                this.radarRcsFront = rcs[0];
                this.radarRcsSide = rcs[1];
                this.radarRcsRear = rcs[2];
                this.signatureSize = rcs[1];
            }
        }
        // 调用同一类型化配置入口，双向恢复克隆的纯粒子模式；不运行生成包初始化或物理 Tick。
        this.entityData.set(DATA_PARTICLE_PROJECTILE, getParticleProjectileData().isEnabled());
        resolveRemoteRefs();
    }

    @Override
    public void remoteTick() {
        resolveRemoteRefs();
    }

    /** @return 当前弹体是否由本体远程广播链创建为客户端视觉克隆。 */
    public final boolean isRemoteVisualClone() {
        return remoteVisualClone;
    }

    /** 仅本地运行时接收版本，不入存档、不新增网络字段，也不影响任何飞行或燃烧计数。 */
    public final long getRemoteVisualUpdateRevision() { return remoteVisualUpdateRevision; }

    /** 远程显示数据的本地接收版本；同刻多次 readData 仍能区分，避免恢复时误认旧雷达代理。 */
    private long remoteVisualUpdateRevision;

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        this.entityData.define(DATA_SECOND_PULSE_START_TICK, -1);
        this.entityData.define(DATA_SECOND_PULSE_BURN_TIME_TICK, 0);
        this.entityData.define(DATA_SECOND_PULSE_EXTINGUISHED, false);
        this.entityData.define(DATA_ACTIVE_RADAR_ON, false);
        this.entityData.define(DATA_ACTIVE_RADAR_CATCH, false);
        this.entityData.define(DATA_CHUNK_WAITING, false);
        this.entityData.define(DATA_CHUNK_WAIT_TOTAL, 0);
        this.entityData.define(DATA_PARTICLE_PROJECTILE, false);
        this.entityData.define(DATA_WIRE_ENABLED, false);
        this.entityData.define(DATA_WIRE_PIVOT_X, 0.0f);
        this.entityData.define(DATA_WIRE_PIVOT_Y, 0.0f);
        this.entityData.define(DATA_WIRE_PIVOT_Z, 0.0f);
        this.entityData.define(DATA_WIRE_PIVOT_PREV_X, 0.0f);
        this.entityData.define(DATA_WIRE_PIVOT_PREV_Y, 0.0f);
        this.entityData.define(DATA_WIRE_PIVOT_PREV_Z, 0.0f);
        this.entityData.define(DATA_WIRE_VEHICLE_ID, -1);
        this.entityData.define(DATA_WIRE_PIVOT_LOCAL_X, 0.0f);
        this.entityData.define(DATA_WIRE_PIVOT_LOCAL_Y, 0.0f);
        this.entityData.define(DATA_WIRE_PIVOT_LOCAL_Z, 0.0f);
        this.entityData.define(DATA_WIRE_PIVOT_LOCAL_PREV_X, 0.0f);
        this.entityData.define(DATA_WIRE_PIVOT_LOCAL_PREV_Y, 0.0f);
        this.entityData.define(DATA_WIRE_PIVOT_LOCAL_PREV_Z, 0.0f);
        this.entityData.define(DATA_WIRE_ACTIVE, false);
    }

    public void initFromWeapon(RVP_WeaponData data, RVP_EnumWeaponKind kind, AbstractVehicle vehicle, LivingEntity shooter,
                               Vec3 spawnPos, AimRot aim, Vec3 initialMotion) {
        this.rvpData = data;
        // 碰撞箱边长（2026-10-07 新参数 collision_box_size）：服务端权威口径，默认 1/16 格历史行为
        applyCollisionBoxSize(data.getProjectileData().getCollisionBoxSize());
        this.damageDecayRules = List.copyOf(data.getDamageDecayRules());
        this.weaponKind = kind == null ? RVP_EnumWeaponKind.ROCKET : kind;
        this.shooterVehicle = vehicle;
        this.vehicle = vehicle;
        this.setOwner(shooter);
        this.damage = data.getDirectDamage();
        this.headShot = data.getHeadshotMultiplier();
        this.explosion = data.getExplosionData();
        this.life = data.getLife();
        // 计算发动机熄火 tick，供客户端尾焰控制（rvpData 不传客户端）
        refreshMotorBurnWindow();
        this.secondPulseStartTick = -1;
        this.entityData.set(DATA_SECOND_PULSE_START_TICK, -1);
        this.entityData.set(DATA_SECOND_PULSE_BURN_TIME_TICK, 0);
        this.secondPulseExtinguished = false;
        this.entityData.set(DATA_SECOND_PULSE_EXTINGUISHED, false);
        this.secondPulseManeuverWindow.reset(1);
        this.lastManeuverTurnDeg = 0.0;
        this.maneuverTurnStartVelocity = Vec3.ZERO;
        // 调用本项目顶点检测复位入口：新弹没有上一帧竖直速度，首 Tick 不能直接判顶点。
        this.previousVerticalSpeed = 0.0D;
        this.previousVerticalSpeedValid = false;
        this.showMslIndicator = data.isShowMslIndicator();
        boolean wireEnabled = data.getEffectsData().isWireLinkEnabled();
        this.entityData.set(DATA_WIRE_ENABLED, wireEnabled);
        // 读取本项目粒子弹体数据并同步渲染开关，确保客户端配置解析前也不会闪现 fallback 模型。
        this.entityData.set(DATA_PARTICLE_PROJECTILE,
                data.getEffectsData().getParticleProjectileData().isEnabled());
        if (wireEnabled) {
            this.wirePivot = spawnPos;
            this.wirePivotPrev = spawnPos;
            this.entityData.set(DATA_WIRE_PIVOT_X, (float) spawnPos.x);
            this.entityData.set(DATA_WIRE_PIVOT_Y, (float) spawnPos.y);
            this.entityData.set(DATA_WIRE_PIVOT_Z, (float) spawnPos.z);
            this.entityData.set(DATA_WIRE_PIVOT_PREV_X, (float) spawnPos.x);
            this.entityData.set(DATA_WIRE_PIVOT_PREV_Y, (float) spawnPos.y);
            this.entityData.set(DATA_WIRE_PIVOT_PREV_Z, (float) spawnPos.z);
            this.entityData.set(DATA_WIRE_ACTIVE, false);
            if (vehicle != null) {
                // 初始化本地坐标系偏移：客户端据此配合渲染中的载具变换重建锚点
                this.entityData.set(DATA_WIRE_VEHICLE_ID, vehicle.getId());
                Vector3f local = new Vector3f(
                        (float) (spawnPos.x - vehicle.position().x),
                        (float) (spawnPos.y - vehicle.position().y),
                        (float) (spawnPos.z - vehicle.position().z));
                vehicle.rotYXZ().invert().transform(local);
                this.wirePivotLocal = new Vec3(local.x, local.y, local.z);
                this.wirePivotLocalPrev = this.wirePivotLocal;
                this.entityData.set(DATA_WIRE_PIVOT_LOCAL_X, local.x);
                this.entityData.set(DATA_WIRE_PIVOT_LOCAL_Y, local.y);
                this.entityData.set(DATA_WIRE_PIVOT_LOCAL_Z, local.z);
                this.entityData.set(DATA_WIRE_PIVOT_LOCAL_PREV_X, local.x);
                this.entityData.set(DATA_WIRE_PIVOT_LOCAL_PREV_Y, local.y);
                this.entityData.set(DATA_WIRE_PIVOT_LOCAL_PREV_Z, local.z);
            }
        }
        // 2026-09-17 弹药分角度雷达信号：三档 [迎头, 侧向, 尾向] 取代旧均匀倍率
        // signal_intensity_factor_on_radar；侧向值兼作均匀信号尺寸（红外虚拟箱等遗留消费）。
        float[] ammoRcs = data.getAmmoRadarRcsFactor();
        this.radarRcsFront = ammoRcs[0];
        this.radarRcsSide = ammoRcs[1];
        this.radarRcsRear = ammoRcs[2];
        this.signatureSize = ammoRcs[1];
        this.submunitionRunner = RVP_SubmunitionRunner.create(data.getSubmunitionData(), submunitionDepth);
        this.livingPenetrationLeft = data.getLivingPenetration();
        this.wallPenetrationLeft = data.getWallPenetration();
        this.piercedLivingIds.clear();
        this.penetrationEventCount = 0;
        this.penetrationDamageMultiplier = data.getPenetrationDamageMultiplier();
        this.penetrationSpeedMultiplier = data.getPenetrationSpeedMultiplier();
        this.bouncesConsumed = 0;
        this.bounceLeft = data.getBounce();
        this.bounceStrength = data.getBounceStrength();
        this.bounceFuseTick = data.getBounceFuseTick();
        this.bounceIncidenceAngleMin = data.getBounceIncidenceAngle();
        this.bounceOnVehicle = data.isBounceOnVehicle();
        Vec3 spawnMotion = initialMotion;
        if (usesCannonBallistics(kind)) {
            this.cannonFriction = data.getCannonFriction();
            this.cannonGravity = data.getCannonGravity();
            this.currentFlightSpeed = Math.max(spawnMotion.length(), RVP_ProjectileSpeedMath.MIN_REFERENCE_SPEED);
        } else {
            float projectileSpeed = data.getProjectileVelocity();
            if (data.getProjectileData().isRocketEngineMisconfigured()) {
                LOGGER.warn(
                        "Weapon {} has_rocket_engine=true but missing mass/thrust/motor_burn_time; using simplified ballistics",
                        data.getWeaponId());
            } else if (!data.usesPropulsion() && kind == RVP_EnumWeaponKind.ROCKET && projectileSpeed > 4f) {
                // Legacy high-speed rockets without propulsion: scale once at spawn (was wrongly applied every tick).
                spawnMotion = spawnMotion.scale(projectileSpeed / 4f);
            }
            this.currentFlightSpeed = Math.max(Math.max(spawnMotion.length(), projectileSpeed),
                    RVP_ProjectileSpeedMath.MIN_REFERENCE_SPEED);
        }
        this.peakFlightSpeed = this.currentFlightSpeed;
        this.setPos(spawnPos);
        this.setDeltaMovement(spawnMotion);
        this.virtualMidcourseLaunchPosition = spawnPos;
        var wind = data.getProjectileData().getWindData();
        var fixedWindAngle = wind.isEnabled()
                ? wind.getFixedNorthAngleDegrees()
                : OptionalDouble.empty();
        if (fixedWindAngle.isPresent()) {
            // 调用本项目固定风向解析工具：首发弹体及子弹药初始化时固化世界水平风向。
            this.inheritedWindDirection = RVP_WindDirectionUtil.resolveFixedNorth(
                    fixedWindAngle.getAsDouble());
        } else {
            this.inheritedWindDirection = Vec3.ZERO;
        }
        RVP_ProjectileLifecycleDebug.noteInitialized(this);
    }

    public int getSubmunitionDepth() {
        return submunitionDepth;
    }

    public void setSubmunitionDepth(int depth) {
        this.submunitionDepth = Math.max(depth, 0);
        RVP_ProjectileLifecycleDebug.noteEvent(this,
                RVP_ProjectileLifecycleDebug.Event.SUBMUNITION_TRIGGER,
                () -> "action=set_depth depth=" + submunitionDepth);
    }

    /**
     * 子弹药生成时调用：按子体风漂配置固化固定世界风向，或读取母弹释放 Tick 的当前朝向反向。
     */
    public void captureWindDirectionFromParent(RVP_BaseBullet parent) {
        if (rvpData == null) {
            inheritedWindDirection = Vec3.ZERO;
            return;
        }
        var wind = rvpData.getProjectileData().getWindData();
        if (!wind.isEnabled()) {
            inheritedWindDirection = Vec3.ZERO;
            return;
        }
        var fixedWindAngle = wind.getFixedNorthAngleDegrees();
        if (fixedWindAngle.isPresent()) {
            // 调用本项目固定风向解析工具：固定模式不依赖母弹姿态，直接固化世界水平风向。
            inheritedWindDirection = RVP_WindDirectionUtil.resolveFixedNorth(
                    fixedWindAngle.getAsDouble());
            return;
        }
        if (parent == null || !wind.isParentFacingReverse()) {
            inheritedWindDirection = Vec3.ZERO;
            return;
        }
        // 调用本项目风向解析工具：正常路径只认释放 Tick 当前旋转朝向，速度仅作垂直退化回退。
        inheritedWindDirection = RVP_WindDirectionUtil.resolveParentFacingReverse(
                parent.getLookAngle(), parent.getDeltaMovement(), wind.getVerticalFactor());
    }

    public Vec3 getInheritedWindDirection() {
        return inheritedWindDirection;
    }

    /**
     * 子弹药生成器在总初速写入后调用，按已启用的半衰期拆分部署 X/Z、散布 Y 与其余基础速度。
     * 水平和纵向半衰期均未配置正数，或推进弹体保持原运动链路，不建立额外运行时状态。
     */
    public void initializeSubmunitionDeploymentMotion(Vec3 deploymentVelocity) {
        if (rvpData == null || rvpData.usesPropulsion() || usesCannonBallistics()) {
            return;
        }
        float horizontalHalfLife = rvpData.getProjectileData().getDeploymentHorizontalHalfLifeTicks();
        float verticalHalfLife = rvpData.getProjectileData().getDeploymentVerticalHalfLifeTicks();
        if ((horizontalHalfLife <= 0f && verticalHalfLife <= 0f) || deploymentVelocity == null) {
            return;
        }
        deploymentHorizontalVelocity = horizontalHalfLife > 0f
                ? new Vec3(deploymentVelocity.x, 0.0D, deploymentVelocity.z)
                : Vec3.ZERO;
        deploymentVerticalVelocity = verticalHalfLife > 0f
                ? new Vec3(0.0D, deploymentVelocity.y, 0.0D)
                : Vec3.ZERO;
        deploymentBaseVelocity = getDeltaMovement()
                .subtract(deploymentHorizontalVelocity)
                .subtract(deploymentVerticalVelocity);
        deploymentWindVelocity = Vec3.ZERO;
        deploymentLastComposedVelocity = getDeltaMovement();
        submunitionDeploymentMotionActive = true;
    }

    /** Renderer 与粒子桥读取模式；真实实体使用同步标记，远程克隆按当前武器配置恢复。 */
    public boolean isParticleProjectileVisual() {
        if (remoteVisualClone) {
            // 克隆没有生成包标记；配置暂缺或重载后按当前索引重读，避免遗留 true 或永久丢失粒子模式。
            entityData.set(DATA_PARTICLE_PROJECTILE, getParticleProjectileData().isEnabled());
        }
        return entityData.get(DATA_PARTICLE_PROJECTILE);
    }

    /** 客户端粒子发射器读取当前武器的通用粒子视觉参数，不按武器 ID 分支。 */
    public RVP_ParticleProjectileData getParticleProjectileData() {
        RVP_WeaponData config = resolveWeaponConfig();
        return config == null
                ? new RVP_ParticleProjectileData()
                : config.getEffectsData().getParticleProjectileData();
    }

    public void disableSubmunitionReleases() {
        if (submunitionRunner != null) {
            submunitionRunner.disableAll();
        }
    }

    public void setSubmunitionGPSTarget(@Nullable Vec3 target) {
        if (rvpData != null && rvpData.getSubmunitionData().getGPSReleaseMaxDistance() > 0f) {
            submunitionGPSTarget = target;
        }
    }

    private boolean submunitionGPSRangeAllows(Vec3 triggerPosition) {
        return submunitionRunner == null || submunitionRunner.gpsRangeAllows(submunitionGPSTarget, triggerPosition);
    }

    protected boolean trySubmunitionTrigger(RVP_EnumSubmunitionTrigger trigger, Vec3 triggerPosition,
                                            @Nullable Vec3 anchor) {
        if (submunitionRunner == null || level().isClientSide()) {
            RVP_TopAttackDebug.noteSpawn(this, "SUBMUN skip runner=nullOrClient runner="
                    + (submunitionRunner != null) + " trigger=" + trigger);
            return false;
        }
        if (!submunitionGPSRangeAllows(triggerPosition)) {
            return false;
        }
        boolean fired = submunitionRunner.fireTrigger(this, trigger, anchor);
        RVP_TopAttackDebug.noteSpawn(this, "SUBMUN trigger=" + trigger + " fired=" + fired);
        if (fired) {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.SUBMUNITION_TRIGGER,
                    () -> "trigger=" + trigger + " action=parent_discard");
        }
        return fired;
    }

    /** 从炮塔武器槽读取 R 键测距结果（发射前由 {@link RVP_ProjectileSpawner} 调用）。 */
    public void bindProgrammableAirburstRange(WeaponUnit unit, int weaponIndex) {
        if (rvpData == null || shooterVehicle == null || unit == null
                || !rvpData.getFuseData().isProgrammableAirburst()) {
            airburstDist = 0;
            return;
        }
        airburstDist = RVP_AirburstRangeStore.get(shooterVehicle, unit, weaponIndex);
    }

    @Nullable
    public RVP_WeaponData getRvpData() {
        return rvpData;
    }

    /** 获取信号尺寸（= 分角度因子的侧向值，红外虚拟箱沿用）；0 表示不可被雷达/红外探测。 */
    public float getSignatureSize() {
        return signatureSize;
    }

    /**
     * 朝向观察者方向的雷达信号因子（2026-09-17 弹药分角度 RCS）：按弹体速度方向与
     * "弹体→观察者"方向的夹角，在 [迎头, 侧向, 尾向] 三档间做与战机同款的 sin³ 插值——
     * 迎头突防（弹头指向雷达）信号最小，侧掠/过顶暴露，飞离最大。
     * 速度趋近零（如刚投放的炸弹）回退侧向值；无配置（三档全 1）恒 1.0。
     */
    public float getRadarSignatureTowards(Vec3 observerPos) {
        Vec3 velocity = this.getDeltaMovement();
        return RVP_AmmoRadarRcs.factorTowards(
                velocity.x, velocity.y, velocity.z,
                this.getX(), this.getY(), this.getZ(),
                observerPos.x, observerPos.y, observerPos.z,
                radarRcsFront, radarRcsSide, radarRcsRear);
    }

    public boolean isRadarDetectableAmmo() {
        // 2026-09-19 修复：广播克隆实体（serverEntities 超视距克隆，无 initFromWeapon/生成包数据）
        // 的 signatureSize 保持字段默认 0，但 radarRcs* 默认 1.0——可探测判定补上 radarRcsSide，
        // 使 BVR 广播克隆进入雷达探测表（克隆分角度因子恒 1，探测半径 = maxScan）。
        // 配置微小 ammo_radar_rcs_factor（如 0.01）的隐身弹在克隆上同样按 1 处理（当前广播数据
        // 不携带分角度因子，超视距克隆统一按标称 RCS 探测）。
        return (signatureSize > 0f || radarRcsSide > 0f) && weaponKind != RVP_EnumWeaponKind.MACHINEGUN;
    }

    public int getProgrammedAirburstDistance() {
        return airburstDist;
    }

    /** True while the active guidance phase uses live laser or HITL designation. */
    public boolean rvp$isInSaclosGuidanceStage() {
        RVP_WeaponData data = resolveWeaponConfig();
        if (data == null) {
            return false;
        }
        // 用刚解析的配置判断交接，包括只有武器索引的显示实体。
        RVP_GuidanceActiveConfig config = guidancePhaseState.resolveEffectiveConfig(data, terminalSeekerCaptured);
        if (config.tickRange() != null && !config.tickRange().contains(getFlightTickCount())) {
            return false;
        }
        RVP_EnumGuidanceType active = config.guidanceType();
        return active == RVP_EnumGuidanceType.LH
                || active == RVP_EnumGuidanceType.SALH
                || active == RVP_EnumGuidanceType.HITL_TV;
    }

    /** Live spawn config, or reload from the weapon index when {@link #rvpData} was not kept. */
    @Nullable
    protected RVP_WeaponData resolveWeaponConfig() {
        if (rvpData != null) {
            return rvpData;
        }
        ResourceLocation id = getWeaponId();
        if (id == null) {
            return null;
        }
        return CommonAssetsManager.vehicleWeaponManager().getIndex(id)
                .map(index -> index.data() instanceof RVP_WeaponData weaponData ? weaponData : null)
                .orElse(null);
    }

    /**
     * 客户端安全地取回当前武器的 RVP 配置（{@link #resolveWeaponConfig()} 的公共只读出口）。
     *
     * <p>{@link #rvpData} 只在服务端 {@code initFromWeapon} 赋值，<b>不随生成数据包同步到客户端</b>
     * （客户端 {@code readSpawnData} 只同步 {@code motorBurnEndTick} 等标量）。因此客户端渲染、
     * 粒子、HUD 等代码必须走本方法，按已同步的 {@code weaponId} 查 {@link CommonAssetsManager}
     * 武器索引取回同一份配置；<b>禁止</b>用 {@link #getRvpData()} 是否为 {@code null} 做门控——
     * 它在客户端恒为 {@code null}，会把整段逻辑静默吞掉（2026-09-14 导弹尾焰无渲染即此因）。</p>
     *
     * @return 当前武器配置；客户端武器数据尚未加载时返回 {@code null}
     */
    @Nullable
    public RVP_WeaponData getResolvedWeaponConfig() {
        // 调用本项目配置解析：服务端返回 spawn 期持有的配置，客户端按 weaponId 查公共武器索引
        return resolveWeaponConfig();
    }

    protected List<RVP_DamageDecayRuleData> damageDecayRules() {
        if (!damageDecayRules.isEmpty()) {
            return damageDecayRules;
        }
        RVP_WeaponData config = resolveWeaponConfig();
        if (config == null) {
            return Collections.emptyList();
        }
        List<RVP_DamageDecayRuleData> loaded = config.getDamageDecayRules();
        if (!loaded.isEmpty()) {
            damageDecayRules = List.copyOf(loaded);
        }
        return damageDecayRules;
    }

    @Override
    public ResourceLocation getWeaponId() {
        ResourceLocation weaponId = super.getWeaponId();
        return weaponId != null ? weaponId : remoteWeaponId;
    }

    /** Distance in meters for decay sampling (includes the current tick segment before motion integration). */
    protected float decaySampleDistanceM() {
        Vec3 start = collisionSegmentStart();
        Vec3 end = collisionSegmentEnd();
        return (float) (flightDistance + start.distanceTo(end));
    }

    /**
     * 直击命中点的真实已飞行距离（格）：已完成航段累计 + 当前碰撞段起点到命中点的距离。
     * 不把本 Tick 尚未走完的整段计划位移计入，避免在命中点生成的子弹药贴脸命中时按生成速度白吃距离衰减。
     */
    protected float directHitDecayDistanceM(Vec3 hitLocation) {
        return (float) (flightDistance + collisionSegmentStart().distanceTo(hitLocation));
    }

    public RVP_EnumWeaponKind getWeaponKind() {
        if (rvpData != null) {
            return rvpData.getWeaponKind();
        }
        if (remoteWeaponId != null || super.getWeaponId() != null) {
            RVP_WeaponData config = resolveWeaponConfig();
            if (config != null) {
                this.weaponKind = config.getWeaponKind();
            }
        }
        return weaponKind;
    }

    /** 本体 AmmoEntity 默认所有弹体发光；RVP 仅机枪/机炮弹体保留本体动态光。 */
    @Override
    public boolean isLightActive() {
        return getWeaponKind() == RVP_EnumWeaponKind.MACHINEGUN;
    }

    public double getFlightSpeed() {
        return currentFlightSpeed;
    }

    /**
     * 解析运动与制导使用的速率基准；恒速导弹按历史峰值回填，其余弹体跟随当前速率。
     *
     * @return 运动速率基准，单位格/Tick
     */
    public double getMotionSpeedReference() {
        double speed = currentFlightSpeed;
        if (isMissile() && rvpData != null && rvpData.getProjectileData().isConstantSpeed()) {
            speed = peakFlightSpeed;
        }
        return Math.max(speed, RVP_ProjectileSpeedMath.MIN_REFERENCE_SPEED);
    }

    /** @return 已完成航程中的历史峰值速率，单位格/Tick；仅恒速导弹将其作为回填基准。 */
    public double getPeakFlightSpeed() {
        return peakFlightSpeed;
    }

    /**
     * 以当前权威速度同步运动学速率状态：当前基准直接跟随速度，历史峰值只向上更新。
     *
     * @param velocity 当前权威速度，单位格/Tick
     */
    final void updateFlightSpeedState(Vec3 velocity) {
        double actualSpeed = velocity.length();
        // 调用本项目速率数学工具，保证减速后当前基准不会被历史峰值回填。
        currentFlightSpeed = RVP_ProjectileSpeedMath.resolveCurrentSpeed(actualSpeed);
        // 调用本项目速率数学工具，独立保留只用于统计的历史峰值。
        peakFlightSpeed = RVP_ProjectileSpeedMath.resolvePeakSpeed(peakFlightSpeed, actualSpeed);
    }

    public double getCurrentSpeed() {
        return getDeltaMovement().length();
    }

    private boolean usesGPSCruiseGuidance() {
        if (rvpData == null || !rvpData.usesGuidanceType(RVP_EnumGuidanceType.GPS)) {
            return false;
        }
        RVP_GuidanceActiveConfig active = resolveActiveGuidanceConfig();
        return active.guidanceType() == RVP_EnumGuidanceType.GPS
                && active.cruiseStartTick() != null;
    }

    public boolean isGPSCruisePhaseActive() {
        if (!usesGPSCruiseGuidance() || targetPos == null) {
            return false;
        }
        RVP_GuidanceActiveConfig active = resolveActiveGuidanceConfig();
        return getFlightTickCount() >= active.cruiseStartTick()
                && horizontalDistanceTo(targetPos) > active.cruiseEndHorizontalDist();
    }

    public boolean isGPSCruiseTerminalPhaseActive() {
        if (!usesGPSCruiseGuidance() || targetPos == null) {
            return false;
        }
        RVP_GuidanceActiveConfig active = resolveActiveGuidanceConfig();
        return getFlightTickCount() >= active.cruiseStartTick()
                && horizontalDistanceTo(targetPos) <= active.cruiseEndHorizontalDist();
    }

    private float resolveGPSCruiseGravityScale() {
        return rvpData == null ? 1f : resolveActiveGuidanceConfig().cruiseGravityScale();
    }

    protected RVP_GuidanceActiveConfig resolveActiveGuidanceConfig() {
        // 飞行及导引头管理都使用本刻实际操纵段的完整配置。
        return guidancePhaseState.resolveEffectiveConfig(rvpData, terminalSeekerCaptured);
    }

    public double horizontalDistanceTo(Vec3 pos) {
        if (pos == null) {
            return Double.POSITIVE_INFINITY;
        }
        double dx = pos.x - getX();
        double dz = pos.z - getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    public AbstractVehicle getShooterVehicle() {
        return shooterVehicle;
    }

    public WeaponUnit getShooterWeaponUnit() {
        return shooterWeaponUnit;
    }

    public void setShooterWeaponUnit(WeaponUnit shooterWeaponUnit) {
        this.shooterWeaponUnit = shooterWeaponUnit;
    }

    public void initColdLaunch(@Nullable WeaponUnit weaponUnit) {
        // 直接调用方未提供弹药侧豁免信息时，按武器站冷发射配置执行。
        initColdLaunch(weaponUnit, false);
    }

    /**
     * @param exempt 弹药侧冷发射豁免；true 时忽略武器站的 cold_launch_time_tick/velocity，
     *               点火时刻只由 ignition_delay_tick 决定。
     */
    public void initColdLaunch(@Nullable WeaponUnit weaponUnit, boolean exempt) {
        this.launchWeaponUnit = weaponUnit;
        if (weaponUnit == null) {
            return;
        }
        coldLaunchTimeTick = exempt ? 0 : Math.max(weaponUnit.getColdLaunchTimeTick(), 0);
        Vec3 configuredVelocity = weaponUnit.getColdLaunchVelocity();
        if (!exempt && configuredVelocity != null) {
            coldLaunchVelocity = configuredVelocity;
        }
        refreshMotorBurnWindow();
    }

    public int getColdLaunchTimeTick() {
        return coldLaunchTimeTick;
    }

    /**
     * 绑定线导的发射单元与发射时所用的 bolt：线缆固定在该 bolt 的管口，
     * 后续轮射切换 currentBolt 时不会跳管，起点始终是这发导弹实际出膛的那根管口。
     */
    public void setWireLaunchUnit(@Nullable WeaponUnit unit, @Nullable AimContext launchAim) {
        this.launchWeaponUnit = unit;
        this.wireBoltIndex = -1;
        this.wirePivotBase = Vec3.ZERO;
        if (unit == null || launchAim == null) {
            return;
        }
        // 客户端发送前会把 from 加上车辆速度作为预测提前量，先减掉以对齐服务器坐标。
        Vec3 vehicleDelta = unit.getVehicle() == null ? Vec3.ZERO : unit.getVehicle().getDeltaMovement();
        Vec3 launchFrom = launchAim.from.subtract(vehicleDelta);
        Vec3 pivotNow = unit.worldPivotPosition();
        Vec3 launchOffset = launchFrom.subtract(pivotNow);
        // 兜底基准始终用这发导弹实际出膛点（预测修正后）相对枢轴的偏移，而不是"最近管口"：
        // 客户端预测残差（clientDelta - serverDelta）在车辆机动/网络延迟下可能落在管口间距的
        // 模糊带内，若兜底取最近管口就可能落到错误管口，造成"右边出弹、线从左边拉"。
        // 从真实出膛点拉线，残差再大也只停留在正确管口附近，绝不会跳到另一根管。
        wirePivotBase = launchOffset;
        List<AimContext> aims = unit.aimContexts();
        int best = -1;
        double bestDist = Double.MAX_VALUE;
        for (int i = 0; i < aims.size(); i++) {
            Vec3 aimOffset = aims.get(i).from.subtract(pivotNow);
            double d = aimOffset.distanceToSqr(launchOffset);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        // 仅当残差充分小（远小于管口间距的一半）才锁定该管口：锁定时每 tick 从 aimContexts
        // 取最新管口位置，随武器站旋转精确跟随；残差落在模糊带内则放弃锁定，靠上面的兜底
        // 从真实出膛点拉线，避免把起点锁到错误管口（残差略大时最近管口可能并不是本弹管口）。
        if (best >= 0 && bestDist < 0.0625) {
            wireBoltIndex = best;
        }
    }

    public Vec3 getColdLaunchVelocity() {
        return coldLaunchVelocity;
    }

    /**
     * [RVP] 当前出膛管口世界坐标（2026-11-06）：供 LBR 驾束 / SACLOS 视线的光束起点使用。
     *
     * <p>炮塔枢轴与炮管轴线通常有固定竖直偏移（如主炮管高于炮塔枢轴），
     * 从枢轴沿炮管方向发出的光束会整体压低，导致导弹沿低指向飞行、命中下装甲或地面。
     * 这里复用线导已记录的发射管口偏移（{@link #wirePivotBase} / {@link #wireBoltIndex}），
     * 每 tick 随武器站旋转更新真实管口，使光束与出弹点重合。</p>
     */
    public Vec3 rvp$resolveBeamOrigin() {
        AimContext aim = rvp$resolveFiredAimContext();
        if (aim != null && aim.from != null) {
            return aim.from;
        }
        if (launchWeaponUnit != null) {
            // 与线导视觉线同源：枢轴 + 发射时记录的管口偏移。
            return launchWeaponUnit.worldPivotPosition().add(wirePivotBase);
        }
        return shooterWeaponUnit != null ? shooterWeaponUnit.worldPivotPosition() : Vec3.ZERO;
    }

    /**
     * [RVP] 实际出膛炮轴的世界方向（2026-11-06）：供 LBR 驾束 / SACLOS 视线建束使用。
     *
     * <p>{@code WeaponUnit.worldVec()} 是「已减去炮管骨基准俯仰的伺服轴」：{@code aim()}
     * 会把炮管骨的基准角从目标角里减掉（{@code xBarrelSelfRot}），渲染/AimContext 再加回来，
     * 而 {@code worldVec()} 不加。ZTZ99B 的 {@code turret_barrel} 骨自带 2.4° 基准俯仰
     * （全库唯一带基准角的主炮管骨），只有它的 {@code worldVec()} 会比真实炮轴低 2.4°，
     * 沿它建 LBR/SACLOS 光束就会整条压低、导弹拍地或弹道偏下。
     * {@code AimContext.direction} 由炮管骨实时变换 + bolt 自转合成，与导弹出膛方向一致。</p>
     */
    @Nullable
    public Vec3 rvp$resolveBeamDirection() {
        AimContext aim = rvp$resolveFiredAimContext();
        if (aim == null || aim.direction == null) {
            return null;
        }
        Vec3 direction = VectorUtil.rotToVec(aim.direction.x, aim.direction.y);
        return direction.lengthSqr() > 1.0E-6 ? direction.normalize() : null;
    }

    /** 本发弹实际出膛所用的管口上下文：锁定管口优先，否则取离发射偏移最近的实时管口。 */
    @Nullable
    private AimContext rvp$resolveFiredAimContext() {
        if (launchWeaponUnit == null) {
            return shooterWeaponUnit != null ? shooterWeaponUnit.aimContext() : null;
        }
        List<AimContext> aims = launchWeaponUnit.aimContexts();
        if (wireBoltIndex >= 0 && wireBoltIndex < aims.size()) {
            return aims.get(wireBoltIndex);
        }
        // 未锁定管口时取离发射偏移最近的实时管口：wirePivotBase 是发射瞬间的世界偏移，
        // 炮塔转过后枢轴+旧偏移会漂移，直接用它当起点会把光束甩到弹体一侧。
        Vec3 expected = launchWeaponUnit.worldPivotPosition().add(wirePivotBase);
        AimContext nearest = null;
        double nearestDist = Double.MAX_VALUE;
        for (AimContext aim : aims) {
            if (aim == null || aim.from == null) {
                continue;
            }
            double dist = aim.from.distanceToSqr(expected);
            if (dist < nearestDist) {
                nearestDist = dist;
                nearest = aim;
            }
        }
        return nearest;
    }

    /**
     * 保存发射瞬间的载机速度快照，避免冷发射阶段因载机当前速度变化造成弹体速度跳变。
     *
     * @param vehicleVelocity 发射时载机的世界速度；为空或含非法数值时按零速度处理
     */
    public void captureLaunchVehicleVelocity(@Nullable Vec3 vehicleVelocity) {
        if (vehicleVelocity == null
                || !Double.isFinite(vehicleVelocity.x)
                || !Double.isFinite(vehicleVelocity.y)
                || !Double.isFinite(vehicleVelocity.z)) {
            this.launchVehicleVelocity = Vec3.ZERO;
            return;
        }
        this.launchVehicleVelocity = vehicleVelocity;
    }

    /** @return 发射瞬间捕获的载机世界速度；未启用继承或未捕获时为零向量。 */
    public Vec3 getLaunchVehicleVelocity() {
        return launchVehicleVelocity;
    }

    @Nullable
    public Entity getTargetEntity() {
        return targetEntity;
    }

    /** 接收本次发射的实体锁与显式坐标。先处理锁，再决定是否用坐标覆盖目标点。 */
    public void initializeLaunchTarget(@Nullable Entity lock, @Nullable Vec3 point, LivingEntity shooter) {
        if (this instanceof RVP_MissileEntity missile && missile.isOpticalMissile()) {
            if (rvpData.getGuidanceData().getGuidanceType() == RVP_EnumGuidanceType.TV) {
                // 每发 TV 保存本站已确认的目标和识别模式；ATV 留到飞行中自主搜索。
                missile.opticalTrack().designate(lock, point, RVP_OpticalLock.usesThermal(shooter, shooterWeaponUnit, rvpData),
                        RVP_OpticalLock.magnification(shooter, shooterWeaponUnit, rvpData));
            }
        } else {
            // 普通锁按弹种写入目标、指定身份及发射快照。
            initializeLaunchLock(lock);
        }
        boolean gps = rvpData.usesGuidanceType(RVP_EnumGuidanceType.GPS);
        if (point != null && (gps || getTargetPos() == null)) {
            // 发射点沿用本发 GPS 散布，子弹药距离门保存原始点。
            setTargetPos(point);
            if (gps) setSubmunitionGPSTarget(point);
        }
    }

    private void initializeLaunchLock(@Nullable Entity lock) {
        // SACLOS 和 LBR 随操作手视线飞行，不继承实体锁。
        if (lock == null || rvpData.isLineOfSightGuided()) return;
        Entity target = lock.getVehicle() instanceof AbstractVehicle vehicle ? vehicle : lock;
        // 锁到乘员时以所属载具作为当前目标，保留原有目标运动记忆的更新。
        setTargetEntity(target);
        if (this instanceof RVP_MissileEntity missile && (rvpData.usesGuidanceType(RVP_EnumGuidanceType.ARH)
                || rvpData.usesGuidanceType(RVP_EnumGuidanceType.AIR))) {
            // 主动导引头另存指定身份和锁定中心，供中继恢复使用。
            missile.rvp$setActiveSeekerDesignatedTarget(target);
            setTargetPos(target.getBoundingBox().getCenter());
        }
        if (weaponKind == RVP_EnumWeaponKind.MISSILE && rvpData.usesGuidanceType(RVP_EnumGuidanceType.IR)) {
            // IR 导弹以目标中心建立发射快照，至少保留六个飞行刻的宽限。
            setTargetPos(target.getBoundingBox().getCenter());
            markLaunchTargetSnapshot();
            beginIrSeekerGrace(Math.max(6, rvpData.resolveGuidanceScanIntervalTick() * 2));
        }
    }

    public void setTargetEntity(@Nullable Entity target) {
        if (target == null) {
            noteDecoyTargetLost();
            resetGuidanceTargetMotion();
        } else if (guidanceMotionTargetUuid != null
                && !guidanceMotionTargetUuid.equals(target.getUUID())) {
            // 目标切换时清掉上一目标的速度/加速度历史，避免诱饵或重锁目标继承错误的转向趋势。
            resetGuidanceTargetMotion();
        }
        // 转锁诱饵（干扰物）时开启 30 tick 载具碰撞免疫：追诱饵期间不与载具机体相撞
        if (target instanceof RVP_Decoy) {
            this.jamVehicleNoCollisionUntilTick = tickCount + JAM_VEHICLE_COLLISION_GRACE_TICKS;
        }
        this.targetEntity = target;
        if (target != null) {
            this.lastGuidancePos = aimPoint(target);
        }
    }

    /** 诱饵追踪期是否处于"不碰撞载具"宽限窗口（追诱饵沿玩家航线时避免直击）。
     * 干扰保持期内同样不碰撞（见 {@link #markJamGracePeriod()}），覆盖脱锁后 coast 滑行。 */
    // [临时] 恢复干扰期间的直击碰炸：暂时关闭载具碰撞免疫（诱饵转锁与烟雾脱锁保持期均不再免疫碰撞）；
    // 近炸抑制（isJammedByDecoy）不受影响。需恢复时把下行改回 tickCount < jamVehicleNoCollisionUntilTick。
    public boolean isJamVehicleCollisionImmune() {
        return false;
    }

    @Nullable
    public Vec3 getTargetPos() {
        return targetPos;
    }

    public void setTargetPos(@Nullable Vec3 targetPos) {
        Vec3 resolved = applyGPSTargetDispersion(targetPos);
        this.targetPos = resolved;
        this.gpsCruiseVerticalResetApplied = false;
        if (resolved != null) {
            this.lastGuidancePos = resolved;
        }
    }

    public void setGuidanceTargetPos(@Nullable Vec3 targetPos) {
        this.targetPos = targetPos;
        if (targetPos != null) {
            this.lastGuidancePos = targetPos;
        }
    }

    /** 消费一条在途 GPS 上行坐标，保留发射时的散布和巡航重置状态。 */
    public void applyGPSUplink(@Nullable Vec3 point) {
        // 制导和已启用的子弹药距离门按原顺序接收同一个无散布坐标。
        setGuidanceTargetPos(point);
        setSubmunitionGPSTarget(point);
    }

    @Nullable
    public Vec3 getLastGuidancePos() {
        return lastGuidancePos;
    }

    public void clearTarget() {
        noteDecoyTargetLost();
        this.targetEntity = null;
        this.targetPos = null;
        this.gpsCruiseVerticalResetApplied = false;
        resetIrSeekerGrace();
        resetGuidanceTargetMotion();
    }

    /** 清除制导记忆点（lastGuidancePos）。DIRCM 干扰结束恢复时调用，防止惯性制导
     *  沿保留的目标位置继续追踪原目标（避免"干扰结束后又向截获目标飞去"）。 */
    public void clearGuidanceMemory() {
        this.lastGuidancePos = null;
        resetGuidanceTargetMotion();
    }

    /** 临时干扰到期时释放当前锁及制导记忆，指定身份和光学跟踪器各自保留。 */
    public void clearTargetAndGuidanceMemory() {
        // 保留清目标时的诱饵、IR 宽限期和运动采样副作用，再清最后的制导点。
        clearTarget();
        clearGuidanceMemory();
    }

    /** DIRCM 开始照射时还须释放导弹的指定身份，并按本刻制导类型清理光学跟踪器。 */
    public void clearTargetsOnDircmJam(boolean optical) {
        clearTargetAndGuidanceMemory();
        if (this instanceof RVP_MissileEntity missile) {
            // 显式撤销指定沿用导弹原有的清锁副作用，之后才释放本发的光学预瞄和记忆。
            missile.rvp$setActiveSeekerDesignatedTarget(null);
            if (optical) missile.opticalTrack().clear();
        }
    }

    /**
     * 更新服务器权威目标运动快照。
     *
     * <p>调用方在每次生成制导意图前调用本项目目标点解析器后再进入此方法；这里仅消费
     * 目标实体速度差，不直接改实体位置或速度。加速度采用指数平滑并限幅，首样本只提供
     * 恒速预测，避免发射/重锁瞬间把同步抖动当成目标机动。</p>
     */
    public RVP_TargetMotionState updateGuidanceTargetMotion(
            @Nullable Entity target, @Nullable Vec3 position) {
        if (target == null || position == null || !finiteGuidanceVec(position)) {
            resetGuidanceTargetMotion();
            return RVP_TargetMotionState.EMPTY;
        }
        UUID targetUuid = target.getUUID();
        Vec3 velocity = finiteGuidanceVec(target.getDeltaMovement())
                ? target.getDeltaMovement() : Vec3.ZERO;
        int sampleTick = getFlightTickCount();
        boolean sameTarget = targetUuid.equals(guidanceMotionTargetUuid);
        int deltaTick = sampleTick - guidanceMotionSampleTick;
        Vec3 acceleration = Vec3.ZERO;
        double confidence = 0.0D;
        if (sameTarget && guidanceMotionPosition != null && deltaTick == 0) {
            // 同一服务器 Tick 被重复请求意图时复用已采集的运动历史，不因重复调用清零置信度。
            acceleration = guidanceMotionAcceleration;
            confidence = guidanceMotionConfidence;
        } else if (sameTarget && guidanceMotionPosition != null && deltaTick > 0 && deltaTick <= 10) {
            Vec3 rawAcceleration = velocity.subtract(guidanceMotionVelocity).scale(1.0D / deltaTick);
            double rawLength = rawAcceleration.length();
            if (Double.isFinite(rawLength)) {
                Vec3 boundedRaw = rawLength > MAX_TARGET_ACCELERATION
                        ? rawAcceleration.scale(MAX_TARGET_ACCELERATION / rawLength) : rawAcceleration;
                acceleration = guidanceMotionAcceleration.scale(TARGET_ACCELERATION_HISTORY_WEIGHT)
                        .add(boundedRaw.scale(1.0D - TARGET_ACCELERATION_HISTORY_WEIGHT));
                double accelerationLength = acceleration.length();
                if (accelerationLength > MAX_TARGET_ACCELERATION) {
                    acceleration = acceleration.scale(MAX_TARGET_ACCELERATION / accelerationLength);
                }
                confidence = Math.min(1.0D, guidanceMotionConfidence + 0.25D);
                if (rawLength > MAX_TARGET_ACCELERATION * 1.5D) {
                    // 调用本方法的目标速度采样若出现突跳，降低加速度外推权重但保留恒速项。
                    confidence *= 0.5D;
                }
            }
        }
        guidanceMotionTargetUuid = targetUuid;
        guidanceMotionPosition = position;
        guidanceMotionVelocity = velocity;
        guidanceMotionAcceleration = acceleration;
        guidanceMotionConfidence = confidence;
        guidanceMotionSampleTick = sampleTick;
        return new RVP_TargetMotionState(position, velocity, acceleration, confidence).sanitized();
    }

    /** 返回本 Tick 已采集的目标运动快照；尚未采集时返回安全空快照。 */
    public RVP_TargetMotionState getGuidanceTargetMotion() {
        return guidanceMotionPosition == null ? RVP_TargetMotionState.EMPTY
                : new RVP_TargetMotionState(guidanceMotionPosition, guidanceMotionVelocity,
                        guidanceMotionAcceleration, guidanceMotionConfidence).sanitized();
    }

    /** 清空目标运动历史，供失锁、换锁和导引记忆清理路径复用。 */
    public void resetGuidanceTargetMotion() {
        guidanceMotionTargetUuid = null;
        guidanceMotionPosition = null;
        guidanceMotionVelocity = Vec3.ZERO;
        guidanceMotionAcceleration = Vec3.ZERO;
        guidanceMotionConfidence = 0.0D;
        guidanceMotionSampleTick = Integer.MIN_VALUE;
        ppnHandoverStartTick = -1;
        ppnCaptureLoftHandover = false;
    }

    /** 首次有效寻的开始计时；同刻重复计算不推进，虚实交接继续使用原飞行时钟。 */
    public int updatePPNHandoverTicks() {
        // 调用本项目飞行时钟，区块等待和实体年龄不计入接管时间。
        int tick = getFlightTickCount();
        if (ppnHandoverStartTick < 0) ppnHandoverStartTick = tick;
        return Math.max(0, tick - ppnHandoverStartTick);
    }

    /** 查询本次捕获能否接续原高抛点，避免重置 PIP 混合时抬回高抛瞄点。 */
    public boolean hasPPNCaptureLoftHandover() {
        return ppnCaptureLoftHandover;
    }

    /** 目标运动采样的有限向量判据，避免把实体同步异常传入制导求解器。 */
    private static boolean finiteGuidanceVec(@Nullable Vec3 value) {
        return value != null && Double.isFinite(value.x)
                && Double.isFinite(value.y) && Double.isFinite(value.z);
    }

    /** DIRCM 永久干扰弹体到时自毁：按武器 detonate_data 结算爆炸后移除（服务端调用）。 */
    public void dircmSelfDestruct() {
        if (level().isClientSide() || !isAlive()) {
            return;
        }
        this.dircmJammed = false;
        this.jammingStrength = 0.0;
        explodeAndDiscard(position());
    }

    /**
     * 被干扰失锁：若丢失的目标是干扰物实体，按 {@code interference_data.seeker_shut_off_time}
     * 启动导引头关闭期（期间不重新搜索，之后重启复锁）；并复位红外"已获取"标记，
     * 使 IR 在关闭期结束后能像 AIR 一样主动扫描索敌复锁。
     */
    private void noteDecoyTargetLost() {
        if (targetEntity instanceof RVP_Decoy) {
            this.terminalIrTargetAcquired = false;
            beginSeekerShutOffFromConfig();
        }
    }

    /** 导引头是否处于关闭期（被干扰失锁后 seekerShutOffTime tick 内不重新搜索）。 */
    public boolean isSeekerShutOff() {
        return seekerShutOffUntilTick != Integer.MIN_VALUE && tickCount < seekerShutOffUntilTick;
    }

    /** 红外制导仅对配置了关闭时长的导弹启用热焰弹闭眼。 */
    public boolean usesInfraredFlareShutdown() {
        Integer ticks = configuredSeekerShutOffTime();
        return getWeaponKind() == RVP_EnumWeaponKind.MISSILE && ticks != null && ticks > 0;
    }

    /** 首次干扰时冻结当前目标的瞄准点，再次干扰时沿用同一点。 */
    public boolean beginInfraredFlareShutdown() {
        if (!usesInfraredFlareShutdown()) return false;
        if (!isSeekerShutOff()) {
            if (!infraredFlareReacquiring && targetEntity != null) {
                // 取飞行制导正在使用的红外瞄准点，旧存档中残留的诱饵不写入记忆。
                lastGuidancePos = targetEntity instanceof RVP_Decoy ? null
                        : org.ywzj.rvp.util.RVP_AimPointResolver.resolveIrLockPoint(targetEntity,
                            org.ywzj.rvp.util.RVP_AimPointResolver.lockSeed(getId(), targetEntity));
            }
            // 清实体和速度估计，关闭期间只有固定坐标参与制导。
            clearTarget();
            terminalIrTargetAcquired = false;
            infraredFlareReacquiring = true;
            beginSeekerShutOffFromConfig();
        }
        return true;
    }

    /** 睁眼搜索未捕获时也保留闭眼前的瞄准点。 */
    public boolean isInfraredFlareReacquiring() {
        return infraredFlareReacquiring;
    }

    /** 通过红外捕获检查后结束热焰弹脱锁状态。 */
    public void finishInfraredFlareReacquisition() {
        infraredFlareReacquiring = false;
    }

    /** 是否处于被干扰（诱饵欺骗）状态：当前锁定目标是干扰物实体，或导引头处于干扰失锁后的关闭期，
     * 或处于脱锁后未重锁的干扰保持期。干扰期间导弹应关闭近炸引信，避免追诱饵/滑行飞掠玩家附近时
     * 仍被近炸引爆命中玩家。主动ECM 干扰（{@code ecmActiveJamRemainTick}）同样纳入近炸抑制。 */
    public boolean isJammedByDecoy() {
        return targetEntity instanceof RVP_Decoy || isSeekerShutOff() || isJamGracePeriodActive()
                || ecmActiveJamRemainTick > 0;
    }

    /** 是否处于干扰保持期：脱锁判定成立（干扰物超阈值/光学被挡/入烟）但尚未重锁诱饵的 coast 期间。 */
    public boolean isJamGracePeriodActive() {
        return tickCount < jamGracePeriodUntilTick;
    }

    /** 标记干扰保持期：导引头脱锁判定成立但未重锁诱饵时调用，刷新为 tick+JAM_VEHICLE_COLLISION_GRACE_TICKS，
     * 期间保持近炸抑制与载具碰撞免疫，防止 coast 滑行末段恢复活弹直击玩家。 */
    public void markJamGracePeriod() {
        this.jamGracePeriodUntilTick = tickCount + JAM_VEHICLE_COLLISION_GRACE_TICKS;
        // 同步撑住载具碰撞免疫：记忆尾迹/无诱饵可锁的 coast 滑行全程不得撞上机体
        this.jamVehicleNoCollisionUntilTick = tickCount + JAM_VEHICLE_COLLISION_GRACE_TICKS;
    }

    /** 标记因烟雾/光学视线被挡脱锁：记录惯导落点并永久阻止后续复锁流程（与诱饵转锁分隔）。
     * @param smokeInertialPoint 烟雾 AABB 内、远离最后目标的固定落点；null 时惯导回退 lastGuidancePos。 */
    public void markSmokeBreakLock(@Nullable Vec3 smokeInertialPoint) {
        this.smokeBreakLock = true;
        this.smokeInertialPoint = smokeInertialPoint;
    }

    /** 烟雾脱锁后的固定惯导落点（脱锁瞬间算一次），无则 null（回退 lastGuidancePos）。 */
    @Nullable
    public Vec3 getSmokeInertialPoint() {
        return smokeInertialPoint;
    }

    /** 是否因烟雾/光学视线被挡而脱锁（一旦置位不再复锁）。 */
    public boolean hasSmokeBreakLock() {
        return smokeBreakLock;
    }

    private void beginSeekerShutOffFromConfig() {
        Integer ticks = configuredSeekerShutOffTime();
        if (ticks != null && ticks > 0) {
            this.seekerShutOffUntilTick = tickCount + ticks;
            // 进入关闭期即重置本发干扰计数，睁眼时按当前探测重新结算。
            RVP_CountermeasureState.clearSeekerDecoyMemory(this);
        }
    }

    /** 读取弹种配置的关闭时长，未配置时返回 null。 */
    @Nullable
    private Integer configuredSeekerShutOffTime() {
        if (rvpData == null || rvpData.getGuidanceData() == null
                || rvpData.getGuidanceData().getInterferenceData() == null) {
            return null;
        }
        return rvpData.getGuidanceData().getInterferenceData().getSeekerShutOffTime();
    }

    public void markLaunchTargetSnapshot() {
        this.launchTargetSnapshot = true;
    }

    public boolean hasLaunchTargetSnapshot() {
        return launchTargetSnapshot;
    }

    public void beginIrSeekerGrace(int ticks) {
        irSeekerGraceUntilTick = Math.max(irSeekerGraceUntilTick, getFlightTickCount() + Math.max(ticks, 0));
    }

    public void beginIrSeekerLossGrace(int ticks) {
        if (irSeekerLossGraceStarted) {
            return;
        }
        irSeekerLossGraceStarted = true;
        beginIrSeekerGrace(ticks);
    }

    public boolean hasIrSeekerGrace() {
        return getFlightTickCount() <= irSeekerGraceUntilTick;
    }

    public void resetIrSeekerGrace() {
        irSeekerGraceUntilTick = Integer.MIN_VALUE;
        irSeekerLossGraceStarted = false;
    }

    public boolean hasTerminalIrTargetAcquired() {
        return terminalIrTargetAcquired;
    }

    public void markTerminalIrTargetAcquired() {
        terminalIrTargetAcquired = true;
    }

    /** 当前末段是否使用捕获后接管；只有自主导引头类型参与，其他末段保留原行为。 */
    public boolean usesTerminalSeekerHandoff() {
        // 飞行端与客户端按同一配置规则判断是否需要捕获交接。
        return guidancePhaseState.usesTerminalSeekerHandoff(rvpData);
    }

    /** 开机搜索但未捕获时，原主制导仍拥有本刻操纵权。 */
    public boolean isTerminalSeekerHandoffPending() {
        return usesTerminalSeekerHandoff() && !terminalSeekerCaptured;
    }

    public boolean hasTerminalSeekerCaptured() {
        return terminalSeekerCaptured;
    }

    /** 仅在真实实体/辐射源通过末段捕获验证后调用，禁止用惯导记忆点置位。 */
    public void markTerminalSeekerCaptured() {
        if (terminalSeekerCaptured) return;
        terminalSeekerCaptured = true;
        // 调用公共本地化键出口；导弹与制导炸弹共用捕获提示，服务端不依赖客户端类。
        var terminal = rvpData == null ? null : rvpData.getGuidanceData().getTerminalGuidance();
        if (terminal != null && (terminal.getGuidanceType() == RVP_EnumGuidanceType.ARH
                || terminal.getGuidanceType() == RVP_EnumGuidanceType.IR
                || terminal.getGuidanceType() == RVP_EnumGuidanceType.AIR)) {
            RVP_MissileDatalinks.releaseToSeeker(this);
        }
        String key = terminal == null ? null
                : org.ywzj.rvp.guidance.runtime.RVP_RuntimeTerminalSeekerHandoff.captureMessageKey(terminal.getGuidanceType());
        if (key != null && !level().isClientSide() && getOwner() instanceof ServerPlayer player) {
            player.displayClientMessage(Component.translatable(key), true);
        }
    }

    public boolean consumeGPSCruiseVerticalResetPending() {
        if (gpsCruiseVerticalResetApplied) {
            return false;
        }
        gpsCruiseVerticalResetApplied = true;
        return true;
    }

    public void rememberGuidancePos(@Nullable Vec3 pos) {
        if (pos != null) {
            this.lastGuidancePos = pos;
        }
    }

    public void initializeTopAttackProfile(Vec3 launchPos, Vec3 initialTargetPos, Vec3 apexPos) {
        if (topAttackApexPos != null || launchPos == null || initialTargetPos == null || apexPos == null) {
            return;
        }
        topAttackLaunchPos = launchPos;
        topAttackInitialTargetPos = initialTargetPos;
        topAttackApexPos = apexPos;
        topAttackApexReached = false;
    }

    @Nullable
    public Vec3 getTopAttackLaunchPos() {
        return topAttackLaunchPos;
    }

    @Nullable
    public Vec3 getTopAttackInitialTargetPos() {
        return topAttackInitialTargetPos;
    }

    @Nullable
    public Vec3 getTopAttackApexPos() {
        return topAttackApexPos;
    }

    public boolean hasReachedTopAttackApex() {
        return topAttackApexReached;
    }

    public void markTopAttackApexReached() {
        topAttackApexReached = true;
    }

    /**
     * 初始化弹道导弹（PRESET 三段式）轨迹参考点；仅首次调用生效。
     *
     * @param launchPos 弹道参考发射点（发射位置；虚拟中段恢复后为虚拟记录保存的发射位置）
     * @param ascentPos 上升段终点（水平前伸 + 巡航高度）
     * @param overheadPos 巡航段水平目标（目标头顶正上方，高度 = 巡航高度）
     */
    public void initializePresetProfile(Vec3 launchPos, Vec3 ascentPos, Vec3 overheadPos) {
        if (presetInitialized || launchPos == null || ascentPos == null || overheadPos == null) {
            return;
        }
        presetLaunchPos = launchPos;
        presetAscentPos = ascentPos;
        presetOverheadPos = overheadPos;
        presetInitialized = true;
    }

    @Nullable
    public Vec3 getPresetLaunchPos() {
        return presetLaunchPos;
    }

    @Nullable
    public Vec3 getPresetAscentPos() {
        return presetAscentPos;
    }

    @Nullable
    public Vec3 getPresetOverheadPos() {
        return presetOverheadPos;
    }

    public boolean hasPresetProfileInitialized() {
        return presetInitialized;
    }

    @Nullable
    private Vec3 applyGPSTargetDispersion(@Nullable Vec3 targetPos) {
        if (targetPos == null || !usesGPSTargetSpread()) {
            return targetPos;
        }
        Vec3 offset = ensureGPSTargetOffset();
        return offset == null ? targetPos : targetPos.add(offset);
    }

    private boolean usesGPSTargetSpread() {
        return weaponKind == RVP_EnumWeaponKind.BOMB
                && rvpData != null
                && rvpData.usesGuidanceType(RVP_EnumGuidanceType.GPS)
                && resolveGPSTargetSpreadRadius() > 0f;
    }

    @Nullable
    private Vec3 ensureGPSTargetOffset() {
        if (!usesGPSTargetSpread()) {
            return null;
        }
        if (gpsTargetOffsetResolved) {
            return gpsTargetOffset;
        }
        gpsTargetOffsetResolved = true;
        float spreadRadius = resolveGPSTargetSpreadRadius();
        if (spreadRadius <= 0f) {
            gpsTargetOffset = null;
            return null;
        }
        gpsTargetOffset = sampleGPSTargetOffset(level().random, spreadRadius);
        return gpsTargetOffset;
    }

    private float resolveGPSTargetSpreadRadius() {
        if (rvpData == null) {
            return 0f;
        }
        return resolveActiveGuidanceConfig().gpsSpreadRadius();
    }

    private static Vec3 sampleGPSTargetOffset(RandomSource random, float spreadRadius) {
        // 2D isotropic Gaussian: radius enclosing 50% impacts equals sigma * sqrt(2 ln 2).
        double sigma = spreadRadius / Math.sqrt(2.0D * Math.log(2.0D));
        double dx = random.nextGaussian() * sigma;
        double dz = random.nextGaussian() * sigma;
        return new Vec3(dx, 0.0D, dz);
    }

    public boolean isMissile() {
        return weaponKind == RVP_EnumWeaponKind.MISSILE;
    }

    public int getUpdateCount() {
        return updateCount;
    }

    public Map<Long, Integer> getRadiationPulseTickMap() {
        return radiationPulseTickMap;
    }

    public int getAntiRadiationNextScanTick() {
        return antiRadiationNextScanTick;
    }

    public void setAntiRadiationNextScanTick(int tick) {
        this.antiRadiationNextScanTick = tick;
    }

    public int getAntiRadiationMemoryLeftTick() {
        return antiRadiationMemoryLeftTick;
    }

    public void setAntiRadiationMemoryLeftTick(int tick) {
        this.antiRadiationMemoryLeftTick = Math.max(tick, 0);
    }

    public boolean isAntiRadiationLostPermanent() {
        return antiRadiationLostPermanent;
    }

    public void setAntiRadiationLostPermanent(boolean lostPermanent) {
        this.antiRadiationLostPermanent = lostPermanent;
    }

    public boolean hasAntiRadiationSignalAcquired() {
        return antiRadiationSignalAcquired;
    }

    public void setAntiRadiationSignalAcquired(boolean acquired) {
        this.antiRadiationSignalAcquired = acquired;
    }

    public int getPreselectedVehicleId() {
        return preselectedVehicleId;
    }

    public int getPreselectedRadarIndex() {
        return preselectedRadarIndex;
    }

    public void setPreselectedTarget(int vehicleId, int radarIndex) {
        this.preselectedVehicleId = vehicleId;
        this.preselectedRadarIndex = radarIndex;
    }

    /** [RVP] 预选独占窗口剩余 tick（&gt;0 = 独占中，仅预选与 ECM 干扰机可参与选择）。 */
    public int getArmPreselectExclusiveLeftTick() {
        return armPreselectExclusiveLeftTick;
    }

    public void setArmPreselectExclusiveLeftTick(int ticks) {
        this.armPreselectExclusiveLeftTick = Math.max(ticks, 0);
    }

    /** [RVP] 预选辐射源最后已知位置（窗口内预选不可见时的追踪目标）；null = 尚无任何已知位置。 */
    @Nullable
    public Vec3 getArmPreselectLastPos() {
        return armPreselectLastPos;
    }

    public void setArmPreselectLastPos(@Nullable Vec3 pos) {
        this.armPreselectLastPos = pos;
    }

    // ===== ARH 主动雷达 getters/setters =====

    public boolean isActiveRadarOn() {
        return this.entityData.get(DATA_ACTIVE_RADAR_ON);
    }

    public boolean isAutonomousSeekerOn() {
        return isActiveRadarOn();
    }

    public void setAutonomousSeekerOn(boolean enabled) {
        this.activeRadarOn = enabled;
        this.entityData.set(DATA_ACTIVE_RADAR_ON, enabled);
    }

    public boolean hasAutonomousSeekerCatch() {
        return this.entityData.get(DATA_ACTIVE_RADAR_CATCH);
    }

    public void markAutonomousSeekerCatch() {
        // 首次自主捕获重新开始接管；重复确认同一次捕获不能延长混合窗口。
        if (!hasAutonomousSeekerCatch()) {
            ppnHandoverStartTick = -1;
            ppnCaptureLoftHandover = true;
        }
        this.activeRadarCatch = true;
        this.entityData.set(DATA_ACTIVE_RADAR_CATCH, true);
        this.activeRadarLostTargetTick = 0;
        RVP_MissileDatalinks.releaseToSeeker(this);
    }

    /** 清除当前自主捕获状态，保留指定身份与记忆点，允许 AIR 重新获取或恢复雷达中继。 */
    public void clearAutonomousSeekerCatch() {
        this.activeRadarCatch = false;
        this.entityData.set(DATA_ACTIVE_RADAR_CATCH, false);
        ppnHandoverStartTick = -1;
        ppnCaptureLoftHandover = false;
    }

    /** AIR 失去本次捕获，保留指定身份、记忆点及已经完成的末段接管。 */
    public void loseAutonomousSeekerTarget() {
        // 先结束当前目标的运动采样，再同步本次捕获标志。
        setTargetEntity(null);
        clearAutonomousSeekerCatch();
    }

    public void incrementAutonomousSeekerLostTargetTick() {
        this.activeRadarLostTargetTick++;
    }

    public int getAutonomousSeekerLostTargetTick() {
        return activeRadarLostTargetTick;
    }

    public boolean isActiveRadarCatch() {
        return hasAutonomousSeekerCatch();
    }

    public int getActiveRadarLostTargetTick() {
        return activeRadarLostTargetTick;
    }

    public double getActiveRadarActivationRange() {
        return activeRadarActivationRange;
    }

    public void setActiveRadarActivationRange(double range) {
        this.activeRadarActivationRange = range;
    }

    public int getGuidanceStageIndex() {
        return guidanceStageIndex;
    }

    public void setGuidanceStageIndex(int guidanceStageIndex) {
        this.guidanceStageIndex = guidanceStageIndex;
    }

    public int getGuidanceStageEnteredTick() {
        return guidanceStageEnteredTick;
    }

    public void setGuidanceStageEnteredTick(int guidanceStageEnteredTick) {
        this.guidanceStageEnteredTick = Math.max(guidanceStageEnteredTick, 0);
    }

    public int getGuidanceStageEnteredTick(int stageIndex) {
        Integer entered = guidanceStageEnteredTicks.get(stageIndex);
        return entered != null ? entered : 0;
    }

    public void markGuidanceStageEnteredIfAbsent(int stageIndex, int tick) {
        if (stageIndex < 0) {
            return;
        }
        guidanceStageEnteredTicks.putIfAbsent(stageIndex, Math.max(tick, 0));
    }

    public void clearGuidanceStageEnteredTick(int stageIndex) {
        guidanceStageEnteredTicks.remove(stageIndex);
    }

    public java.util.Set<Integer> getGuidanceStageEnteredTickIndices() {
        return guidanceStageEnteredTicks.keySet();
    }

    public int getGuidanceOverlapResolveIndex() {
        return guidanceOverlapResolveIndex;
    }

    public void setGuidanceOverlapResolveIndex(int guidanceOverlapResolveIndex) {
        this.guidanceOverlapResolveIndex = guidanceOverlapResolveIndex;
    }

    @Nullable
    public RVP_EnumGuidanceType getActiveSourceType() {
        return activeSourceType;
    }

    public void setActiveSourceType(@Nullable RVP_EnumGuidanceType activeSourceType) {
        this.activeSourceType = activeSourceType;
    }

    public void rvp$markGuidanceWireDirectApplied() {
        this.guidanceWireDirectApplied = true;
    }

    public boolean rvp$guidanceWireDirectApplied() {
        return guidanceWireDirectApplied;
    }

    /** 标记当前 Tick 已由 PRESET 制导写入弹体速度，避免后续冷发射运动阶段覆盖该结果。 */
    public void markPresetGuidanceMotionAppliedThisTick() {
        presetGuidanceMotionAppliedThisTick = true;
        // 记录冷发射窗口内的首次成功接管，后续短暂制导失败时仍保留上一 Tick 的有效航向。
        presetGuidanceMotionAppliedDuringLaunch = true;
    }

    /** @return 当前 Tick 是否已有 PRESET 制导速度，供运动积分决定是否完成冷发射制导接管。 */
    public boolean hasPresetGuidanceMotionAppliedThisTick() {
        return presetGuidanceMotionAppliedThisTick;
    }

    /**
     * @return 冷发射期间当前弹体是否曾成功完成 PRESET 制导接管；仅服务端运动层使用
     */
    public boolean hasPresetGuidanceMotionAppliedDuringLaunch() {
        return presetGuidanceMotionAppliedDuringLaunch;
    }

    /** @return 本 Tick 已记录的最大气动转向使用率 λ，范围 0～1。 */
    public double getAeroLoadFactor() {
        return aeroLoadFactor;
    }

    /** 保留本 Tick 已提交的攻角结果，供推进读取并避免重复施加升力。 */
    public void recordAttackAngleSolution(RVP_AttackAngleSolution solution) {
        attackAngleSolution = solution;
    }

    /** @return 本 Tick 提交的攻角结果，未求解时为 null。 */
    @Nullable
    RVP_AttackAngleSolution getAttackAngleSolution() {
        return attackAngleSolution;
    }

    /** @return 本 Tick 是否已经由制导路径求解了攻角。 */
    public boolean hasAttackAngleApplied() {
        return attackAngleSolution != null;
    }

    /** 读取现有姿态与双轴角速度，供纯数学执行器或无副作用预测使用。 */
    public RVP_AttackAngleState getAttackAngleState() {
        return new RVP_AttackAngleState(getXRot(), getYRot(), attackPitchRateDeg, attackYawRateDeg);
    }

    /** 提交一次完整执行器状态；姿态仍由本体既有旋转通道同步。 */
    public void setAttackAngleState(RVP_AttackAngleState state) {
        // 调用状态校验，避免坏状态进入旋转同步及后续三角函数。
        state = state.sanitized();
        setXRot((float) state.pitchDeg());
        setYRot((float) state.yawDeg());
        attackPitchRateDeg = state.pitchRateDeg();
        attackYawRateDeg = state.yawRateDeg();
    }

    /** 攻角门控关闭时释放双轴状态，不改动普通制导负责的姿态。 */
    public void resetAttackAngleRates() {
        attackPitchRateDeg = 0.0;
        attackYawRateDeg = 0.0;
    }

    /** 实体存档保留角速度；远程视觉克隆的 writeData 不承载权威积分状态。 */
    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        // 调用本体/原版存档入口保留所有父类字段。
        super.addAdditionalSaveData(tag);
        if (podFireSupport) tag.putBoolean("rvpPodFireSupport", true);
        datalinkFlight.save(tag);
        tag.putBoolean("rvpTerminalSeekerCaptured", terminalSeekerCaptured);
        if (detonationSmokeSpawned) {
            tag.putBoolean("rvpDetonationSmokeSpawned", true);
        }
        tag.putString("rvpGuidancePhase", guidancePhaseState.phase().name());
        tag.putDouble("rvpAttackPitchRateDeg", attackPitchRateDeg);
        tag.putDouble("rvpAttackYawRateDeg", attackYawRateDeg);
        // 调用本项目向量存档工具：保存冷发射期间仍需使用的发射瞬间载机速度快照。
        writeRemoteVec3(tag, "rvpLaunchVehicleVelocity", launchVehicleVelocity);
        writeRemoteVec3(tag, "rvpSubmunitionGpsTarget", submunitionGPSTarget);
        if (overheadLoftStage != OverheadLoftStage.UNDECIDED) {
            tag.putString("rvpOverheadLoftStage", overheadLoftStage.name());
        }
        // 共用原发射点的存档入口；弧线在首次选源前也要保留发射点。
        writeRemoteVec3(tag, "rvpArcLoftInitialTarget", arcLoftInitialTarget);
        if (rvpData != null && (rvpData.getGuidanceData().getLoftOverheadMinLaunchDistance() > 0f
                || rvpData.getGuidanceData() instanceof RVP_GuidanceDataARM arm && arm.getArcLoft() != null)) {
            writeRemoteVec3(tag, "rvpOverheadLoftLaunch", virtualMidcourseLaunchPosition);
        }
    }

    /** 缺少运行态字段时 NBT 自动读零；这不是武器 JSON schema 迁移。 */
    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        // 调用本体/原版恢复入口后，再校验并恢复本项目双轴状态。
        super.readAdditionalSaveData(tag);
        podFireSupport = tag.getBoolean("rvpPodFireSupport");
        datalinkFlight.load(tag);
        terminalSeekerCaptured = tag.getBoolean("rvpTerminalSeekerCaptured");
        detonationSmokeSpawned = tag.getBoolean("rvpDetonationSmokeSpawned");
        guidancePhaseState.restore("TERMINAL".equals(tag.getString("rvpGuidancePhase"))
                ? org.ywzj.rvp.guidance.RVP_GuidancePhase.TERMINAL : org.ywzj.rvp.guidance.RVP_GuidancePhase.MAIN);
        restoreAttackAngleRates(tag.getDouble("rvpAttackPitchRateDeg"), tag.getDouble("rvpAttackYawRateDeg"));
        // 调用本项目向量读取工具：兼容没有该运行态字段的旧存档，缺失时回退为零速度。
        captureLaunchVehicleVelocity(readRemoteVec3(tag, "rvpLaunchVehicleVelocity"));
        submunitionGPSTarget = readRemoteVec3(tag, "rvpSubmunitionGpsTarget");
        overheadLoftStage = switch (tag.getString("rvpOverheadLoftStage")) {
            case "DIRECT" -> OverheadLoftStage.DIRECT;
            case "APPROACH" -> OverheadLoftStage.APPROACH;
            case "DIVE" -> OverheadLoftStage.DIVE;
            default -> OverheadLoftStage.UNDECIDED;
        };
        // 恢复初始目标和发射参考点，继续原航程。
        arcLoftInitialTarget = readRemoteVec3(tag, "rvpArcLoftInitialTarget");
        Vec3 overheadLaunch = readRemoteVec3(tag, "rvpOverheadLoftLaunch");
        if (overheadLaunch != null) {
            virtualMidcourseLaunchPosition = overheadLaunch;
        }
    }

    /** 恢复时只校验角速度，不环绕已有旋转角，避免影响非攻角弹及其旧帧插值。 */
    private void restoreAttackAngleRates(double pitchRate, double yawRate) {
        // 调用双轴数值校验，保留父类/快照恢复的原始姿态角表示。
        var rates = new RVP_AttackAngleState(0, 0, pitchRate, yawRate).sanitized();
        attackPitchRateDeg = rates.pitchRateDeg();
        attackYawRateDeg = rates.yawRateDeg();
    }

    /**
     * 合并本 Tick 一次气动转向产生的载荷因子。
     *
     * <p>同 Tick 可能先发生干扰强制偏转、再发生制导修正，因此只保留最大值，避免后一次
     * 小修正覆盖此前的大载荷。非法值按 0 处理。</p>
     *
     * @param loadFactor 本次转向使用率 λ
     */
    public void recordAeroLoadFactor(double loadFactor) {
        if (!Double.isFinite(loadFactor)) {
            return;
        }
        aeroLoadFactor = Math.max(aeroLoadFactor, Mth.clamp(loadFactor, 0.0, 1.0));
    }

    @Nullable
    public String getActiveStageName() {
        return activeStageName;
    }

    public void setActiveStageName(@Nullable String activeStageName) {
        this.activeStageName = activeStageName;
    }

    /**
     * 只读当前操纵段的<b>有效制导类型</b>，供外部判断威胁类型
     * （如 DIRCM 判定目标是否可被干扰：IR/AIR/ARH/HITL 族）。纯数据解析，双端安全。
     *
     * @return 当前有效制导类型；无武器配置或解析失败返回 {@code NONE}
     */
    public RVP_EnumGuidanceType resolveEffectiveGuidanceType() {
        if (rvpData == null) {
            return RVP_EnumGuidanceType.NONE;
        }
        RVP_GuidanceActiveConfig active = resolveActiveGuidanceConfig();
        return active == null ? RVP_EnumGuidanceType.NONE : active.guidanceType();
    }

    public java.util.Set<Integer> getGuidanceStickyPhaseIndices() {
        return guidanceStickyPhaseIndices;
    }

    public RVP_GuidancePhaseState getGuidancePhaseState() {
        return guidancePhaseState;
    }

    public void addGuidanceStickyPhaseIndex(int index) {
        if (index >= 0) {
            guidanceStickyPhaseIndices.add(index);
        }
    }

    /**
     * RVP integrates position manually ({@link RVP_ProjectileMotion} / {@link RVP_BulletEntity});
     * block vanilla {@link Entity#move} so {@link AmmoEntity#tickHit()} segments stay blocks-per-tick.
     */
    @Override
    public void move(MoverType type, Vec3 delta) {
        if (type == MoverType.SELF) {
            return;
        }
        super.move(type, delta);
    }

    /**
     * 弹体每tick行为
     */
    @Override
    public void tick() {
        // 在本体 Tick、等待区块和机炮分流前重新检查当前位置，兼容运行中收缩的航空区。
        if (enforceFlightArea(position(), position())) return;
        // 命中历史只记录玩家弹体的刻起点；不复制模型，不强载区块。
        org.ywzj.rvp.replay.RVP_HitReplayRecorder.recordProjectile(this);
        boolean traceLifecycle = RVP_ProjectileLifecycleDebug.isEnabled() && !level().isClientSide();
        long tickStartNanos = traceLifecycle ? System.nanoTime() : 0L;
        super.tick();
        long superTickNanos = traceLifecycle ? System.nanoTime() - tickStartNanos : 0L;
        long rvpTickStartNanos = traceLifecycle ? System.nanoTime() : 0L;
        try {
            if (this instanceof RVP_BulletEntity bullet) {
                // 调用机枪 Bullet 的专用 Tick，执行既有碰撞、运动、引信与寿命链路。
                bullet.tickBullet();
                return;
            }
            // Match {@link org.ywzj.vehicle.entity.weapon.MissileEntity}: motion server-only; client uses synced rot + AmmoEntity lerp.
            if (level().isClientSide()) {
                // 调用本项目客户端桥：按实体 Tick 生成纯粒子弹体主体和历史路径尾迹，服务端实现为 NOOP。
                RVP_ClientActionsAccess.tickParticleProjectile(this);
                if (!isWaitingForChunk()) {
                    spawnTrailParticles();
                }
                return;
            }

            if (rvpData == null) {
                RVP_ProjectileLifecycleDebug.noteEvent(this,
                        RVP_ProjectileLifecycleDebug.Event.CONFIG_MISSING,
                        () -> "action=discard");
                discard();
                return;
            }

            if (!checkShooterValid()) {
                RVP_ProjectileLifecycleDebug.noteEvent(this,
                        RVP_ProjectileLifecycleDebug.Event.SHOOTER_INVALID,
                        () -> "owner=" + RVP_ProjectileLifecycleDebug.formatEntity(getOwner())
                                + " shooterVehicle=" + RVP_ProjectileLifecycleDebug.formatEntity(shooterVehicle)
                                + " action=discard");
                discard();
                return;
            }

            // 等待态必须先复查同一条运动路径；未就绪时不推进任何飞行状态。
            if (tickChunkWaitGate()) {
                return;
            }

            // 先用上一 Tick 已确定的速度执行就绪门，避免在明确不可移动时推进引信、制导和发动机时钟。
            RVP_ChunkPathLoader.PathLoadResult preGuidancePath = requestDynamicChunkPath(
                    RVP_ChunkPathLoadManager.RequestPriority.ACTIVE_PROJECTILE);
            if (!preGuidancePath.currentTickPathReady()) {
                enterChunkWait(preGuidancePath, false);
                return;
            }

            // 世界路径已就绪后才执行虚拟阶段延期的世界结算，不在虚拟对象上创建爆炸。
            if (virtualLifeEndPending) {
                virtualLifeEndPending = false;
                if (rvpData.getFuseData().isDetonateOnLifeEnd()) explodeAndDiscard(position());
                else discard();
                return;
            }
            if (this instanceof RVP_MissileEntity missile && missile.tickVirtualHitlDetonation()) return;
            updateCount++;
            // 主动ECM干扰倒计时递减（服务端写入后每 tick 自减，归零即恢复）
            if (ecmActiveJamRemainTick > 0) {
                ecmActiveJamRemainTick--;
            }
            if (tickDelayFuse()) {
                return;
            }

            tickSubmunition();
            if (RVP_ProjectileLifecycleDebug.noteNotAliveTickExit(
                    this,
                    RVP_ProjectileLifecycleDebug.NotAliveCheckpoint.AFTER_SUBMUNITION)) {
                return;
            }
            // 调用实体与独立数值环境共用的单刻准备，避免气动载荷或“已积分”标记残留。
            tickKinematicGuidance();
            // 只用完成制导的本刻扫掠段判定越界，预加载窗口越界不能提前引爆。
            if (flightStepRejected()) return;
            RVP_ChunkPathLoader.PathLoadResult pathLoadResult = requestDynamicChunkPath(
                    RVP_ChunkPathLoadManager.RequestPriority.ACTIVE_PROJECTILE);
            if (!pathLoadResult.currentTickPathReady()) {
                enterChunkWait(pathLoadResult, true);
                return;
            }
            // 调用本项目近地引信扫掠：在碰撞检测前找出运动段达到配置离地高度的位置，避免高速弹体先撞地。
            if (tickGroundProximityFuse()) {
                return;
            }
            // 先碰撞检测再运动（对标本体 BulletEntity 顺序，修复直接命中丢失的 bug）
            tickHit();
            if (RVP_ProjectileLifecycleDebug.noteNotAliveTickExit(
                    this,
                    RVP_ProjectileLifecycleDebug.NotAliveCheckpoint.AFTER_HIT)) {
                return;
            }
            Vec3 flightStart = position();
            tickMotion();
            // 风漂、推进和重力可改变实际位移，刷新新区块路径之前核对实际运动段。
            if (isAlive() && enforceFlightArea(flightStart, position())) return;
            if (RVP_ProjectileLifecycleDebug.noteNotAliveTickExit(
                    this,
                    RVP_ProjectileLifecycleDebug.NotAliveCheckpoint.AFTER_MOTION)) {
                return;
            }
            // [RVP] 自毁距离（2026-09-29）：运动后按本 Tick 运动段累计路程，越界即消失/爆炸
            if (tickSelfDestruct()) {
                return;
            }
            // 从运动后的新位置刷新滚动窗口，为下一 Tick 的管理器预算分配提前提交路径。
            requestDynamicChunkPath(RVP_ChunkPathLoadManager.RequestPriority.ACTIVE_PROJECTILE);
            //弹体完成移动后的驻留状态
            RVP_ChunkPathLoadManager.recordPostMoveObservation(this);
            tickProgrammableAirburst();
            tickProximityFuse();
            tickTopAttackFuse();
            if (tickBounceFuse()) {
                return;
            }
            broadcastTrailParticles();
            // 线导枢轴只由服务端更新并同步，客户端实体不执行（launchWeaponUnit 为 null，
            // 若执行会以本地出膛点覆盖服务端同步的管口坐标，导致起点跳变/双点）
            if (!level().isClientSide()) {
                tickWireLink();
            }
            life--;
            if (life < 0) {
                boolean detonate = rvpData.getFuseData().isDetonateOnLifeEnd();
                RVP_ProjectileLifecycleDebug.noteEvent(this,
                        RVP_ProjectileLifecycleDebug.Event.LIFE_END,
                        () -> "detonate=" + detonate + " position="
                                + RVP_ProjectileLifecycleDebug.formatVec(position()));
                if (detonate) {
                    explodeAndDiscard(position());
                } else {
                    discard();
                }
            }
            // 真实弹体 Tick 末尾的虚拟化扩展点
            if (isAlive() && tryEnterVirtualMidcourse()) {
                return;
            }
        } finally {
            if (traceLifecycle) {
                long rvpTickNanos = System.nanoTime() - rvpTickStartNanos;
                RVP_ProjectileLifecycleDebug.noteTick(
                        this,
                        superTickNanos,
                        rvpTickNanos,
                        superTickNanos + rvpTickNanos);
            }
        }
    }

    /**
     * 准备一次真实实体制导/运动的临时状态；不推进时钟，不调用任何虚拟段算法。
     * 独立数值环境必须在制导前调用，和服务端实体 Tick 保持相同顺序。
     */
    public final void prepareKinematicGuidanceTick() {
        guidanceWireDirectApplied = false;
        presetGuidanceMotionAppliedThisTick = false;
        aeroLoadFactor = 0.0;
        lastManeuverTurnDeg = 0.0;
        maneuverTurnStartVelocity = getDeltaMovement();
        attackAngleSolution = null;
        // 调用实体攻角门控；智能引信或瞬转区间接管时清掉上一阶段的角速度。
        if (!RVP_ProjectileMotion.usesAttackAngle(this)) resetAttackAngleRates();
    }

    /** 记录本 Tick 制导实际施加的速度方向转角，供二段过载熄火窗口统计。 */
    public final void finishKinematicGuidanceTick() {
        if (rvpData == null || !rvpData.getProjectileData().isSecondPulseOverloadShutdown()) {
            lastManeuverTurnDeg = 0.0;
            return;
        }
        lastManeuverTurnDeg = RVP_ProjectileMotion.velocityTurnAngleDegrees(
                maneuverTurnStartVelocity, getDeltaMovement());
    }

    /** 实体态与虚拟态共用的制导顺序；碰撞和区块门仍由真实实体 Tick 单独处理。 */
    private void tickKinematicGuidance() {
        // 调用本项目单刻准备和实际弹种制导入口，保证先制导、后受力，不能在虚拟态另写一套顺序。
        prepareKinematicGuidanceTick();
        tickGuidance();
        // 调用本项目攻角兜底：没有有效指令时仍推进残余角速度，智能引信保留独立运动契约。
        if (!smartFuseActive) RVP_ProjectileMotion.finishAttackAngleGuidance(this);
        finishKinematicGuidanceTick();
    }

    /*=======================虚拟中段弹体=======================*/

    /**
     * 真实弹体 Tick 末尾的虚拟化扩展点；仅 {@link RVP_MissileEntity} 覆盖并调用管理器。
     *
     * @return 子类成功把实体转为虚拟记录时为 true
     */
    protected boolean tryEnterVirtualMidcourse() {
        return false;
    }

    /** @return 准入距离检查和完整状态持久化使用的发射点快照。 */
    public final Vec3 getVirtualMidcourseLaunchPosition() {
        return virtualMidcourseLaunchPosition;
    }

    /** 首次有效制导时冻结弧线参考，独立于实时目标和辐射源记忆。 */
    public Vec3 rememberArcLoftOriginTarget(Vec3 target) {
        if (arcLoftInitialTarget == null) arcLoftInitialTarget = target;
        return arcLoftInitialTarget;
    }

    public OverheadLoftStage getOverheadLoftStage() {
        return overheadLoftStage;
    }

    public void setOverheadLoftStage(OverheadLoftStage stage) {
        overheadLoftStage = stage;
    }

    /**
     * 提取纯积分器所需的最小运动状态，不包含世界或实体引用。
     */
    public final RVP_VirtualTrajectoryState createVirtualTrajectoryState() {
        return new RVP_VirtualTrajectoryState(position(), getDeltaMovement(), getXRot(), getYRot(),
                peakFlightSpeed, flightDistance, getFlightTickCount(), life, secondPulseStartTick,
                attackPitchRateDeg, attackYawRateDeg);
    }

    /** 保存轨迹之外仍会影响下一刻运动的状态，尤其是 PRESET 点火参考点和二脉冲顶点历史。 */
    public final RVP_VirtualMissileKinematics createVirtualMidcourseKinematics() {
        return new RVP_VirtualMissileKinematics(currentFlightSpeed, updateCount,
                previousVerticalSpeed, previousVerticalSpeedValid, presetLaunchPos, presetAscentPos,
                presetOverheadPos, presetInitialized, presetGuidanceMotionAppliedDuringLaunch,
                inheritedWindDirection, launchVehicleVelocity, coldLaunchVelocity,
                secondPulseExtinguished, copySecondPulseManeuverSamples());
    }

    /** 恢复完整运动记忆；不重新初始化 PRESET、不用历史峰值覆盖当前速率，也不改写机头姿态。 */
    public final void restoreVirtualMidcourseKinematics(RVP_VirtualMissileKinematics state, int coldLaunchTick) {
        currentFlightSpeed = state.currentFlightSpeed();
        updateCount = state.updateCount();
        previousVerticalSpeed = state.previousVerticalSpeed();
        previousVerticalSpeedValid = state.previousVerticalSpeedValid();
        presetLaunchPos = state.presetLaunchPosition();
        presetAscentPos = state.presetAscentPosition();
        presetOverheadPos = state.presetOverheadPosition();
        presetInitialized = state.presetInitialized();
        presetGuidanceMotionAppliedDuringLaunch = state.presetGuidanceAppliedDuringLaunch();
        inheritedWindDirection = state.inheritedWindDirection();
        launchVehicleVelocity = state.launchVehicleVelocity();
        coldLaunchVelocity = state.coldLaunchVelocity();
        coldLaunchTimeTick = coldLaunchTick;
        restoreSecondPulseManeuverState(state.secondPulseExtinguished(), state.secondPulseManeuverTurnSamples());
    }

    /**
     * 未加入世界的虚拟计算对象只执行实体的飞行计算，不运行 Entity.tick、碰撞、引信、尾迹或区块申请。
     * 所有制导源共用此入口；冷发射阶段留在真实态，世界结算发生前由管理器提前恢复。
     */
    public final void tickVirtualMidcourseFlight() {
        Vec3 origin = position();
        // 调用跳弹临时位移清理入口，上一真实刻的剩余位移不得限制新虚拟刻的完整运动。
        resetRicochetDisplacement();
        // 调用原版姿态历史入口，让制导所见的上一刻角度与正常实体调度一致。
        setOldPosAndRot();
        tickCount++;
        updateCount++;
        // 发射者卸载后仍按保存的归属继续飞行；主动干扰计时不依赖世界实体调度。
        if (ecmActiveJamRemainTick > 0) ecmActiveJamRemainTick--;
        // 虚拟对象不经过世界实体事件循环，在这里推进一次反制时钟，恢复等待时保持暂停。
        if (dircmJammed) org.ywzj.rvp.dircm.RVP_DircmRuntimeManager.tickJammedProjectile(this);
        // 子母弹仅推进尚未到期的布撒计时；实际生成前由管理器恢复真实实体。
        if (submunitionRunner != null) submunitionRunner.advanceVirtualDelay();
        // 调用真实实体同一制导和动态分派运动方法，推力、二脉冲、风偏、恒速与阻力均不另行计算。
        tickKinematicGuidance();
        tickMotion();
        // 虚拟态按真实积分结果结算，移除会同步收回虚拟记录，无需恢复为世界实体。
        if (enforceFlightArea(origin, position())) return;
        // 复用真实运动段累计口径，延迟引信、测距空爆和距离自毁不会在虚拟段丢失计数。
        double travelled = position().distanceTo(origin);
        var fuse = rvpData.getFuseData();
        if (fuse.isProgrammableAirburst() && !airburstTriggered
                && airburstDist > fuse.getAirburstMeasureMin() && airburstDist < fuse.getAirburstMeasureMax())
            airburstTravelled += travelled;
        if (!selfDestructTriggered && rvpData.getProjectileData().resolveSelfDestructDistance(getWeaponKind()) > 0)
            selfDestructTravelled += travelled;
        // 线导锚点继续跟随原发射武器站，虚拟化不重选枪管或清掉操作者输入。
        tickWireLink();
        // 制导器本刻可能主动令寿命归零；保留当前位置，先恢复再走原来的寿命末端爆炸。
        if (life <= 0 && rvpData != null && rvpData.getFuseData().isDetonateOnLifeEnd()) virtualLifeEndPending = true;
        else life--;
    }

    /** 这些状态需要载具实时姿态或沿途世界交互，结束后才能交给无世界 Tick 的虚拟计算对象。 */
    public final boolean hasWorldDependentMidcourseMotion() {
        // 调用本项目点火时序，冷发射/延迟点火完成前仍由真实实体和发射平台推进。
        return rvpData == null || getFlightTickCount() < virtualReentryFlightTick
                || getFlightTickCount() < RVP_ProjectileMotion.resolveMotorIgnitionTick(this, rvpData)
                || isInWater() || submunitionDeploymentMotionActive || smartFuseActive;
    }

    /** 原版公开生命周期接口同步移出空间索引、追踪和实体调度，保留原对象的全部导引头/操控状态。 */
    public final void detachForVirtualMidcourse() {
        virtualizingMidcourse = true;
        // 先归还真实弹路径租约，再使用非销毁移除原因；不会触发虚拟记录自己的终止回调。
        RVP_ChunkPathLoadManager.releaseEntity(this);
        // 调用既有生命周期诊断，仍能识别这次移出属于虚拟转换而非击毁。
        RVP_ProjectileLifecycleDebug.noteRemoved(this, Entity.RemovalReason.UNLOADED_TO_CHUNK);
        setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        // setRemoved 的世界回调已经完成移出；只清移除标志，不重新加入世界。
        unsetRemoved();
        virtualMidcourseTarget = true;
        virtualizingMidcourse = false;
    }

    /** 成功入世前撤销虚拟目标身份，失败时管理器会恢复该标志。 */
    public final void prepareVirtualMidcourseRestoration() {
        virtualMidcourseTarget = false;
        virtualizingMidcourse = false;
        virtualReentryFlightTick = getFlightTickCount() + 20;
    }

    /** 仅判断下一小段是否即将发生世界结算；不运行引信、不创建子体、不加载地形。 */
    public final boolean needsVirtualWorldRestoration() {
        if (rvpData == null) return false;
        int lead = Math.max(2, Math.min(20, rvpData.getVirtualMidcourseData().getRestoreLeadTick()));
        double distance = Math.max(1, getDeltaMovement().length()) * (lead + 2);
        var fuse = rvpData.getFuseData();
        if (virtualLifeEndPending || this instanceof RVP_MissileEntity missile && missile.hasVirtualHitlDetonationPending()
                || life <= lead && fuse.isDetonateOnLifeEnd()
                || rvpData.getDelayFuse() > 0 && updateCount + lead >= rvpData.getDelayFuse()
                || bounceFuseCountdown >= 0 || topAttackTriggerTick >= 0 || smartFuseActive
                || dircmJammed && !dircmHitlTemporary && dircmSelfDestructTick > 0 && dircmSelfDestructTick <= lead
                || submunitionRunner != null && submunitionRunner.willReleaseWithin(lead)) return true;
        float selfDistance = rvpData.getProjectileData().resolveSelfDestructDistance(getWeaponKind());
        if (selfDistance > 0 && selfDestructTravelled + distance >= selfDistance) return true;
        if (fuse.isProgrammableAirburst() && airburstDist > fuse.getAirburstMeasureMin()
                && airburstDist < fuse.getAirburstMeasureMax()
                && !airburstTriggered && airburstTravelled + distance >= airburstDist + fuse.getAirburstOffset()) return true;
        // 已加载实体和现有虚拟目标只作近场筛选，真正的直击/近炸/攻顶仍由正式实体链判定。
        double radius = Math.max(rvpData.getProximityFuseDist() * fuse.getProximityRadiusAmmoFactor(),
                fuse.isTopAttackFuseEnabled() ? fuse.getTopAttackFuseDistance() : 0);
        var area = getBoundingBox().expandTowards(getDeltaMovement().scale(lead)).inflate(Math.max(2, radius));
        if (level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            // 遍历实际已加载实体而非枚举巨大包围盒的所有区块截面，巨型载具也按真实包围盒参与。
            for (Entity candidate : org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.allEntities(serverLevel)) {
                if (candidate != this && candidate != getOwner() && candidate != shooterVehicle
                        && candidate.isAlive() && candidate.getBoundingBox().intersects(area)) return true;
            }
        }
        // 调用无加载副作用的地形预检；路径部分缺失也不能漏掉中间已加载的墙体或水体。
        Vec3 end = position().add(getDeltaMovement().scale(lead));
        if (org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileWorldAccess.hasKnownObstacle(
                level(), this, position(), end)) return true;
        // 近地引信同样先恢复再结算；向下预留本次飞行可能消耗的距离，不读取未知高度图。
        return fuse.getGroundProximityFuseDistance() > 0
                && org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileWorldAccess.hasKnownObstacle(
                        level(), this, position(), position().add(0, -fuse.getGroundProximityFuseDistance() - distance, 0));
    }

    /** @return 当前 remove 是否由成功虚拟化触发。 */
    public final boolean isVirtualizingMidcourse() {
        return virtualizingMidcourse;
    }

    /** @return true 仅一次，供调试模式抑制逐 Tick 重复资格拒绝日志。 */
    public final boolean markVirtualEligibilityRejectionLogged() {
        if (virtualEligibilityRejectionLogged) return false;
        virtualEligibilityRejectionLogged = true;
        return true;
    }

    /**
     * 创建虚拟化所需的完整不可变快照，避免管理器直接读取大量 protected 字段。
     *
     * @return 运动、目标、发动机、制导、雷达、GPS 和 Top Attack 状态快照
     */
    public final RVP_VirtualMissileSnapshot createVirtualMidcourseSnapshot() {
        // 调用最小轨迹快照方法，作为完整状态的第一个组合部分。
        return new RVP_VirtualMissileSnapshot(
                createVirtualTrajectoryState(), targetPos, lastGuidancePos,
                targetEntity == null ? null : targetEntity.getUUID(),
                targetEntity == null ? Vec3.ZERO : targetEntity.getDeltaMovement(), guidancePhaseState.phase(),
                motorBurnEndTick, entityData.get(DATA_SECOND_PULSE_BURN_TIME_TICK),
                activeRadarOn, activeRadarCatch, activeRadarLostTargetTick,
                gpsCruiseVerticalResetApplied, gpsTargetOffset, gpsTargetOffsetResolved,
                topAttackLaunchPos, topAttackInitialTargetPos,
                topAttackApexPos, topAttackApexReached, topAttackTriggerTick,
                irSeekerGraceUntilTick, irSeekerLossGraceStarted);
    }

    /**
     * 恢复运动学基础状态；阶段 B 完整恢复会先调用本方法再写回其他子系统。
     * 使用 {@link #setGuidanceTargetPos(Vec3)} 避免再次应用 GPS 散布。
     */
    public final void restoreVirtualTrajectoryState(RVP_VirtualTrajectoryState state, Vec3 fixedTarget,
                                                     Vec3 launchPosition) {
        setPos(state.position());
        setDeltaMovement(state.velocity());
        setXRot(state.xRot());
        setYRot(state.yRot());
        // 调用角速度恢复入口，保留原姿态及旧帧插值表示，同时交回虚拟段残余角速度。
        restoreAttackAngleRates(state.pitchRateDeg(), state.yawRateDeg());
        xRotO = state.xRot();
        yRotO = state.yRot();
        // 调用本项目速率状态更新入口：当前基准取恢复瞬间速度，不从虚拟段历史峰值回填。
        updateFlightSpeedState(state.velocity());
        // 虚拟段峰值只恢复到统计字段，禁止进入制导与运动速度基准。
        peakFlightSpeed = RVP_ProjectileSpeedMath.resolvePeakSpeed(
                state.peakFlightSpeed(), state.velocity().length());
        flightDistance = state.flightDistance();
        life = state.remainingLife();
        tickCount = Math.max(state.flightTick(), 0);
        secondPulseStartTick = state.secondPulseStartTick();
        entityData.set(DATA_SECOND_PULSE_START_TICK, secondPulseStartTick);
        entityData.set(DATA_CHUNK_WAITING, false);
        entityData.set(DATA_CHUNK_WAIT_TOTAL, 0);
        virtualMidcourseLaunchPosition = launchPosition;
        // 调用无散布的内部目标写入方法，保持进入虚拟态前的目标点完全一致。
        setGuidanceTargetPos(fixedTarget);
    }

    /**
     * 从阶段 B 完整快照恢复全部实体运行状态。
     *
     * <p>目标实体对象不保存在快照中，由管理器在同维度按 UUID 重新绑定。</p>
     */
    public final void restoreFromVirtualMidcourseSnapshot(RVP_VirtualMissileSnapshot snapshot,
                                                           Vec3 launchPosition) {
        // 先调用基础恢复建立位置、速度、寿命、飞行 Tick 和目标点。
        restoreVirtualTrajectoryState(snapshot.trajectory(), snapshot.targetPosition(), launchPosition);
        lastGuidancePos = snapshot.lastGuidancePosition();
        // 调用制导相位状态对象的专用恢复入口，避免重新跑阶段转换条件。
        guidancePhaseState.restore(snapshot.guidancePhase());
        motorBurnEndTick = snapshot.motorBurnEndTick();
        entityData.set(DATA_SECOND_PULSE_BURN_TIME_TICK, snapshot.secondPulseBurnTimeTick());
        activeRadarOn = snapshot.activeRadarOn();
        activeRadarCatch = snapshot.activeRadarCatch();
        activeRadarLostTargetTick = snapshot.activeRadarLostTargetTick();
        entityData.set(DATA_ACTIVE_RADAR_ON, activeRadarOn);
        entityData.set(DATA_ACTIVE_RADAR_CATCH, activeRadarCatch);
        gpsCruiseVerticalResetApplied = snapshot.gpsCruiseVerticalResetApplied();
        gpsTargetOffset = snapshot.gpsTargetOffset();
        gpsTargetOffsetResolved = snapshot.gpsTargetOffsetResolved();
        topAttackLaunchPos = snapshot.topAttackLaunchPosition();
        topAttackInitialTargetPos = snapshot.topAttackInitialTargetPosition();
        topAttackApexPos = snapshot.topAttackApexPosition();
        topAttackApexReached = snapshot.topAttackApexReached();
        topAttackTriggerTick = snapshot.topAttackTriggerTick();
        irSeekerGraceUntilTick = snapshot.irSeekerGraceUntilTick();
        irSeekerLossGraceStarted = snapshot.irSeekerLossGraceStarted();
    }

    /** 保存完整导引头、反制、操作源和世界结算计数；只供服务端交接和存档，不发送到客户端。 */
    public CompoundTag saveVirtualRuntimeData() {
        CompoundTag tag = new CompoundTag();
        // 与常规实体保存一样保留 Forge 持久数据，重建时不得按当前操作者重新认领旧事件。
        if (!getPersistentData().isEmpty()) tag.put("ForgeData", getPersistentData().copy());
        // 实体时钟与飞行时钟分别保存，区块等待前的干扰截止刻不能在重建后错位。
        tag.putInt("runtimeVersion", 1);
        if (podFireSupport) tag.putBoolean("rvpPodFireSupport", true);
        datalinkFlight.save(tag);
        tag.putBoolean("virtualLifeEndPending", virtualLifeEndPending);
        if (detonationSmokeSpawned) {
            tag.putBoolean("detonationSmokeSpawned", true);
        }
        tag.putInt("entityTickCount", tickCount);
        tag.putInt("chunkWaitTotal", entityData.get(DATA_CHUNK_WAIT_TOTAL));
        if (shooterWeaponUnit != null) virtualShooterWeaponUnitId = shooterWeaponUnit.getId();
        if (launchWeaponUnit != null) virtualLaunchWeaponUnitId = launchWeaponUnit.getId();
        if (virtualShooterWeaponUnitId != null) tag.putString("shooterWeaponUnit", virtualShooterWeaponUnitId);
        if (virtualLaunchWeaponUnitId != null) tag.putString("launchWeaponUnit", virtualLaunchWeaponUnitId);
        tag.putInt("wireBoltIndex", wireBoltIndex);
        tag.putInt("airburstDist", airburstDist);
        tag.putInt("submunitionDepth", submunitionDepth);
        tag.putInt("livingPenetrationLeft", livingPenetrationLeft);
        tag.putInt("wallPenetrationLeft", wallPenetrationLeft);
        tag.putInt("penetrationEventCount", penetrationEventCount);
        tag.putInt("bounceLeft", bounceLeft);
        tag.putInt("bouncesConsumed", bouncesConsumed);
        tag.putInt("bounceFuseCountdown", bounceFuseCountdown);
        tag.putInt("seekerShutOffUntilTick", seekerShutOffUntilTick);
        tag.putBoolean("infraredFlareReacquiring", infraredFlareReacquiring);
        tag.putInt("antiRadiationNextScanTick", antiRadiationNextScanTick);
        tag.putInt("antiRadiationMemoryLeftTick", antiRadiationMemoryLeftTick);
        tag.putInt("armPreselectExclusiveLeftTick", armPreselectExclusiveLeftTick);
        // 整数实体编号仅本次运行有效，持久化引用统一保存 UUID，避免重启后误认别的实体。
        writeVirtualRuntimeEntityId(tag, "preselectedVehicleUuid", preselectedVehicleId);
        tag.putInt("preselectedRadarIndex", preselectedRadarIndex);
        tag.putInt("motorIgnitionStartTick", motorIgnitionStartTick);
        tag.putInt("guidanceStageIndex", guidanceStageIndex);
        tag.putInt("guidanceStageEnteredTick", guidanceStageEnteredTick);
        tag.putInt("guidanceOverlapResolveIndex", guidanceOverlapResolveIndex);
        tag.putInt("jammingExpireTick", jammingExpireTick);
        writeVirtualRuntimeEntityId(tag, "dircmSourceVehicleUuid", dircmSourceVehicleId);
        tag.putInt("dircmJamRemainTick", dircmJamRemainTick);
        tag.putInt("dircmNoRedesignateTick", dircmNoRedesignateTick);
        tag.putInt("dircmSelfDestructTick", dircmSelfDestructTick);
        tag.putInt("jammingNextScanTick", jammingNextScanTick);
        writeVirtualRuntimeEntityId(tag, "jammingSourceVehicleUuid", jammingSourceVehicleId);
        tag.putInt("jammingOffsetRefreshTick", jammingOffsetRefreshTick);
        tag.putInt("jammingGraceExpireTick", jammingGraceExpireTick);
        tag.putInt("jamVehicleNoCollisionUntilTick", jamVehicleNoCollisionUntilTick);
        tag.putInt("jamGracePeriodUntilTick", jamGracePeriodUntilTick);
        tag.putInt("ecmActiveJamRemainTick", ecmActiveJamRemainTick);
        tag.putInt("guidanceMotionSampleTick", guidanceMotionSampleTick);
        tag.putInt("ppnHandoverStartTick", ppnHandoverStartTick);
        tag.putBoolean("ppnCaptureLoftHandover", ppnCaptureLoftHandover);
        tag.putInt("virtualReentryFlightTick", virtualReentryFlightTick);
        tag.putBoolean("airburstTriggered", airburstTriggered);
        tag.putBoolean("selfDestructTriggered", selfDestructTriggered);
        tag.putBoolean("launchTargetSnapshot", launchTargetSnapshot);
        tag.putBoolean("terminalIrTargetAcquired", terminalIrTargetAcquired);
        tag.putBoolean("terminalSeekerCaptured", terminalSeekerCaptured);
        tag.putBoolean("antiRadiationLostPermanent", antiRadiationLostPermanent);
        tag.putBoolean("antiRadiationSignalAcquired", antiRadiationSignalAcquired);
        tag.putBoolean("dircmJammed", dircmJammed);
        tag.putBoolean("dircmHitlTemporary", dircmHitlTemporary);
        tag.putBoolean("smokeBreakLock", smokeBreakLock);
        tag.putBoolean("ecmActiveNoReacquire", ecmActiveNoReacquire);
        tag.putBoolean("ecmGpsOffsetApplied", ecmGPSOffsetApplied);
        tag.putBoolean("radarUplinkTargeting", radarUplinkTargeting);
        tag.putDouble("airburstTravelled", airburstTravelled);
        tag.putDouble("selfDestructTravelled", selfDestructTravelled);
        tag.putDouble("guidanceMotionConfidence", guidanceMotionConfidence);
        tag.putDouble("dircmDeflectStrength", dircmDeflectStrength);
        tag.putDouble("jammingStrength", jammingStrength);
        tag.putDouble("jammingSideSign", jammingSideSign);
        tag.putDouble("jammingHeadingRate", jammingHeadingRate);
        tag.putDouble("jammingOffsetAngleDeg", jammingOffsetAngleDeg);
        tag.putDouble("jammingOffsetBaseBlocks", jammingOffsetBaseBlocks);
        tag.putDouble("jammingOffsetDownBlocks", jammingOffsetDownBlocks);
        tag.putFloat("penetrationDamageMultiplier", penetrationDamageMultiplier);
        tag.putFloat("penetrationSpeedMultiplier", penetrationSpeedMultiplier);
        writeRemoteVec3(tag, "wirePivot", wirePivot);
        writeRemoteVec3(tag, "wirePivotPrev", wirePivotPrev);
        writeRemoteVec3(tag, "wirePivotBase", wirePivotBase);
        writeRemoteVec3(tag, "wirePivotLocal", wirePivotLocal);
        writeRemoteVec3(tag, "wirePivotLocalPrev", wirePivotLocalPrev);
        writeRemoteVec3(tag, "topAttackSpawnPosition", topAttackSpawnPosition);
        writeRemoteVec3(tag, "smartFuseTargetPos", smartFuseTargetPos);
        writeRemoteVec3(tag, "submunitionGpsTarget", submunitionGPSTarget);
        writeRemoteVec3(tag, "guidanceMotionPosition", guidanceMotionPosition);
        writeRemoteVec3(tag, "guidanceMotionVelocity", guidanceMotionVelocity);
        writeRemoteVec3(tag, "guidanceMotionAcceleration", guidanceMotionAcceleration);
        writeRemoteVec3(tag, "armPreselectLastPos", armPreselectLastPos);
        writeRemoteVec3(tag, "saclosOffsetVec", saclosOffsetVec);
        writeRemoteVec3(tag, "saclosVelVec", saclosVelVec);
        writeRemoteVec3(tag, "saclosLastPhysVec", saclosLastPhysVec);
        writeRemoteVec3(tag, "jammingOffsetDir", jammingOffsetDir);
        writeRemoteVec3(tag, "smokeInertialPoint", smokeInertialPoint);
        if (guidanceMotionTargetUuid != null) tag.putUUID("guidanceMotionTargetUuid", guidanceMotionTargetUuid);
        if (targetEntity != null) tag.putUUID("targetEntityUuid", targetEntity.getUUID());
        if (smartFuseDetectEntity != null) tag.putUUID("smartFuseDetectEntityUuid", smartFuseDetectEntity.getUUID());
        // 命中去重集合和布撒波次保持连续，不能因真实/虚拟转换重新授予穿透或释放次数。
        writeVirtualRuntimeIds(tag, "piercedLiving", piercedLivingIds);
        writeVirtualRuntimeIds(tag, "directHit", directHitIds);
        writeVirtualRuntimeIds(tag, "proximityDamaged", proximityDamagedIds);
        tag.putIntArray("stickyPhases", guidanceStickyPhaseIndices.stream().mapToInt(Integer::intValue).toArray());
        CompoundTag stages = new CompoundTag();
        guidanceStageEnteredTicks.forEach((index, tick) -> stages.putInt(Integer.toString(index), tick));
        tag.put("stageEnteredTicks", stages);
        var radiation = new net.minecraft.nbt.ListTag();
        radiationPulseTickMap.forEach((key, tick) -> {
            CompoundTag entry = new CompoundTag();
            // 辐射源键的高 32 位是实体编号，低 32 位是雷达站序号；跨重启只保留稳定身份。
            writeVirtualRuntimeEntityId(entry, "vehicleUuid", (int) (key >> 32));
            if (entry.hasUUID("vehicleUuid")) {
                entry.putInt("radarIndex", (int) (long) key); entry.putInt("tick", tick); radiation.add(entry);
            }
        });
        tag.put("radiationPulseTicks", radiation);
        if (submunitionRunner != null) tag.put("submunitionRunner", submunitionRunner.saveVirtualState());
        return tag;
    }

    /** 恢复运行态，实际位置/速度/机头仍由类型化快照负责；不调用制导、引信或发射初始化。 */
    public void restoreVirtualRuntimeData(CompoundTag tag) {
        if (tag.isEmpty()) return;
        // 在重新入世事件前恢复原始对局与派生授权，保持其它运行数据不变。
        if (tag.contains("ForgeData", 10)) getPersistentData().merge(tag.getCompound("ForgeData"));
        podFireSupport = tag.getBoolean("rvpPodFireSupport");
        datalinkFlight.load(tag);
        virtualLifeEndPending = tag.getBoolean("virtualLifeEndPending");
        detonationSmokeSpawned = tag.getBoolean("detonationSmokeSpawned");
        tickCount = Math.max(0, tag.getInt("entityTickCount"));
        entityData.set(DATA_CHUNK_WAIT_TOTAL, Math.max(0, tag.getInt("chunkWaitTotal")));
        wireBoltIndex = tag.getInt("wireBoltIndex");
        airburstDist = tag.getInt("airburstDist");
        submunitionDepth = tag.getInt("submunitionDepth");
        livingPenetrationLeft = tag.getInt("livingPenetrationLeft");
        wallPenetrationLeft = tag.getInt("wallPenetrationLeft");
        penetrationEventCount = tag.getInt("penetrationEventCount");
        bounceLeft = tag.getInt("bounceLeft");
        bouncesConsumed = tag.getInt("bouncesConsumed");
        bounceFuseCountdown = tag.getInt("bounceFuseCountdown");
        seekerShutOffUntilTick = tag.getInt("seekerShutOffUntilTick");
        infraredFlareReacquiring = tag.getBoolean("infraredFlareReacquiring");
        antiRadiationNextScanTick = tag.getInt("antiRadiationNextScanTick");
        antiRadiationMemoryLeftTick = tag.getInt("antiRadiationMemoryLeftTick");
        armPreselectExclusiveLeftTick = tag.getInt("armPreselectExclusiveLeftTick");
        preselectedVehicleId = resolveVirtualRuntimeEntityId(tag, "preselectedVehicleUuid");
        preselectedRadarIndex = tag.getInt("preselectedRadarIndex");
        motorIgnitionStartTick = tag.getInt("motorIgnitionStartTick");
        guidanceStageIndex = tag.getInt("guidanceStageIndex");
        guidanceStageEnteredTick = tag.getInt("guidanceStageEnteredTick");
        guidanceOverlapResolveIndex = tag.getInt("guidanceOverlapResolveIndex");
        jammingExpireTick = tag.getInt("jammingExpireTick");
        dircmSourceVehicleId = resolveVirtualRuntimeEntityId(tag, "dircmSourceVehicleUuid");
        dircmJamRemainTick = tag.getInt("dircmJamRemainTick");
        dircmNoRedesignateTick = tag.getInt("dircmNoRedesignateTick");
        dircmSelfDestructTick = tag.getInt("dircmSelfDestructTick");
        jammingNextScanTick = tag.getInt("jammingNextScanTick");
        jammingSourceVehicleId = resolveVirtualRuntimeEntityId(tag, "jammingSourceVehicleUuid");
        jammingOffsetRefreshTick = tag.getInt("jammingOffsetRefreshTick");
        jammingGraceExpireTick = tag.getInt("jammingGraceExpireTick");
        jamVehicleNoCollisionUntilTick = tag.getInt("jamVehicleNoCollisionUntilTick");
        jamGracePeriodUntilTick = tag.getInt("jamGracePeriodUntilTick");
        ecmActiveJamRemainTick = tag.getInt("ecmActiveJamRemainTick");
        guidanceMotionSampleTick = tag.getInt("guidanceMotionSampleTick");
        ppnHandoverStartTick = tag.contains("ppnHandoverStartTick", Tag.TAG_INT)
                ? tag.getInt("ppnHandoverStartTick") : -1;
        ppnCaptureLoftHandover = tag.getBoolean("ppnCaptureLoftHandover");
        virtualReentryFlightTick = tag.getInt("virtualReentryFlightTick");
        airburstTriggered = tag.getBoolean("airburstTriggered");
        selfDestructTriggered = tag.getBoolean("selfDestructTriggered");
        launchTargetSnapshot = tag.getBoolean("launchTargetSnapshot");
        terminalIrTargetAcquired = tag.getBoolean("terminalIrTargetAcquired");
        terminalSeekerCaptured = tag.getBoolean("terminalSeekerCaptured");
        antiRadiationLostPermanent = tag.getBoolean("antiRadiationLostPermanent");
        antiRadiationSignalAcquired = tag.getBoolean("antiRadiationSignalAcquired");
        dircmJammed = tag.getBoolean("dircmJammed");
        dircmHitlTemporary = tag.getBoolean("dircmHitlTemporary");
        smokeBreakLock = tag.getBoolean("smokeBreakLock");
        ecmActiveNoReacquire = tag.getBoolean("ecmActiveNoReacquire");
        ecmGPSOffsetApplied = tag.getBoolean("ecmGpsOffsetApplied");
        radarUplinkTargeting = tag.getBoolean("radarUplinkTargeting");
        airburstTravelled = tag.getDouble("airburstTravelled");
        selfDestructTravelled = tag.getDouble("selfDestructTravelled");
        guidanceMotionConfidence = tag.getDouble("guidanceMotionConfidence");
        dircmDeflectStrength = tag.getDouble("dircmDeflectStrength");
        jammingStrength = tag.getDouble("jammingStrength");
        jammingSideSign = tag.getDouble("jammingSideSign");
        jammingHeadingRate = tag.getDouble("jammingHeadingRate");
        jammingOffsetAngleDeg = tag.getDouble("jammingOffsetAngleDeg");
        jammingOffsetBaseBlocks = tag.getDouble("jammingOffsetBaseBlocks");
        jammingOffsetDownBlocks = tag.getDouble("jammingOffsetDownBlocks");
        penetrationDamageMultiplier = tag.getFloat("penetrationDamageMultiplier");
        penetrationSpeedMultiplier = tag.getFloat("penetrationSpeedMultiplier");
        wirePivot = readRemoteVec3(tag, "wirePivot");
        wirePivotPrev = readRemoteVec3(tag, "wirePivotPrev");
        wirePivotBase = readRemoteVec3(tag, "wirePivotBase");
        wirePivotLocal = readRemoteVec3(tag, "wirePivotLocal");
        wirePivotLocalPrev = readRemoteVec3(tag, "wirePivotLocalPrev");
        topAttackSpawnPosition = readRemoteVec3(tag, "topAttackSpawnPosition");
        smartFuseTargetPos = readRemoteVec3(tag, "smartFuseTargetPos");
        submunitionGPSTarget = readRemoteVec3(tag, "submunitionGpsTarget");
        guidanceMotionPosition = readRemoteVec3(tag, "guidanceMotionPosition");
        guidanceMotionVelocity = readRemoteVec3(tag, "guidanceMotionVelocity");
        guidanceMotionAcceleration = readRemoteVec3(tag, "guidanceMotionAcceleration");
        armPreselectLastPos = readRemoteVec3(tag, "armPreselectLastPos");
        saclosOffsetVec = readRemoteVec3(tag, "saclosOffsetVec");
        saclosVelVec = readRemoteVec3(tag, "saclosVelVec");
        saclosLastPhysVec = readRemoteVec3(tag, "saclosLastPhysVec");
        jammingOffsetDir = readRemoteVec3(tag, "jammingOffsetDir");
        smokeInertialPoint = readRemoteVec3(tag, "smokeInertialPoint");
        guidanceMotionTargetUuid = tag.hasUUID("guidanceMotionTargetUuid") ? tag.getUUID("guidanceMotionTargetUuid") : null;
        // 调用已加载目标解析器，只重绑同维度已存在实体，不因读档加载目标区块。
        targetEntity = resolveVirtualRuntimeEntity(tag, "targetEntityUuid");
        smartFuseDetectEntity = resolveVirtualRuntimeEntity(tag, "smartFuseDetectEntityUuid");
        restoreVirtualRuntimeIds(tag, "piercedLiving", piercedLivingIds);
        restoreVirtualRuntimeIds(tag, "directHit", directHitIds);
        restoreVirtualRuntimeIds(tag, "proximityDamaged", proximityDamagedIds);
        guidanceStickyPhaseIndices.clear();
        for (int id : tag.getIntArray("stickyPhases")) guidanceStickyPhaseIndices.add(id);
        guidanceStageEnteredTicks.clear();
        CompoundTag stages = tag.getCompound("stageEnteredTicks");
        for (String key : stages.getAllKeys()) guidanceStageEnteredTicks.put(Integer.parseInt(key), stages.getInt(key));
        radiationPulseTickMap.clear();
        for (var item : tag.getList("radiationPulseTicks", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) item;
            int sourceId = resolveVirtualRuntimeEntityId(entry, "vehicleUuid");
            if (sourceId >= 0) radiationPulseTickMap.put(((long) sourceId << 32)
                    | (entry.getInt("radarIndex") & 0xffffffffL), entry.getInt("tick"));
        }
        // 调用原调度器的状态恢复，热重载不匹配的波次数由调度器拒绝接续。
        if (submunitionRunner != null && tag.contains("submunitionRunner", net.minecraft.nbt.Tag.TAG_COMPOUND))
            submunitionRunner.restoreVirtualState(tag.getCompound("submunitionRunner"));
        virtualShooterWeaponUnitId = tag.contains("shooterWeaponUnit") ? tag.getString("shooterWeaponUnit") : null;
        virtualLaunchWeaponUnitId = tag.contains("launchWeaponUnit") ? tag.getString("launchWeaponUnit") : null;
        // 调用延后绑定入口；发射车尚未加载也保留站名，不能在下一次存档时丢掉操控来源。
        bindVirtualSourceWeaponUnits();
    }

    /** 调用本体武器站公开标识重绑操作源，既支持立即恢复，也支持发射车稍后重新加载。 */
    private void bindVirtualSourceWeaponUnits() {
        if (shooterVehicle == null
                || (virtualShooterWeaponUnitId == null || shooterWeaponUnit != null)
                && (virtualLaunchWeaponUnitId == null || launchWeaponUnit != null)) return;
        for (var part : shooterVehicle.getPartUnits()) if (part instanceof WeaponUnit unit) {
            if (unit.getId() != null && unit.getId().equals(virtualShooterWeaponUnitId)) shooterWeaponUnit = unit;
            if (unit.getId() != null && unit.getId().equals(virtualLaunchWeaponUnitId)) launchWeaponUnit = unit;
        }
    }

    /** 将当前编号解析成稳定身份；只使用真实/虚拟已有目标，不创建新对象。 */
    private void writeVirtualRuntimeEntityId(CompoundTag tag, String key, int entityId) {
        // 调用统一目标解析器，读取当前会话的实体身份。
        Entity entity = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.resolve(level(), entityId);
        if (entity != null) tag.putUUID(key, entity.getUUID());
    }

    /** 读档时按 UUID 重绑本次实体编号；目标未知就使用“未绑定”，不会误用旧编号。 */
    private int resolveVirtualRuntimeEntityId(CompoundTag tag, String key) {
        Entity entity = resolveVirtualRuntimeEntity(tag, key);
        return entity == null ? -1 : entity.getId();
    }

    /** 命中去重集合以 UUID 保存，防止服务器重开后错误屏蔽新编号对应的无关目标。 */
    private void writeVirtualRuntimeIds(CompoundTag tag, String key, Set<Integer> ids) {
        var entries = new net.minecraft.nbt.ListTag();
        for (int id : ids) {
            CompoundTag entry = new CompoundTag();
            writeVirtualRuntimeEntityId(entry, "uuid", id);
            if (entry.hasUUID("uuid")) entries.add(entry);
        }
        tag.put(key, entries);
    }

    /** 恢复已加载的原命中目标，缺失目标不会以旧整数编号误认新实体。 */
    private void restoreVirtualRuntimeIds(CompoundTag tag, String key, Set<Integer> ids) {
        ids.clear();
        for (var item : tag.getList(key, net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            int id = resolveVirtualRuntimeEntityId((CompoundTag) item, "uuid");
            if (id >= 0) ids.add(id);
        }
    }

    /** UUID 查询只读取已有目标，不把旧运行时整数编号当作跨服务器身份。 */
    @Nullable
    protected final Entity resolveVirtualRuntimeEntity(CompoundTag tag, String key) {
        if (!tag.hasUUID(key) || !(level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) return null;
        UUID uuid = tag.getUUID(key);
        Entity real = serverLevel.getEntity(uuid);
        if (real != null && real.isAlive()) return real;
        // 调用统一虚拟目标源；未初始化记录不会在这里被创建或推进。
        for (var target : org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileManager.targets(serverLevel))
            if (target.getUUID().equals(uuid)) return target;
        return null;
    }

    /*=======================虚拟中段弹体 END=======================*/

    /* ============新弹体chunk路径规划============ */

    @Override
    public void remove(Entity.RemovalReason reason) {
        RVP_MissileDatalinks.unregister(this);
        if (virtualMidcourseTarget) {
            // 调用权威记录删除入口；直击、近炸和 APS 的既有引爆链最终都会到达这里。
            org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileManager.removeTarget(this);
        }
        RVP_ChunkPathLoadManager.releaseEntity(this);
        RVP_ProjectileLifecycleDebug.noteRemoved(this, reason);
        super.remove(reason);
    }

    /** 标记不入世的虚拟目标；真实恢复对象使用默认 false。 */
    public final void setVirtualMidcourseTarget(boolean virtualTarget) {
        virtualMidcourseTarget = virtualTarget;
    }

    /** 雷达高度查询与移除链据此识别虚拟记录，禁止按武器名称分支。 */
    public final boolean isVirtualMidcourseTarget() {
        return virtualMidcourseTarget;
    }

    /** 写入服务端采用的地面高度，避免客户端缺失区块时算错雷达高度门。 */
    public final void setVirtualMidcourseGroundHeight(@Nullable Integer groundHeight) {
        virtualMidcourseGroundHeight = groundHeight;
    }

    /** 返回仅供虚拟目标扫描使用的地面高度快照，单位格。 */
    @Nullable
    public final Integer getVirtualMidcourseGroundHeight() { return virtualMidcourseGroundHeight; }

    /** 发射来源重新加载后补回引用；暂时查不到时保留旧引用，与真实在途弹的敌我口径一致。 */
    public final void refreshVirtualMidcourseSources(@Nullable AbstractVehicle sourceVehicle,
                                                     @Nullable LivingEntity sourceOwner) {
        if (!virtualMidcourseTarget) return;
        if (sourceVehicle != null) {
            if (shooterVehicle != sourceVehicle) {
                shooterWeaponUnit = null;
                launchWeaponUnit = null;
            }
            shooterVehicle = sourceVehicle;
            vehicle = sourceVehicle;
            // 读档时来源稍后加载，按保存的站名接回制导和线导锚点。
            bindVirtualSourceWeaponUnits();
        }
        // 调用原版弹射物所有者入口，保持所有者 UUID 与缓存引用一起更新。
        if (sourceOwner != null) setOwner(sourceOwner);
    }

    /**
     * 是否为该 RVP 弹体启用动态区块路径保护。
     * 普通 Bullet 覆盖为 false；按实体类型分流，不读取武器 ID。
     */
    protected boolean shouldKeepDynamicChunkPathLoaded() {
        return true;
    }

    /** 吊舱任务和由其派生的子弹药在入世前固定来源，不信任客户端同步数据。 */
    public final void markPodFireSupport() {
        podFireSupport = true;
    }

    /** @return 当前弹体是否豁免航空区域限制。 */
    public final boolean isPodFireSupport() {
        return podFireSupport;
    }

    /** 服务端判定一个实际飞行段或当前位置，返回 true 表示调用方必须停止本刻处理。 */
    public final boolean enforceFlightArea(Vec3 from, Vec3 to) {
        if (podFireSupport || !RVP_ProjectileAreaApi.hasProvider() || !(level() instanceof ServerLevel server)) {
            return false;
        }
        // 调用外部区域规则，实际移除统一走标准弹体清理链。
        return !isAlive() || (!RVP_ProjectileAreaApi.allows(server, from, to)
                && RVP_ProjectileAreaApi.selfDestruct(this));
    }

    /** 与本刻碰撞检测使用相同的起终点。未注册时不为机炮齐射额外分配向量。 */
    protected final boolean flightStepRejected() {
        return !podFireSupport && RVP_ProjectileAreaApi.hasProvider()
                && enforceFlightArea(collisionSegmentStart(), collisionSegmentEnd());
    }

    /** 炮火支援生成器在实体入世前调用；不改变普通载具弹体的默认策略。 */
    public final void setRemoteChunkPathEnabled(boolean enabled) {
        this.remoteChunkPathEnabled = enabled;
    }

    /** @return 是否显式启用了炮火支援远程路径保护。 */
    protected final boolean isRemoteChunkPathEnabled() {
        return remoteChunkPathEnabled;
    }

    /**
     * 弹体成功加入世界后提交首个路径窗口；Ticket 仍由下一 ServerTick START 统一分配。
     */
    public final void primeDynamicChunkPath() {
        // 出生点已经越界时，在提交首个路径请求前立即销毁，包含不申请路径的机炮弹。
        if (enforceFlightArea(position(), position())) return;
        if (!level().isClientSide() && isAlive() && shouldKeepDynamicChunkPathLoaded()) {
            requestDynamicChunkPath(RVP_ChunkPathLoadManager.RequestPriority.ACTIVE_PROJECTILE);
        }
    }

    /** @return 扣除区块等待暂停时间后的飞行 Tick。 */
    public final int getFlightTickCount() {
        return Math.max(0, tickCount - entityData.get(DATA_CHUNK_WAIT_TOTAL));
    }

    /** @return 当前是否因运动路径尚未就绪而等待。 */
    public final boolean isWaitingForChunk() {
        return entityData.get(DATA_CHUNK_WAITING);
    }

    /** 等待态优先刷新路径并复查；返回 true 表示本 Tick 必须保持当前位置。 */
    protected final boolean tickChunkWaitGate() {
        if (!isWaitingForChunk()) {
            return false;
        }
        RVP_ChunkPathLoader.PathLoadResult result = requestDynamicChunkPath(
                RVP_ChunkPathLoadManager.RequestPriority.WAITING_PROJECTILE);
        if (result.currentTickPathReady()) {
            int waited = chunkWaitTicks;
            chunkWaitTicks = 0;
            entityData.set(DATA_CHUNK_WAITING, false);
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.CHUNK_READY_RESUME,
                    () -> formatChunkPathState(result, waited));
            return false;
        }

        chunkWaitTicks++;
        entityData.set(DATA_CHUNK_WAIT_TOTAL, entityData.get(DATA_CHUNK_WAIT_TOTAL) + 1);
        if (chunkWaitTicks >= MAX_PROJECTILE_CHUNK_WAIT_TICKS) {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.CHUNK_WAIT_TIMEOUT,
                    () -> formatChunkPathState(result, chunkWaitTicks) + " action=discard");
            RVP_ChunkPathLoadManager.releaseEntity(this);
            discard();
        }
        return true;
    }

    /** 从活动飞行切换为等待；仅在尚未推进飞行状态时把转换 Tick 计入暂停时钟。 */
    protected final void enterChunkWait(
            RVP_ChunkPathLoader.PathLoadResult result,
            boolean flightStateAdvanced) {
        if (isWaitingForChunk()) {
            return;
        }
        chunkWaitTicks = flightStateAdvanced ? 0 : 1;
        if (!flightStateAdvanced) {
            entityData.set(DATA_CHUNK_WAIT_TOTAL, entityData.get(DATA_CHUNK_WAIT_TOTAL) + 1);
        }
        entityData.set(DATA_CHUNK_WAITING, true);
        RVP_ProjectileLifecycleDebug.noteEvent(this,
                RVP_ProjectileLifecycleDebug.Event.WAITING_FOR_CHUNK,
                () -> formatChunkPathState(result, chunkWaitTicks));
    }

    /** 向纯路径加载器提交当前速度窗口。 */
    protected final RVP_ChunkPathLoader.PathLoadResult requestDynamicChunkPath(
            RVP_ChunkPathLoadManager.RequestPriority priority) {
        if (!shouldKeepDynamicChunkPathLoaded()) {
            return new RVP_ChunkPathLoader.PathLoadResult(
                    0, 0, 0, null, RVP_ChunkPathLoader.ChunkReadiness.READY,
                    false, false, true);
        }
        Vec3 motion = getDeltaMovement();
        int horizon = PROJECTILE_CHUNK_HORIZON_TICKS;
        if (!podFireSupport && RVP_ProjectileAreaApi.hasProvider() && level() instanceof ServerLevel server) {
            // 首刻速度还可能因制导改变。仅预热允许的连续窗口，零刻只保留脚下区块。
            horizon = RVP_ProjectileAreaPath.allowedTicks(server, position(), motion, horizon);
            if (horizon == 0) motion = Vec3.ZERO;
        }
        return RVP_ChunkPathLoader.requestProjectedPath(
                this, position(), motion, Math.max(1, horizon), priority);
    }

    /** 生命周期转换日志的统一字段，便于直接定位预算、截断或区块就绪问题。 */
    private static String formatChunkPathState(RVP_ChunkPathLoader.PathLoadResult result, int waitTicks) {
        String first = result.firstUnreadyChunk() == null
                ? "<null>"
                : "(" + result.firstUnreadyChunk().x + "," + result.firstUnreadyChunk().z + ")";
        return "plannedChunkCount=" + result.plannedChunkCount()
                + " requestedChunkCount=" + result.requestedChunkCount()
                + " readyChunkCount=" + result.readyChunkCount()
                + " firstUnreadyChunk=" + first
                + " firstUnreadyState=" + result.firstUnreadyState()
                + " chunkWaitTicks=" + waitTicks
                + " budgetExhausted=" + result.budgetExhausted()
                + " projectedPathTruncated=" + result.projectedPathTruncated();
    }

    /* ============新弹体chunk路径规划 END============ */

    /**
     * 线导视觉线服务端逻辑：更新发射枢轴世界坐标（随武器站枢轴移动）并同步线缆激活状态到实体数据。
     */
    protected void tickWireLink() {
        if (!entityData.get(DATA_WIRE_ENABLED)) {
            if (entityData.get(DATA_WIRE_ACTIVE)) {
                entityData.set(DATA_WIRE_ACTIVE, false);
            }
            return;
        }
        // 保存上一 tick 的枢轴，供客户端渲染 partialTick 插值，消除 20Hz 同步的跳变抖动
        wirePivotPrev = wirePivot;
        wirePivotLocalPrev = wirePivotLocal;
        if (launchWeaponUnit != null) {
            // 起点固定在这发导弹实际出膛的那根管口（bolt 索引），并随武器站旋转/移动而更新
            Vec3 pivot = null;
            if (wireBoltIndex >= 0) {
                List<AimContext> aims = launchWeaponUnit.aimContexts();
                if (wireBoltIndex < aims.size()) {
                    pivot = aims.get(wireBoltIndex).from;
                }
            }
            if (pivot == null) {
                // 兜底：枢轴 + 发射时刻记录的管口局部偏移（不跳管，避免双线/扇面）。
                // 绝不能 fallback 到 aimContext()：服务端 currentBolt 恒为 0，轮射时会把
                // 起点跳到另一根管，客户端插值后看起来像"一根导弹接两根线"。
                pivot = launchWeaponUnit.worldPivotPosition().add(wirePivotBase);
            }
            if (pivot != null) {
                wirePivot = pivot;
            }
        } else if (shooterWeaponUnit != null) {
            // 起点跟随当前 bolt 的出膛位置（管口），随武器站旋转/移动而更新
            AimContext aim = shooterWeaponUnit.aimContext();
            Vec3 pivot = aim != null ? aim.from : shooterWeaponUnit.worldPivotPosition();
            if (pivot != null) {
                wirePivot = pivot;
            }
        }
        // 同步锚点在载具本地坐标系的偏移：客户端用"渲染中的载具变换"重建锚点，
        // 锚点始终贴住玩家看到的管口，消除客户端载具速度外推/网络延迟与服务端枢轴之间的相位差（运动抖动）。
        AbstractVehicle wireVehicle = launchWeaponUnit != null ? launchWeaponUnit.getVehicle()
                : shooterWeaponUnit != null ? shooterWeaponUnit.getVehicle() : null;
        if (wireVehicle != null) {
            Vector3f local = new Vector3f(
                    (float) (wirePivot.x - wireVehicle.position().x),
                    (float) (wirePivot.y - wireVehicle.position().y),
                    (float) (wirePivot.z - wireVehicle.position().z));
            wireVehicle.rotYXZ().invert().transform(local);
            wirePivotLocal = new Vec3(local.x, local.y, local.z);
            entityData.set(DATA_WIRE_VEHICLE_ID, wireVehicle.getId());
            entityData.set(DATA_WIRE_PIVOT_LOCAL_X, local.x);
            entityData.set(DATA_WIRE_PIVOT_LOCAL_Y, local.y);
            entityData.set(DATA_WIRE_PIVOT_LOCAL_Z, local.z);
            entityData.set(DATA_WIRE_PIVOT_LOCAL_PREV_X, (float) wirePivotLocalPrev.x);
            entityData.set(DATA_WIRE_PIVOT_LOCAL_PREV_Y, (float) wirePivotLocalPrev.y);
            entityData.set(DATA_WIRE_PIVOT_LOCAL_PREV_Z, (float) wirePivotLocalPrev.z);
        } else {
            entityData.set(DATA_WIRE_VEHICLE_ID, -1);
        }
        boolean active = rvp$isWireActive();
        entityData.set(DATA_WIRE_PIVOT_X, (float) wirePivot.x);
        entityData.set(DATA_WIRE_PIVOT_Y, (float) wirePivot.y);
        entityData.set(DATA_WIRE_PIVOT_Z, (float) wirePivot.z);
        entityData.set(DATA_WIRE_PIVOT_PREV_X, (float) wirePivotPrev.x);
        entityData.set(DATA_WIRE_PIVOT_PREV_Y, (float) wirePivotPrev.y);
        entityData.set(DATA_WIRE_PIVOT_PREV_Z, (float) wirePivotPrev.z);
        entityData.set(DATA_WIRE_ACTIVE, active);
    }

    /** 线缆当前是否应显示（服务端判定后经 {@link #DATA_WIRE_ACTIVE} 同步给客户端）。 */
    public boolean rvp$isWireActive() {
        if (!entityData.get(DATA_WIRE_ENABLED)) {
            return false;
        }
        return rvp$computeWireActive();
    }

    /** 制导有效判定：仍处于激活引导段（引导源非 NONE）。HITL/MCLOS 线导可重写。 */
    protected boolean rvp$computeWireActive() {
        if (rvpData == null) {
            return true;
        }
        RVP_GuidanceActiveConfig active = RVP_GuidanceModelResolver.resolveActive(
                rvpData.getGuidanceData(), getGuidancePhaseState().phase());
        return active != null && active.guidanceType() != RVP_EnumGuidanceType.NONE;
    }

    protected void tickGuidance() {
        // 智能引信：已接管制导后直接飞向目标点，不再走正常制导/线导逻辑。
        // 被干扰期间不执行：光电干扰已切断导弹引导，禁止智能引信追踪接管（避免残留追踪效果）。
        if (!datalinkFlight.isWaiting() && jammingStrength <= 0.0 && smartFuseActive && smartFuseTargetPos != null) {
            if (!level().isClientSide()) {
                tickSmartFuseGuidance();
            }
            return;
        }
        if (!level().isClientSide() && !datalinkFlight.isWaiting()) {
            // 目的：视线类制导（SACLOS/LBR）不参与实体追踪——弹上即使残留 targetEntity，
            // 也不把 targetPos/lastGuidancePos 刷成锁定目标实时位置（防止 evaluate 失败时
            // 惯性分支追发射锁定目标）；LH/SALH 锁定追踪与 HITL_TV 实时跟随保持原逻辑。
            boolean allowEntityTracking = rvpData == null
                    || (!rvpData.isVehicleLaserGuided() && !rvpData.isLineOfSightGuided())
                    || rvpData.isSaclosTvGuided()
                    // 主段 SACLOS 的禁实体追踪规则不能延续到已接管的末段红外，否则每刻清锁。
                    || (guidancePhaseState.isTerminal() && !isTerminalSeekerHandoffPending());
            if (!allowEntityTracking && targetEntity != null) {
                targetEntity = null;
                resetGuidanceTargetMotion();
            }
            org.ywzj.rvp.guidance.saclos.RVP_SaclosDesignation.tickUpdateLiveTarget(this);
            // Mid-course update: if we have a live targetEntity (from launch lock),
            // update targetPos every tick so IOG/coast phase and the new motion snapshot
            // both track a moving target. The base MissileEntity path also uses a live
            // Java Entity reference; five-tick sampling made high-acceleration targets lag.
            // TV 必须先做烟雾/速度检查，唯有 TV 制导源可更新该弹的实体记忆。
            boolean tvValidatedTracking = rvpData != null && (rvpData.isSaclosTvGuided()
                    || org.ywzj.rvp.guidance.RVP_OpticalTargeting.isOptical(rvpData.getGuidanceData().getGuidanceType()));
            if (allowEntityTracking && !tvValidatedTracking && targetEntity != null && targetEntity.isAlive()) {
                targetPos = aimPoint(targetEntity);
                lastGuidancePos = targetPos;
                // 调用本项目目标运动采样器，即使本 Tick 因包线/干扰未产生制导意图也保留速度历史，
                // 防止重新进入 PIP 时把连续变向误判成首个恒速样本。
                updateGuidanceTargetMotion(targetEntity, targetPos);
            } else if (!tvValidatedTracking && targetEntity != null && !targetEntity.isAlive()) {
                // Target died, clear it
                targetEntity = null;
                resetGuidanceTargetMotion();
            }
        }
        // 服务器弹体位置积分调用
        RVP_GuidanceController.tick(this);
    }

    /**
     * 智能引信制导：导弹飞向触发时刻计算的目标点（检测点正上方 ±随机半径圆内、触发时刻导弹高度），
     * 到达判定（水平 ≤ arrive_horizontal 且 垂直 ≤ arrive_vertical）后引爆。
     * 仅服务端执行；客户端导弹依赖服务端位置同步，不自行制导。
     */
    private void tickSmartFuseGuidance() {
        if (smartFuseTargetPos == null) {
            return;
        }
        if (RVP_ProjectileMotion.isPreIgnitionAttitudeLocked(this)) {
            // 冷发射点火前不让智能引信直控改写弹体速度方向或模型朝向，点火后再接管目标点飞行。
            return;
        }
        RVP_FuseData fuse = rvpData == null ? null : rvpData.getFuseData();
        float arriveH = fuse == null ? 0.5f : fuse.getTopAttackSmartArriveHorizontal();
        float arriveV = fuse == null ? 1.0f : fuse.getTopAttackSmartArriveVertical();
        Vec3 pos = position();
        double dx = smartFuseTargetPos.x - pos.x;
        double dz = smartFuseTargetPos.z - pos.z;
        double dy = Math.abs(smartFuseTargetPos.y - pos.y);
        if (Math.sqrt(dx * dx + dz * dz) <= arriveH && dy <= arriveV) {
            RVP_TopAttackDebug.noteTick(this, "SMART DETONATE target="
                    + RVP_ProjectileLifecycleDebug.formatVec(smartFuseTargetPos)
                    + " from=" + RVP_ProjectileLifecycleDebug.formatVec(pos));
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.FUSE,
                    () -> "type=TOP_ATTACK_SMART source=arrive position="
                            + RVP_ProjectileLifecycleDebug.formatVec(smartFuseTargetPos));
            smartFuseActive = false;
            // 到达容差内吸附到目标点，保证子母弹从目标点正上方精确生成
            setPos(smartFuseTargetPos);
            detonateFuseAt(smartFuseTargetPos, FuseDetonation.PROXIMITY, smartFuseDetectEntity);
            return;
        }
        Vec3 current = getDeltaMovement();
        double base = Math.max(getFlightSpeed(), current.length());
        if (base <= 1.0E-6) {
            return;
        }
        Vec3 toTarget = smartFuseTargetPos.subtract(pos);
        double dist = toTarget.length();
        // 按剩余距离缩放速度：速度 ≤ 距离 × 0.9，单调收敛，保证单 tick 位移不会
        // 跨越目标点（否则高速导弹每 tick 穿越 3.5 格，永远落不进到达判定圆而绕圈乱晃）。
        double speed = Math.min(base, dist * 0.9);
        if (speed <= 1.0E-6) {
            return;
        }
        Vec3 next = toTarget.normalize().scale(speed);
        setDeltaMovement(next);
        // 智能引信分支绕过常规运动积分，需在此同步当前速率，防止下一 Tick 读到接管前的高速值。
        updateFlightSpeedState(next);
        RVP_ProjectileMotion.applyGuidanceFacing(this, next);
    }

    protected static boolean usesCannonBallistics(RVP_EnumWeaponKind kind) {
        return kind == RVP_EnumWeaponKind.MACHINEGUN;
    }

    protected boolean usesCannonBallistics() {
        return usesCannonBallistics(weaponKind);
    }

    /**
     * Same integration as {@link org.ywzj.vehicle.entity.weapon.BulletEntity#tick()}:
     * position += velocity; velocity *= (1 - friction); velocity.y -= gravity.
     */
    protected void tickMotion() {
        if (usesCannonBallistics()) {
            return;
        }
        // 智能引信已接管制导：不再走发动机推进/弹道积分，速度完全由
        // tickSmartFuseGuidance 按剩余距离缩放控制（单调收敛，避免高速
        // 穿越目标点导致绕圈乱晃），这里只做位置平移。
        // 被干扰期间接管已被取消（tickTopAttackFuse），保持与 tickGuidance 一致。
        if (smartFuseActive && jammingStrength <= 0.0) {
            setPos(position().add(motionDisplacement(getDeltaMovement())));
            return;
        }
        if (submunitionDeploymentMotionActive) {
            // 调用本项目分量化部署积分：先衰减初始 X/Z，再独立叠加风偏，避免总速度被风场急刹。
            tickDeploymentBallisticMotion();
            return;
        }
        // 调用本项目风漂工具：未启用部署分量时保持既有总速度收敛语义和兼容行为。
        applyWindDrift();
        if (rvpData != null && rvpData.usesPropulsion()) {
            RVP_ProjectileMotion.tickMissileMove(this);
            return;
        }
        tickBallisticMotion();
    }

    /** 仅服务器真实弹体执行风漂；客户端继续依赖实体位置同步。 */
    private void applyWindDrift() {
        if (level().isClientSide() || rvpData == null || inheritedWindDirection.lengthSqr() < 1.0E-10) {
            return;
        }
        long seed = getUUID().getMostSignificantBits() ^ getUUID().getLeastSignificantBits();
        setDeltaMovement(RVP_WindDriftUtil.apply(
                getDeltaMovement(), inheritedWindDirection,
                rvpData.getProjectileData().getWindData(), seed, getFlightTickCount()));
    }

    /**
     * 分量化子弹药简化弹道：基础弹道、独立指数衰减的部署 X/Z 和散布 Y、风偏分别积分后再合成。
     */
    private void tickDeploymentBallisticMotion() {
        Vec3 currentVelocity = getDeltaMovement();
        Vec3 externalDelta = currentVelocity.subtract(deploymentLastComposedVelocity);
        if (externalDelta.lengthSqr() > 1.0E-16D) {
            // 碰撞、穿透和其他项目系统会直接改总速度；差值并入基础分量，防止下一 Tick 被旧分量覆盖。
            deploymentBaseVelocity = RVP_DeploymentMotionUtil.absorbExternalDelta(
                    deploymentBaseVelocity, currentVelocity, deploymentLastComposedVelocity);
        }

        float halfLife = rvpData.getProjectileData().getDeploymentHorizontalHalfLifeTicks();
        // 调用本项目部署数学工具：按配置半衰期只衰减 X/Z，方向与 Y 均不突变。
        deploymentHorizontalVelocity = RVP_DeploymentMotionUtil.decayHorizontal(
                deploymentHorizontalVelocity, halfLife);
        float verticalHalfLife = rvpData.getProjectileData().getDeploymentVerticalHalfLifeTicks();
        // 调用本项目部署数学工具：按独立半衰期只衰减散布生成的 Y，重力和显式冲量仍留在基础分量。
        deploymentVerticalVelocity = RVP_DeploymentMotionUtil.decayVertical(
                deploymentVerticalVelocity, verticalHalfLife);

        Vec3 baseVelocity = deploymentBaseVelocity;
        if (!isInWater()) {
            float dragInAir = rvpData.getDragInAir();
            if (isMissile()) {
                dragInAir *= RVP_ProjectileMotion.resolveMissileAltitudeDragFactor(this, rvpData);
            }
            float gravity = rvpData.getGravity();
            if (isGPSCruisePhaseActive()) {
                gravity *= resolveGPSCruiseGravityScale();
            }
            baseVelocity = baseVelocity.add(0.0D, gravity, 0.0D);
            baseVelocity = applyMchHorizontalDrag(baseVelocity, dragInAir);
        } else {
            baseVelocity = baseVelocity.add(0.0D, rvpData.getGravityInWater(), 0.0D);
            baseVelocity = applyMchHorizontalDrag(baseVelocity, rvpData.getDragInWater());
        }
        deploymentBaseVelocity = baseVelocity;

        long seed = getUUID().getMostSignificantBits() ^ getUUID().getLeastSignificantBits();
        // 调用本项目独立风偏积分：风速与扰动只更新风偏贡献，不收敛或阻尼其他两个速度分量。
        deploymentWindVelocity = RVP_WindDriftUtil.updateContribution(
                deploymentWindVelocity, inheritedWindDirection,
                rvpData.getProjectileData().getWindData(), seed, getFlightTickCount());

        Vec3 composed = deploymentBaseVelocity
                .add(deploymentHorizontalVelocity)
                .add(deploymentVerticalVelocity)
                .add(deploymentWindVelocity);
        if (rvpData.getProjectileData().isConstantSpeed() && composed.lengthSqr() > 1.0E-6D) {
            double targetSpeed = getMotionSpeedReference();
            scaleDeploymentComponents(targetSpeed / composed.length());
            composed = deploymentBaseVelocity
                    .add(deploymentHorizontalVelocity)
                    .add(deploymentVerticalVelocity)
                    .add(deploymentWindVelocity);
        }
        Vec3 clamped = clampSpeed(composed);
        synchronizeDeploymentComponentsAfterClamp(composed, clamped);

        setDeltaMovement(clamped);
        advanceProjectile(clamped);
        deploymentLastComposedVelocity = clamped;
        updateFlightSpeedState(clamped);
        RVP_ProjectileMotion.applyRotationFromVelocity(this, clamped);
    }

    /** 总速率钳制后同比缩放四个内部速度分量，确保它们下一 Tick 仍精确重组为当前总速度。 */
    private void synchronizeDeploymentComponentsAfterClamp(Vec3 beforeClamp, Vec3 afterClamp) {
        double beforeSpeed = beforeClamp.length();
        if (beforeSpeed <= 1.0E-10D || beforeClamp.distanceToSqr(afterClamp) <= 1.0E-16D) {
            return;
        }
        double scale = afterClamp.length() / beforeSpeed;
        scaleDeploymentComponents(scale);
    }

    /** 以同一倍率缩放全部内部速度分量，保持合成方向及各分量比例不变。 */
    private void scaleDeploymentComponents(double scale) {
        deploymentBaseVelocity = deploymentBaseVelocity.scale(scale);
        deploymentHorizontalVelocity = deploymentHorizontalVelocity.scale(scale);
        deploymentVerticalVelocity = deploymentVerticalVelocity.scale(scale);
        deploymentWindVelocity = deploymentWindVelocity.scale(scale);
    }

    /** 发射后由 {@link org.ywzj.rvp.weapon.core.RVP_ProjectileSpawner} 在叠加载机速度后调用。 */
    public void finalizeSpawnOrientation(AimRot aim) {
        RVP_ProjectileMotion.finalizeSpawnOrientation(this, aim);
    }

    /** 无推力配置时的简化弹道（MCH 重力 + {@link #applyMchHorizontalDrag}，可选恒定速度）。 */
    protected void tickBallisticMotion() {
        Vec3 velocity = getDeltaMovement();
        if (!isInWater()) {
            if (!isMissile() && !isGPSCruisePhaseActive()
                    && !rvpData.getProjectileData().isConstantSpeed()) {
                // 调用本项目共享无制导弹道步进，使实体与炮火反解严格使用同一 Tick 顺序。
                RVP_UnguidedBallisticMath.Step step = RVP_UnguidedBallisticMath.stepProjectile(
                        position(), velocity, rvpData);
                velocity = step.velocity();
                setDeltaMovement(velocity);
                advanceProjectile(velocity);
                updateFlightSpeedState(velocity);
                RVP_ProjectileMotion.applyRotationFromVelocity(this, velocity);
                return;
            }
            float dragInAir = rvpData.getDragInAir();
            if (isMissile()) dragInAir *= RVP_ProjectileMotion.resolveMissileAltitudeDragFactor(this, rvpData);
            float gravity = rvpData.getGravity();
            if (isGPSCruisePhaseActive()) gravity *= resolveGPSCruiseGravityScale();
            velocity = velocity.add(0, gravity, 0);
            velocity = applyMchHorizontalDrag(velocity, dragInAir);
            if (!isMissile()) {
                // 调用共享无动力弹体阻力：巡航/恒速分支也必须与 stepProjectile 同口径，否则炸弹会突然“变轻”。
                velocity = RVP_UnguidedBallisticMath.applyBallisticDrag(velocity, position().y, rvpData);
            }
        } else {
            velocity = velocity.add(0, rvpData.getGravityInWater(), 0);
            velocity = applyMchHorizontalDrag(velocity, rvpData.getDragInWater());
        }
        if (rvpData.getProjectileData().isConstantSpeed() && velocity.lengthSqr() > 1.0E-6) {
            velocity = velocity.normalize().scale(getMotionSpeedReference());
        }
        velocity = clampSpeed(velocity);
        // 调用本项目攻角门控和阻力结算，让无发动机导弹同样承担攻角能量代价。
        if (RVP_ProjectileMotion.usesAttackAngle(this)) {
            velocity = RVP_ProjectileMotion.applyInducedDrag(this, velocity, rvpData);
        }
        setDeltaMovement(velocity);
        advanceProjectile(velocity);
        updateFlightSpeedState(velocity);
        RVP_ProjectileMotion.applyRotationFromVelocity(this, velocity);
    }

    private Vec3 clampSpeed(Vec3 velocity) {
        return RVP_ProjectileMotion.clampSpeed(this, velocity, rvpData);
    }

    /**
     * MCH {@code DragInAir}: gravity already applied to Y; subtract {@code drag} along velocity direction
     * from X/Z only (see {@code MCH_EntityBaseBullet#onUpdate}).
     */
    static Vec3 applyMchHorizontalDrag(Vec3 velocity, float drag) {
        if (drag <= 0f) {
            return velocity;
        }
        double speed = velocity.length();
        if (speed <= 1.0E-6) {
            return velocity;
        }
        double dirX = velocity.x / speed;
        double dirZ = velocity.z / speed;
        return new Vec3(
                velocity.x - dirX * drag,
                velocity.y,
                velocity.z - dirZ * drag
        );
    }

    protected boolean tickDelayFuse() {
        int delay = rvpData.getDelayFuse();
        if (delay > 0 && updateCount >= delay) {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.FUSE,
                    () -> "type=DELAY delay=" + delay + " update=" + updateCount
                            + " position=" + RVP_ProjectileLifecycleDebug.formatVec(position()));
            detonateFuseAt(position(), FuseDetonation.NORMAL);
            return true;
        }
        return false;
    }

    /**
     * 近地引信：检测当前位置正下方及本 Tick 完整运动段的世界系垂直离地高度。
     *
     * @return true 表示引信已经触发并结束当前弹体 Tick
     */
    protected boolean tickGroundProximityFuse() {
        if (rvpData == null || level().isClientSide()) {
            return false;
        }
        // 发射安全期内连近地引信一起抑制：否则弹体穿过山体时仍会在山体内空爆。
        if (isBlockCollisionSafetyActive()) {
            return false;
        }
        RVP_FuseData fuse = rvpData.getFuseData();
        float clearance = fuse.getGroundProximityFuseDistance();
        // 调用本项目近地引信数学判定：零距离禁用，且使用独立 arm_tick 控制解保。
        if (!RVP_GroundProximityFuseMath.isArmed(
                clearance, fuse.getGroundProximityFuseArmTick(), updateCount)) {
            return false;
        }

        Vec3 segmentStart = collisionSegmentStart();
        Vec3 segmentEnd = collisionSegmentEnd();
        if (submunitionGPSRangeAllows(segmentStart)) {
            Vec3 downEnd = segmentStart.add(0.0D, -clearance, 0.0D);
            BlockHitResult currentGroundHit = level().clip(new ClipContext(
                    segmentStart, downEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
            if (currentGroundHit.getType() != HitResult.Type.MISS) {
                detonateGroundProximityFuse(segmentStart, clearance, "current_clearance");
                return true;
            }
        }

        Vec3 movement = segmentEnd.subtract(segmentStart);
        if (movement.lengthSqr() <= 1.0E-12D) {
            return false;
        }
        Vec3 shiftedStart = segmentStart.add(0.0D, -clearance, 0.0D);
        Vec3 shiftedEnd = segmentEnd.add(0.0D, -clearance, 0.0D);
        BlockHitResult sweptGroundHit = level().clip(new ClipContext(
                shiftedStart, shiftedEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
        if (sweptGroundHit.getType() == HitResult.Type.MISS) {
            return false;
        }

        // 调用本项目几何换算：将下移后的碰撞点恢复到弹体原运动段上的准确起爆位置。
        Vec3 detonationPosition = RVP_GroundProximityFuseMath.restoreDetonationPosition(
                segmentStart, segmentEnd, sweptGroundHit.getLocation(), clearance);
        if (!submunitionGPSRangeAllows(detonationPosition)
                || hasCollisionBeforeGroundFuse(segmentStart, segmentEnd, detonationPosition)) {
            return false;
        }
        setPos(detonationPosition);
        detonateGroundProximityFuse(detonationPosition, clearance, "swept_segment");
        return true;
    }

    /**
     * 检查原运动段是否在近地起爆点之前先撞到实体或方块，避免偏移射线让弹体越过墙体/目标后空爆。
     */
    private boolean hasCollisionBeforeGroundFuse(Vec3 segmentStart, Vec3 segmentEnd, Vec3 detonationPosition) {
        double fuseDistanceSqr = segmentStart.distanceToSqr(detonationPosition);
        Vec3 step = segmentEnd.subtract(segmentStart);
        if (!isEntityCollisionSafetyActive()) {
            // 调用本项目路径实体检测：保持与正式 tickHit 相同的实体碰撞优先级与过滤结果。
            BulletHitResult entityHit = findEntityOnPathForSegment(segmentStart, segmentEnd, step);
            boolean jamVehicleImmune = isJamVehicleCollisionImmune() && entityHit != null
                    && (entityHit.getEntity() instanceof AbstractVehicle
                    || entityHit.getEntity() instanceof ServerPlayer);
            if (!jamVehicleImmune && entityHit != null
                    && entityHit.getEntity() != vehicle
                    && (vehicle == null || !vehicle.getPassengers().contains(entityHit.getEntity()))
                    && !piercedLivingIds.contains(entityHit.getEntity().getId())
                    && segmentStart.distanceToSqr(entityHit.getLocation()) < fuseDistanceSqr) {
                return true;
            }
        }
        if (!isBlockCollisionSafetyActive()) {
            BlockHitResult blockHit = level().clip(new ClipContext(
                    segmentStart, segmentEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
            return blockHit.getType() != HitResult.Type.MISS
                    && segmentStart.distanceToSqr(blockHit.getLocation()) < fuseDistanceSqr;
        }
        return false;
    }

    /** 调用本项目统一引爆链，让近地引信同时支持标准爆炸与 {@code on_fuse} 子弹药释放。 */
    private void detonateGroundProximityFuse(Vec3 position, float clearance, String source) {
        RVP_ProjectileLifecycleDebug.noteEvent(this,
                RVP_ProjectileLifecycleDebug.Event.FUSE,
                () -> "type=GROUND_PROXIMITY source=" + source
                        + " clearance=" + RVP_ProjectileLifecycleDebug.decimal(clearance)
                        + " position=" + RVP_ProjectileLifecycleDebug.formatVec(position));
        detonateFuseAt(position, FuseDetonation.GROUND_PROXIMITY);
    }

    /**
     * MCH {@code onUpdateAirburst}：沿弹道累计距离达到 {@code airburstDist + offset} 米时引爆。
     */
    protected void tickProgrammableAirburst() {
        if (rvpData == null || airburstTriggered) {
            return;
        }
        RVP_FuseData fuse = rvpData.getFuseData();
        if (!fuse.isProgrammableAirburst()) {
            return;
        }
        int measured = airburstDist;
        int min = fuse.getAirburstMeasureMin();
        int max = fuse.getAirburstMeasureMax();
        if (measured <= min || measured >= max) {
            return;
        }
        double targetDist = measured + fuse.getAirburstOffset();
        Vec3 segmentStart = programmableAirburstSegmentStart;
        Vec3 segmentEnd = programmableAirburstSegmentEnd;
        Vec3 motion = segmentEnd.subtract(segmentStart);
        double segLen = motion.length();
        if (segLen <= 0.0D) {
            return;
        }
        double newTravel = airburstTravelled + segLen;
        if (newTravel >= targetDist) {
            double remain = targetDist - airburstTravelled;
            double t = remain / segLen;
            Vec3 detonatePos = segmentStart.add(motion.scale(t));
            if (shouldSuppressAheadAirburstAt(detonatePos)) {
                RVP_ProjectileLifecycleDebug.noteEvent(this,
                        RVP_ProjectileLifecycleDebug.Event.AIRBURST_SUPPRESSED,
                        () -> "measured=" + measured + " targetDistance="
                                + RVP_ProjectileLifecycleDebug.decimal(targetDist)
                                + " position=" + RVP_ProjectileLifecycleDebug.formatVec(detonatePos));
                airburstTriggered = true;
                airburstTravelled = 0.0D;
                return;
            }
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.FUSE,
                    () -> "type=AIRBURST measured=" + measured + " targetDistance="
                            + RVP_ProjectileLifecycleDebug.decimal(targetDist)
                            + " position=" + RVP_ProjectileLifecycleDebug.formatVec(detonatePos));
            detonateFuseAt(detonatePos, FuseDetonation.AIRBURST);
            airburstTriggered = true;
            airburstTravelled = 0.0D;
        } else {
            airburstTravelled = newTravel;
        }
    }

    protected boolean shouldSuppressAheadAirburstAt(Vec3 detonatePos) {
        if (rvpData == null || !rvpData.getFuseData().isAheadEnabled()) {
            return false;
        }
        float minGroundClearance = rvpData.getFuseData().getAheadMinGroundClearance();
        if (minGroundClearance <= 0f) {
            return false;
        }
        int groundY = level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                Mth.floor(detonatePos.x), Mth.floor(detonatePos.z));
        return detonatePos.y - groundY < minGroundClearance;
    }

    protected void tickProximityFuse() {
        if (rvpData == null) {
            return;
        }
        // 干扰期间关闭近炸引信：导弹被诱饵欺骗（目标为干扰物或导引头失锁关闭期）时不引爆近炸，
        // 避免导弹追诱饵飞掠玩家附近时仍被近炸引爆命中玩家
        if (isJammedByDecoy()) {
            // 近炸被干扰抑制诊断（开关：/rvpdebug flags fuse）
            if (RVP_DebugFlags.FUSE.isEnabled() && updateCount % 20 == 0) {
                System.out.println("[RVP-DBG][FuseSuppress] seeker=" + getId()
                        + " jammed=true targetEntity=" + (targetEntity == null ? "null" : targetEntity.getClass().getSimpleName()));
            }
            return;
        }
        RVP_FuseData fuse = rvpData.getFuseData();
        int armTick = fuse.getProximityFuseTick();
        if (armTick >= 0 && updateCount <= armTick) {
            return;
        }
        float radius = rvpData.getProximityFuseDist();
        if (radius <= 0f) {
            return;
        }
        int fuseHeight = fuse.getProximityFuseHeight();
        // 反鱼雷近炸（2026-10-03）：仅鱼雷弹体可触发，且不受离地高度限制（水中/贴水底可触发）
        boolean antiTorpedo = fuse.isProximityFuseAntiTorpedo();
        // [RVP] ARM 不适用近地保护门：反辐射弹打的就是地面雷达车，而 proximity_fuse_height: 0
        // 只跳过向下数方块，onGround() 仍会直接判"过低"，导致停在地面的目标永远不吃近炸。
        boolean armIgnoresGround = rvpData.isAntiRadiationMissile();
        if (targetEntity != null && targetEntity.isAlive()
                && (antiTorpedo ? isTorpedoAmmoTarget(targetEntity)
                        : (armIgnoresGround || !isProximityFuseTargetTooLow(targetEntity, fuseHeight)
                            || isMissileOrRocketAmmoTarget(targetEntity)))
                && acceptsArmProximityTarget(targetEntity)
                && !isProximityDamageImmune(targetEntity)
                && !(targetEntity instanceof RVP_Decoy) // 干扰物不触发近炸
                && !isAmmoIgnoredByProximityFuse(targetEntity) // 机枪弹丸不触发近炸（精确按弹种过滤）
                && (!fuse.isProximityFuseRequireRadarLock() || isRadarIlluminatedTarget(targetEntity))
                && targetEntity.getBoundingBox().inflate(resolveProximityFuseRadius(targetEntity, radius)).contains(position())) {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.FUSE,
                    () -> "type=PROXIMITY_POST_MOTION source=locked_target radius="
                            + RVP_ProjectileLifecycleDebug.decimal(resolveProximityFuseRadius(targetEntity, radius))
                            + " target=" + RVP_ProjectileLifecycleDebug.formatEntity(targetEntity));
            detonateFuseAt(position(), FuseDetonation.PROXIMITY, targetEntity);
            return;
        }
        // 对标本体 AmmoEntity.tickHit：检测盒向后偏移，捕获刚飞过的目标
        Vec3 backward = getLookAngle().normalize().scale(-radius);
        AABB detectionBox = getBoundingBox().inflate(radius).move(backward);
        // [RVP] §48：巨型载具分节盲区补筛（同 findEntityOnPathForSegment）
        java.util.function.Predicate<Entity> proximityFilter = e -> canDamageEntity(e)
                && (antiTorpedo ? isTorpedoAmmoTarget(e)
                        : (armIgnoresGround || !isProximityFuseTargetTooLow(e, fuseHeight)
                            || isMissileOrRocketAmmoTarget(e)))
                && acceptsArmProximityTarget(e)
                && !isProximityDamageImmune(e)
                && !isAmmoIgnoredByProximityFuse(e) // 机枪弹丸不触发近炸（精确按弹种过滤）
                && (!fuse.isProximityFuseRequireRadarLock() || isRadarIlluminatedTarget(e));
        for (Entity entity : org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.mergeWithVehicleIndex(level(),
                detectionBox, level().getEntities(this, detectionBox, proximityFilter), proximityFilter)) {
            // 近炸(探测盒)起爆时的干扰状态诊断（开关：/rvpdebug flags fuse）
            if (RVP_DebugFlags.FUSE.isEnabled()) {
                System.out.println("[RVP-DBG][FuseDetonate] seeker=" + getId()
                        + " source=detection_box target=" + entity.getClass().getSimpleName()
                        + " jammed=" + isJammedByDecoy()
                        + " targetEntity=" + (targetEntity == null ? "null" : targetEntity.getClass().getSimpleName())
                        + " seekerShutOff=" + isSeekerShutOff());
            }
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.FUSE,
                    () -> "type=PROXIMITY_POST_MOTION source=detection_box radius="
                            + RVP_ProjectileLifecycleDebug.decimal(radius)
                            + " target=" + RVP_ProjectileLifecycleDebug.formatEntity(entity));
            detonateFuseAt(position(), FuseDetonation.PROXIMITY, entity);
            return;
        }
        // 对弹药目标的放大半径第二遍查询（2026-10-05 proximity_radius_ammo_factor）：
        // 第一遍严格保持旧版盒体与半径（载具触发行为逐位不变）；命中即引爆的探测盒无逐目标
        // 复检环节，若直接放大第一遍盒体会连带放大载具触发范围，故仅在倍率 >1 时追加一轮
        // "仅拦截类弹药"的放大盒查询（探测盒向后偏移同口径放大，保留捕获刚飞过目标的语义）
        float ammoFactor = rvpData.getFuseData().getProximityRadiusAmmoFactor();
        if (ammoFactor > 1f) {
            float ammoRadius = radius * ammoFactor;
            Vec3 ammoBackward = getLookAngle().normalize().scale(-ammoRadius);
            AABB ammoDetectionBox = getBoundingBox().inflate(ammoRadius).move(ammoBackward);
            java.util.function.Predicate<Entity> ammoProximityFilter =
                    proximityFilter.and(this::isProximityInterceptableAmmoTarget);
            for (Entity entity : org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.mergeWithVehicleIndex(level(),
                    ammoDetectionBox, level().getEntities(this, ammoDetectionBox, ammoProximityFilter), ammoProximityFilter)) {
                RVP_ProjectileLifecycleDebug.noteEvent(this,
                        RVP_ProjectileLifecycleDebug.Event.FUSE,
                        () -> "type=PROXIMITY_POST_MOTION source=detection_box_ammo radius="
                                + RVP_ProjectileLifecycleDebug.decimal(ammoRadius)
                                + " target=" + RVP_ProjectileLifecycleDebug.formatEntity(entity));
                detonateFuseAt(position(), FuseDetonation.PROXIMITY, entity);
                return;
            }
        }
    }

    /**
     * 攻顶引信：检测弹体正下方（世界系绝对 -Y 轴，不随弹体姿态变化）半锥角内的实体。
     * 探测到后触发引信（复用近炸全额伤害与 {@code on_fuse} 子母弹链路）；可配延时起爆。
     */
    protected void tickTopAttackFuse() {
        if (rvpData == null || level().isClientSide()) {
            return;
        }
        RVP_FuseData fuse = rvpData.getFuseData();
        // [RVP] 目的：noteTick 的实参字符串在**调用前**就求值（含 formatVec 的临时对象），
        // 而开关判断在 noteTick 内部——本行位于"每 tick × 每枚 RVP 弹体"的热路径上，
        // 开关关闭时也会白造一整串字符串与临时对象（2026-09-14 性能审查 §5.1）。
        // 故把开关判断提到求值之前：noteTick 在关闭时本就是 no-op（首行即 return），
        // 因此行为完全等价，仅省去无用的字符串构建。
        if (RVP_TopAttackDebug.isEnabled()) {
            RVP_TopAttackDebug.noteTick(this, "enter enabled=" + fuse.isTopAttackFuseEnabled()
                    + " dist=" + fuse.getTopAttackFuseDistance()
                    + " fov=" + fuse.getTopAttackFuseFov()
                    + " delay=" + fuse.getTopAttackFuseDelayTick()
                    + " arm=" + fuse.getTopAttackFuseArmTick()
                    + " triggerTick=" + topAttackTriggerTick
                    + " delta=" + RVP_ProjectileLifecycleDebug.formatVec(getDeltaMovement()));
        }
        if (!fuse.isTopAttackFuseEnabled()) {
            return;
        }
        // 被干扰期间攻顶引信不触发：导弹已被光电干扰，禁止智能引信追踪接管（含已接管取消）
        // 与攻顶探测/引爆，干扰结束后自动恢复。
        if (jammingStrength > 0.0) {
            if (smartFuseActive) {
                smartFuseActive = false;
                smartFuseTargetPos = null;
                smartFuseDetectEntity = null;
            }
            return;
        }
        int armTick = fuse.getTopAttackFuseArmTick();
        if (armTick > 0 && updateCount <= armTick) {
            return;
        }
        // 智能引信已接管制导：不再重复探测/重算目标点，由 tickSmartFuseGuidance 负责飞抵引爆
        if (smartFuseActive) {
            return;
        }
        // 已探测到目标：倒计时延时起爆（到点后无论目标是否仍在锥内都炸）
        if (topAttackTriggerTick >= 0) {
            if (updateCount - topAttackTriggerTick >= fuse.getTopAttackFuseDelayTick()) {
                RVP_TopAttackDebug.noteTick(this, "DETONATE delayed armedAt=" + topAttackTriggerTick
                        + " now=" + updateCount + " delay=" + fuse.getTopAttackFuseDelayTick());
                RVP_ProjectileLifecycleDebug.noteEvent(this,
                        RVP_ProjectileLifecycleDebug.Event.FUSE,
                        () -> "type=TOP_ATTACK source=delayed position="
                                + RVP_ProjectileLifecycleDebug.formatVec(position()));
                topAttackTriggerTick = -1;
                detonateFuseAt(position(), FuseDetonation.PROXIMITY, null);
            }
            return;
        }
        float distance = fuse.getTopAttackFuseDistance();
        float fov = fuse.getTopAttackFuseFov();
        if (distance <= 0f) {
            return;
        }
        Vec3 pos = position();
        // 粗筛：覆盖锥形可达范围（水平 ±distance，向下 distance）
        AABB detectionBox = getBoundingBox().expandTowards(0, -distance, 0).inflate(distance);
        double cosLimit = Math.cos(Math.toRadians(fov));
        Vec3 down = new Vec3(0, -1, 0);
        // [RVP] §48：巨型载具分节盲区补筛（同 findEntityOnPathForSegment）
        for (Entity entity : org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.mergeWithVehicleIndex(level(),
                detectionBox, level().getEntities(this, detectionBox, this::isTopAttackTarget),
                this::isTopAttackTarget)) {
            // 精筛：目标包围盒中心点须位于导弹正下方的锥形内
            // [RVP] §46：攻顶检测/智能引信记录点与瞄准点同源（最大 OBB 中心，非载具回退 AABB 中心）
            Vec3 offset = org.ywzj.rvp.util.RVP_AimPointResolver
                    .resolveLargestObbCenter(entity).subtract(pos);
            if (offset.y >= 0 || offset.lengthSqr() > (double) distance * distance) {
                continue;
            }
            if (offset.normalize().dot(down) < cosLimit) {
                continue;
            }
            RVP_TopAttackDebug.noteTick(this, "DETECT below_cone dist="
                    + RVP_ProjectileLifecycleDebug.decimal(offset.length())
                    + " fov=" + fov
                    + " target=" + RVP_ProjectileLifecycleDebug.formatEntity(entity)
                    + " entities=" + RVP_ProjectileLifecycleDebug.formatVec(pos));
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.FUSE,
                    () -> "type=TOP_ATTACK source=below_cone distance="
                            + RVP_ProjectileLifecycleDebug.decimal(offset.length())
                            + " target=" + RVP_ProjectileLifecycleDebug.formatEntity(entity));
            if (fuse.isTopAttackSmartEnabled()) {
                // 智能引信：不立即/延时引爆，记录检测点（目标最大 OBB 中心）与触发时刻导弹高度，
                // 目标点 = 检测点正上方 ±随机半径圆内、y = 触发高度；解除原制导后飞抵该点再引爆
                Vec3 detect = org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(entity);
                double radius = fuse.getTopAttackSmartTargetRadius();
                double angle = level().random.nextDouble() * 2.0 * Math.PI;
                double rad = level().random.nextDouble() * radius;
                smartFuseTargetPos = new Vec3(
                        detect.x + Math.cos(angle) * rad,
                        pos.y,
                        detect.z + Math.sin(angle) * rad);
                smartFuseDetectEntity = entity;
                smartFuseActive = true;
                targetEntity = null;
                targetPos = null;
                RVP_TopAttackDebug.noteTick(this, "SMART ARM detect="
                        + RVP_ProjectileLifecycleDebug.formatVec(detect)
                        + " triggerY=" + RVP_ProjectileLifecycleDebug.decimal(pos.y)
                        + " target=" + RVP_ProjectileLifecycleDebug.formatVec(smartFuseTargetPos));
                RVP_ProjectileLifecycleDebug.noteEvent(this,
                        RVP_ProjectileLifecycleDebug.Event.FUSE,
                        () -> "type=TOP_ATTACK_SMART source=below_cone target="
                                + RVP_ProjectileLifecycleDebug.formatVec(smartFuseTargetPos));
                return;
            }
            int delay = fuse.getTopAttackFuseDelayTick();
            if (delay <= 0) {
                RVP_TopAttackDebug.noteTick(this, "DETONATE immediate delay=" + delay);
                detonateFuseAt(position(), FuseDetonation.PROXIMITY, entity);
                return;
            }
            topAttackTriggerTick = updateCount;
            return;
        }
    }

    /**
     * 反鱼雷近炸的目标判定（2026-10-03）：仅 {@code rvp:torpedo} 武器弹体可触发。
     * 按 {@code weapon_kind} 精确判（与机枪弹过滤同款约束，禁止 instanceof 基类一刀切）。
     */
    private boolean isTorpedoAmmoTarget(Entity entity) {
        return entity instanceof RVP_BaseBullet rvpBullet
                && rvpBullet.rvpData != null
                && rvpBullet.rvpData.getWeaponKind() == RVP_EnumWeaponKind.TORPEDO;
    }

    /**
     * 近炸目标为导弹/火箭弹弹体（2026-10-05 用户需求）：近炸引信的高度下限保护
     * （{@link #isProximityFuseTargetTooLow}）对其不生效——拦截贴地掠飞来袭导弹/火箭弹时
     * 近炸照常触发，不会被"目标过低"保护门吞掉。
     */
    private boolean isMissileOrRocketAmmoTarget(Entity entity) {
        return entity instanceof RVP_BaseBullet rvpBullet
                && rvpBullet.rvpData != null
                && (rvpBullet.rvpData.getWeaponKind() == RVP_EnumWeaponKind.MISSILE
                || rvpBullet.rvpData.getWeaponKind() == RVP_EnumWeaponKind.ROCKET);
    }

    /**
     * 近炸拦截类弹药目标（2026-10-05 用户需求）：导弹/火箭/炸弹/鱼雷四类 RVP 弹药。
     * 用于 {@code fuse_data.proximity_radius_ammo_factor} 放大近炸触发半径——拦截来袭弹药时
     * 1/16 格的目标 AABB 使等效触发距离过小，需按倍率扩大几何窗口。
     * 按 {@code weapon_kind} 精确判（与机枪弹过滤同款约束，禁止 instanceof 基类一刀切）；
     * 机枪弹丸本就被 {@link #isAmmoIgnoredByProximityFuse} 排除在近炸候选之外，
     * 本体 AmmoEntity（MissileEntity 等）不在倍率适用范围（用户定版口径为 RVP 弹药四类）。
     */
    private boolean isProximityInterceptableAmmoTarget(Entity entity) {
        return entity instanceof RVP_BaseBullet rvpBullet
                && rvpBullet.rvpData != null
                && (rvpBullet.rvpData.getWeaponKind() == RVP_EnumWeaponKind.MISSILE
                || rvpBullet.rvpData.getWeaponKind() == RVP_EnumWeaponKind.ROCKET
                || rvpBullet.rvpData.getWeaponKind() == RVP_EnumWeaponKind.BOMB
                || rvpBullet.rvpData.getWeaponKind() == RVP_EnumWeaponKind.TORPEDO);
    }

    /**
     * 按目标解析近炸触发半径（三处近炸判定——锁定/探测盒/扫掠——的统一单点）：
     * 拦截类弹药目标（{@link #isProximityInterceptableAmmoTarget}）乘
     * {@code fuse_data.proximity_radius_ammo_factor}，其余目标（载具/生物）用原半径，
     * 载具触发行为与旧版逐位一致。倍率仅支持放大（getter 已钳 ≥1）。
     */
    private float resolveProximityFuseRadius(Entity target, float baseRadius) {
        if (rvpData == null || baseRadius <= 0f) {
            return baseRadius;
        }
        float factor = rvpData.getFuseData().getProximityRadiusAmmoFactor();
        if (factor <= 1f || !isProximityInterceptableAmmoTarget(target)) {
            return baseRadius;
        }
        return baseRadius * factor;
    }

    /** 扫掠/探测盒外层 cull 盒的预膨胀半径：倍率 >1 时按放大值构盒，保证弹药候选不被先剔除。 */
    private float resolveProximityFuseMaxRadius(float baseRadius) {
        if (rvpData == null || baseRadius <= 0f) {
            return baseRadius;
        }
        float factor = rvpData.getFuseData().getProximityRadiusAmmoFactor();
        return factor > 1f ? baseRadius * factor : baseRadius;
    }

    /** MCH proximity fuse skips targets on/near ground within {@link RVP_FuseData#getProximityFuseHeight()}. */
    protected boolean isProximityFuseTargetTooLow(Entity entity, int fuseHeight) {
        return RVP_GuidanceMath.isEntityNearGroundBlocks(entity, fuseHeight);
    }

    /** 目标已直击或已吃近炸全额伤害时，近炸不再对其触发/叠加（直击与近炸互斥）。 */
    private boolean isProximityDamageImmune(Entity entity) {
        Entity root = ywzj_rvp$resolveCollisionRoot(entity);
        if (root == null) {
            return false;
        }
        return directHitIds.contains(root.getId()) || proximityDamagedIds.contains(root.getId());
    }

    /**
     * 近炸引信忽略机枪弹丸（探测盒 / 扫掠 / 锁定三分支统一过滤）。
     * RVP 弹体同为一个基类，必须按 {@code weapon_kind} 精确判 MACHINEGUN，
     * 禁止 instanceof 基类一刀切（否则会误伤导弹/火箭/航弹，丢失"近炸拦截敌方弹药"能力）；
     * 本体侧 {@code BulletEntity} 为机炮弹专用类（本体导弹/火箭各有独立类），instanceof 精确。
     * 同时忽略已部署（待发）的 RVP 炸弹，避免停在方块/载具上的待发弹被近炸当作飞行弹药引爆。
     */
    protected boolean isAmmoIgnoredByProximityFuse(Entity entity) {
        if (entity instanceof RVP_BombEntity bomb && bomb.rvp$isDeployed()) {
            return true;
        }
        if (entity instanceof RVP_BaseBullet rvpBullet) {
            return rvpBullet.rvpData != null
                    && rvpBullet.rvpData.getWeaponKind() == RVP_EnumWeaponKind.MACHINEGUN;
        }
        return entity instanceof BulletEntity;
    }

    /**
     * 近炸目标是否为当前有效雷达锁定目标（{@code fuse_data.proximity_fuse_require_radar_lock}）。
     * 判定口径与 SARH 半主动照射源一致（{@code RVP_RuntimeSarhGuidanceSource.getManualIlluminatedTarget}）：
     * 发射武器站根的"手动雷达锁"（{@code RadarUnit.lockedEntity}，玩家锁定键写入）或"外置雷达锁"
     * （外置雷达控制器 / AI 炮手经 {@code RVP_WeaponLockStateTable} 写入）；雷达 TWS 自动跟踪与
     * 导引头自锁带来的目标不算数。目标与锁定实体均先取碰撞 root 再比较，兼容载具部件 PartEntity。
     * ECM 干扰期近炸已被 {@link #isJammedByDecoy()} 抑制关闭，此处无需重复判定。
     */
    private boolean isRadarIlluminatedTarget(Entity entity) {
        if (entity == null) {
            return false;
        }
        WeaponUnit unit = getShooterWeaponUnit();
        WeaponUnit root = unit == null ? null : unit.getRootParentWeaponUnit();
        if (root == null) {
            return false;
        }
        Entity rootTarget = ywzj_rvp$resolveCollisionRoot(entity);
        if (rootTarget == null) {
            return false;
        }
        // 来源 1：手动雷达锁（与 SARH 照射同源；getLockedRadarEntity 内部已过滤未锁定雷达）
        Entity radarLocked = RVP_RadarRoleHelper.getLockedRadarEntity(root);
        if (radarLocked != null && radarLocked.isAlive()
                && rootTarget == ywzj_rvp$resolveCollisionRoot(radarLocked)) {
            return true;
        }
        // 来源 2：外置雷达锁（外置雷达控制器 / AI 炮手写入）
        int extId = RVP_WeaponLockStateTable.getExternalRadarLockedEntityId(root);
        if (extId != Integer.MIN_VALUE) {
            // 调用统一目标查询，使外部雷达照射校验识别虚拟来袭弹。
            Entity ext = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.resolve(level(), extId);
            if (ext != null && ext.isAlive()
                    && rootTarget == ywzj_rvp$resolveCollisionRoot(ext)) {
                return true;
            }
        }
        return false;
    }

    /**
     * ARM 近炸可由活跃辐射源或已接管的末段导引头锁定的载具触发。
     * 辐射源包括：开机且雷达骨完好的常规雷达，或开启且至少有一个完好探测器的 APS。
     */
    private boolean acceptsArmProximityTarget(Entity entity) {
        if (!rvpData.isAntiRadiationMissile()) return true;
        if (!(entity instanceof AbstractVehicle vehicle) || vehicle.isDestroyed()
                || !org.ywzj.rvp.weapon.RVP_ArmIff.allowsTarget(this, vehicle)) return false;
        return hasActiveRadar(vehicle) || tracksSilentArmTarget(vehicle);
    }

    boolean tracksSilentArmTarget(Entity entity) {
        // 末段接管后只放宽当前锁定目标，附近其他静默车辆不能触发近炸。
        if (entity == null || entity != targetEntity || !guidancePhaseState.isTerminal()) return false;
        return switch (resolveEffectiveGuidanceType()) {
            case ARM, NONE, IOG, GPS -> false;
            case ARH, AIR -> isAutonomousSeekerOn();
            default -> true;
        };
    }

    private static boolean hasActiveRadar(Entity entity) {
        if (!(entity instanceof AbstractVehicle vehicle) || vehicle.isDestroyed()) {
            return false;
        }
        for (PartUnit<?> part : vehicle.getPartUnits()) {
            if (part instanceof RadarUnit radar && radar.isOn()
                    && org.ywzj.rvp.vehicle.RVP_BoneModuleStateTable.isModuleActive(
                            vehicle.getUUID(), radar.getId(), org.ywzj.rvp.vehicle.BoneModuleType.RADAR)) {
                return true;
            }
        }
        // 调用 APS 运行时辐射状态：APS 开启且存在完好探测器时，同样属于可被反辐射近炸命中的辐射源。
        return org.ywzj.rvp.vehicle.RVP_ApsRuntimeManager.hasEmittingAps(vehicle);
    }

    protected void tickSubmunition() {
        if (submunitionRunner == null) {
            return;
        }
        if (submunitionRunner.tickInFlight(this, submunitionGPSTarget)) {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.SUBMUNITION_TRIGGER,
                    () -> "trigger=IN_FLIGHT action=parent_discard");
            discard();
        }
    }

    /**
     * Hit-scan segment; matches {@link AmmoEntity#tickHit()} ({@code position} → {@code position + deltaMovement}).
     * {@link RVP_BulletEntity} overrides timing to run before integrating motion (like {@link org.ywzj.vehicle.entity.weapon.BulletEntity}).
     */
    protected Vec3 collisionSegmentOrigin() {
        return position();
    }

    protected final Vec3 collisionSegmentStart() {
        return collisionSweepStart == null ? collisionSegmentOrigin() : collisionSweepStart;
    }

    protected final Vec3 collisionSegmentEnd() {
        return collisionSweepStart == null ? collisionSegmentOrigin().add(getDeltaMovement()) : collisionSweepEnd;
    }

    /**
     * 自毁距离（2026-09-29 用户需求）：沿弹道累计飞行路程达到 {@code self_destruct_distance}
     * 即自毁——缺省口径：机枪/机炮（{@code MACHINEGUN}）默认 1024 米，其它类别默认不自毁，
     * 均可 JSON 覆盖（显式 0 = 关闭）。{@code self_destruct_explode=true} 在精确越界点按弹药
     * 引信语义引爆（{@code detonateFuseAt}，继承 ON_FUSE 子母弹等配置；无爆炸配置退化为
     * 消失），{@code false} 直接消失（discard）。距离口径与可编程空爆一致：每 Tick 累加
     * 命中扫掠运动段长，高速弹体按段插值到精确越界点。仅服务端执行。
     *
     * @return true = 本 Tick 弹体已自毁（调用方立即返回）
     */
    protected boolean tickSelfDestruct() {
        if (selfDestructTriggered || rvpData == null || !isAlive() || level().isClientSide()) {
            return false;
        }
        float configDistance = rvpData.getProjectileData()
                .resolveSelfDestructDistance(rvpData.getWeaponKind());
        if (configDistance <= 0f) {
            return false;
        }
        Vec3 segmentStart = programmableAirburstSegmentStart;
        Vec3 segmentEnd = programmableAirburstSegmentEnd;
        Vec3 motion = segmentEnd.subtract(segmentStart);
        double segLen = motion.length();
        if (segLen <= 0.0D) {
            return false;
        }
        double newTravel = selfDestructTravelled + segLen;
        if (newTravel < configDistance) {
            selfDestructTravelled = newTravel;
            return false;
        }
        selfDestructTriggered = true;
        // 沿线插值到精确越界点（高速弹体单 Tick 段长可达数十米，直接用端点会超程）
        double remain = configDistance - selfDestructTravelled;
        Vec3 selfDestructPos = remain <= 0 ? segmentEnd : segmentStart.add(motion.scale(remain / segLen));
        if (rvpData.getProjectileData().isSelfDestructExplode()) {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.FUSE,
                    () -> "type=SELF_DESTRUCT_EXPLODE distance="
                            + RVP_ProjectileLifecycleDebug.decimal(configDistance)
                            + " position=" + RVP_ProjectileLifecycleDebug.formatVec(selfDestructPos));
            detonateFuseAt(selfDestructPos, FuseDetonation.NORMAL);
        } else {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.LIFE_END,
                    () -> "type=SELF_DESTRUCT_DESPAWN distance="
                            + RVP_ProjectileLifecycleDebug.decimal(configDistance)
                            + " position=" + RVP_ProjectileLifecycleDebug.formatVec(selfDestructPos));
            discard();
        }
        return true;
    }

    /**
     * Same detection order as {@link AmmoEntity#tickHit()}: entity → proximity fuze → block.
     */
    @Override
    protected void tickHit() {
        performAmmoEntityTickHit(collisionSegmentStart(), collisionSegmentEnd());
    }

    protected void performAmmoEntityTickHit(Vec3 startVec, Vec3 endVec) {
        resetRicochetDisplacement();
        boolean client = level().isClientSide();
        double remainingTime = 1.0;
        try {
            for (int leg = 0; ; leg++) {
                // 跳弹后的方向不在原始扫掠段内，不能继续向边界外查询碰撞。
                if (leg > 0 && !client && enforceFlightArea(startVec, endVec)) return;
                collisionSweepStart = startVec;
                collisionSweepEnd = endVec;
                ricochetContact = null;
                if (!client) {
                    programmableAirburstSegmentStart = startVec;
                    programmableAirburstSegmentEnd = endVec;
                }
                Vec3 hit = client ? predictCollisionSegment(startVec, endVec, leg > 0)
                        : scanCollisionSegment(startVec, endVec, leg > 0);
                if (ricochetContact == null) {
                    if (leg > 0) {
                        // 移动只能到已检测的终点；命中后由碰撞结算决定弹体位置。
                        ricochetDisplacement = hit == null ? endVec.subtract(startVec) : Vec3.ZERO;
                        if (hit != null && isAlive()) {
                            if (client) {
                                ricochetDisplacement = hit.subtract(startVec);
                            } else {
                                programmableAirburstSegmentEnd = hit;
                                flightDistance += startVec.distanceTo(hit);
                            }
                        }
                    }
                    return;
                }

                Vec3 step = endVec.subtract(startVec);
                double fraction = Mth.clamp(ricochetContact.subtract(startVec).dot(step) / step.lengthSqr(), 0.0, 1.0);
                remainingTime *= 1.0 - fraction;
                flightDistance += step.length() * fraction;
                ricochetDisplacement = Vec3.ZERO;
                if (!client) {
                    // 引信先结算已走完的入射段，避免把装甲后的假直线计入程距。
                    programmableAirburstSegmentEnd = ricochetContact;
                    if (tickSelfDestruct()) {
                        programmableAirburstSegmentStart = programmableAirburstSegmentEnd;
                        return;
                    }
                    tickProgrammableAirburst();
                }
                if (!isAlive() || remainingTime <= 1.0e-6 || leg + 1 >= MAX_RICOCHETS_PER_TICK) {
                    // 已结算的入射段不得在运动后重复计入程距。
                    programmableAirburstSegmentStart = programmableAirburstSegmentEnd;
                    return;
                }
                startVec = position();
                endVec = startVec.add(getDeltaMovement().scale(remainingTime));
            }
        } finally {
            collisionSweepStart = null;
            collisionSweepEnd = null;
        }
    }

    /** 客户端仅预测碰撞位置和跳弹，不结算伤害。 */
    protected Vec3 predictCollisionSegment(Vec3 start, Vec3 end, boolean reflected) {
        return null;
    }

    protected final void resetRicochetDisplacement() {
        ricochetDisplacement = null;
    }

    /** 反弹的位移与瞬时速度分开，余刻比例不影响下一刻的速度积分。 */
    protected final Vec3 motionDisplacement(Vec3 velocity) {
        return ricochetDisplacement == null ? velocity : ricochetDisplacement;
    }

    /** 按实际允许的位移推进并累计路程，速度由各自弹道积分器负责。 */
    protected final void advanceProjectile(Vec3 velocity) {
        Vec3 displacement = motionDisplacement(velocity);
        setPos(position().add(displacement));
        flightDistance += displacement.length();
    }

    private Vec3 scanCollisionSegment(Vec3 startVec, Vec3 endVec, boolean reflected) {
        Vec3 step = endVec.subtract(startVec);
        if (step.lengthSqr() < 1.0E-12) {
            return null;
        }

        boolean entityCollisionSafetyActive = isEntityCollisionSafetyActive();
        BulletHitResult entityResult = entityCollisionSafetyActive ? null : findEntityOnPathForSegment(startVec, endVec, step);

        // 诱饵（干扰物）追踪期/干扰保持期不与载具或玩家本体碰撞：追诱饵沿玩家航线时跳过载具机体直击，
        // 也跳过骑乘在机体上、hitbox 可能探出机体的玩家本体直击，避免"干扰已脱锁仍被插死"
        boolean jamVehicleImmune = isJamVehicleCollisionImmune() && entityResult != null
                && (entityResult.getEntity() instanceof AbstractVehicle
                || entityResult.getEntity() instanceof ServerPlayer);
        BlockHitResult blockResult = reflected && !isBlockCollisionSafetyActive()
                ? clipBlockSegment(startVec, endVec) : null;
        boolean blockFirst = blockResult != null && blockResult.getType() != HitResult.Type.MISS
                && entityResult != null && startVec.distanceToSqr(blockResult.getLocation())
                < startVec.distanceToSqr(entityResult.getLocation());
        if (!blockFirst && !jamVehicleImmune && entityResult != null
                && entityResult.getEntity() != vehicle
                && (vehicle == null || !vehicle.getPassengers().contains(entityResult.getEntity()))
                && !piercedLivingIds.contains(entityResult.getEntity().getId())) {
            // 调用小口径声音服务：飞行段截止于实际实体命中点，不检查目标之后的延长路径。
            RVP_SmallCaliberSoundService.publishIncoming(this, startVec, entityResult.getLocation());
            handleEntityImpact(entityResult);
            return entityResult.getLocation();
        }

        if (!entityCollisionSafetyActive && getFlightTickCount() > 5 && entityResult == null) {
            if (tryAmmoProximityFuze(startVec, endVec)) {
                return position();
            }
        }

        if (!isBlockCollisionSafetyActive()) {
            if (blockResult == null) blockResult = clipBlockSegment(startVec, endVec);
            if (blockResult.getType() != HitResult.Type.MISS) {
                // 调用小口径声音服务：飞行段截止于首个方块命中点，不检查未穿透的墙后路径。
                RVP_SmallCaliberSoundService.publishIncoming(this, startVec, blockResult.getLocation());
                onAmmoBlockHit(blockResult);
                return blockResult.getLocation();
            }
        }
        // 调用小口径声音服务：本 Tick 没有碰撞时检查整段飞行路径。
        RVP_SmallCaliberSoundService.publishIncoming(this, startVec, endVec);
        return null;
    }

    protected boolean isEntityCollisionSafetyActive() {
        return getFlightTickCount() < resolveEntityCollisionSafeTick();
    }

    protected int resolveEntityCollisionSafeTick() {
        RVP_WeaponData config = resolveWeaponConfig();
        if (config != null && config.getFuseData().hasEntityCollisionSafeTickOverride()) {
            return config.getFuseData().getEntityCollisionSafeTick();
        }
        // Gunner 垂发载具：前 10 tick 跳过实体碰撞，避免导弹撞到自身载具
        if (getOwner() instanceof org.ywzj.rvp.entity.gunner.GunnerEntity && shooterVehicle != null
                && org.ywzj.rvp.entity.gunner.ai.GunnerBrain.hasLauncherDeployConfig(shooterVehicle)) {
            return Math.max(10, this instanceof RVP_BombEntity ? 20 : 3);
        }
        if (this instanceof RVP_MissileEntity) {
            return 3;
        }
        if (this instanceof RVP_BombEntity) {
            return 20;
        }
        return 0;
    }

    /** 方块碰撞安全期：生效 tick 内跳过方块碰撞检测。 */
    protected boolean isBlockCollisionSafetyActive() {
        return getFlightTickCount() < resolveBlockCollisionSafeTick();
    }

    protected int resolveBlockCollisionSafeTick() {
        // 武器级配置优先：炮火支援地射弹体离开发射点需要穿过山体/地形（2026-11-10）。
        if (rvpData != null) {
            int configured = rvpData.getProjectileData().getBlockCollisionSafeTick();
            if (configured > 0) {
                return configured;
            }
        }
        // Gunner 垂发载具：前 10 tick 跳过方块碰撞，防止导弹刚发射就撞到地面/载具
        if (getOwner() instanceof org.ywzj.rvp.entity.gunner.GunnerEntity && shooterVehicle != null
                && org.ywzj.rvp.entity.gunner.ai.GunnerBrain.hasLauncherDeployConfig(shooterVehicle)) {
            return 10;
        }
        return 0;
    }

    /**
     * {@link EntityUtil#findEntityOnPath} expands AABB with {@link #getDeltaMovement()}; use this tick's travel vector.
     */
    @Nullable
    protected BulletHitResult findEntityOnPathForSegment(Vec3 startVec, Vec3 endVec, Vec3 step) {
        Vec3 saved = getDeltaMovement();
        setDeltaMovement(step);
        try {
            Entity owner = getOwner();
            // [RVP] §48（2026-10-01）：原版 getEntities 的实体分节存储是单分节注册（按
            // blockPosition）+ 查询盒 ±2 分节粗筛——AABB 横跨几十个分节的巨型载具（船），
            // 其船体远离注册分节的部分对段盒查询确定性不可见 → 无候选 → 导弹/机炮弹过穿。
            // 用载具注册表按包围盒补筛合并（粗筛标准与原版一致：makeBoundingBox 包络相交）。
            AABB queryBox = getBoundingBox().expandTowards(step).inflate(1.0);
            // 2026-10-08 直击拦截：Entity.isPickable() 基类恒 false 且 AmmoEntity 全系未覆写——
            // RVP 弹药此前被本过滤器整类剔除，弹间直击命中从不执行（collision_box_size 只兑现了近炸 +0.32m）。
            // 放开敌对弹药进入直击候选（仅服务端权威判定；近炸链不加，防双份误触）。
            java.util.function.Predicate<Entity> candidateFilter =
                    entity -> entity != null && !entity.isSpectator()
                            && (entity.isPickable() || isInterceptableEnemyAmmo(entity));
            List<Entity> entities = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.mergeWithVehicleIndex(
                    level(), queryBox,
                    level().getEntities(this, queryBox, candidateFilter),
                    candidateFilter
            );
            BulletHitResult closestResult = null;
            double closestDistance = Double.MAX_VALUE;
            for (Entity entity : entities) {
                if (entity == owner || !canDamageEntity(entity)) {
                    continue;
                }
                BulletHitResult rawResult = EntityUtil.getHitResult(this, entity, startVec, endVec);
                if (rawResult == null) {
                    continue;
                }
                BulletHitResult normalizedResult = ywzj_rvp$normalizeBulletHitResult(entity, rawResult);
                if (normalizedResult == null) {
                    continue;
                }
                if (normalizedResult.getEntity() instanceof AbstractVehicle targetVehicle) {
                    var nonPhysicsHit = RVP_PhysicsOnlyCollisionHelper.closestNonPhysicsOnlyHit(targetVehicle, startVec, endVec);
                    if (nonPhysicsHit == null) {
                        continue;
                    }
                    normalizedResult = new VehicleObbHitResult(targetVehicle, nonPhysicsHit, normalizedResult.isHeadshot());
                }
                double hitDistance = startVec.distanceToSqr(normalizedResult.getLocation());
                if (hitDistance < closestDistance) {
                    closestDistance = hitDistance;
                    closestResult = normalizedResult;
                }
            }
            return closestResult;
        } finally {
            setDeltaMovement(saved);
        }
    }

    /** {@link AmmoEntity#tickHit()} proximity branch; explosion uses {@link #resolveImpactDetonation}.
     * 干扰期间关闭该 swept 近炸：与 {@link #tickProximityFuse} 一致，导弹被诱饵欺骗/干扰保持期
     * 不因探测盒扫到玩家机体而引爆（追 7 格内诱饵贴脸时直击免疫拦不住探测盒近炸）。 */
    protected boolean tryAmmoProximityFuze(Vec3 startVec, Vec3 endVec) {
        if (isJammedByDecoy()) {
            return false;
        }
        if (rvpData == null) {
            return false;
        }
        float radius = rvpData.getProximityFuseDist();
        if (radius <= 0f && explosion != null && explosion.proximityFuze && explosion.proximityRadius > 0f) {
            radius = explosion.proximityRadius;
        }
        if (radius <= 0f) {
            return false;
        }
        int fuseHeight = rvpData.getFuseData().getProximityFuseHeight();
        Entity target = findProximityTargetOnSegment(startVec, endVec, radius, fuseHeight);
        if (target == null) {
            return false;
        }
        // 诊断日志记录命中目标的实际判定半径（拦截类弹药目标已按倍率放大）
        float resolvedRadius = resolveProximityFuseRadius(target, radius);
        RVP_ProjectileLifecycleDebug.noteEvent(this,
                RVP_ProjectileLifecycleDebug.Event.FUSE,
                () -> "type=PROXIMITY_SWEPT radius="
                        + RVP_ProjectileLifecycleDebug.decimal(resolvedRadius)
                        + " target=" + RVP_ProjectileLifecycleDebug.formatEntity(target)
                        + " segment=" + RVP_ProjectileLifecycleDebug.formatVec(startVec)
                        + "->" + RVP_ProjectileLifecycleDebug.formatVec(endVec));
        detonateFuseAt(position(), FuseDetonation.PROXIMITY, target);
        return true;
    }

    @Nullable
    protected Entity findProximityTargetOnSegment(Vec3 startVec, Vec3 endVec, float radius, int fuseHeight) {
        Vec3 step = endVec.subtract(startVec);
        if (step.lengthSqr() < 1.0E-12 || radius <= 0f) {
            return null;
        }
        // 外层 cull 盒按放大半径预膨胀（倍率 ≤1 时与原值一致），保证弹药候选不被先剔除；
        // 逐目标判定在循环内按 resolveProximityFuseRadius 精确解析，载具候选多进循环也会被
        // 原半径检查挡住，触发结果与旧版一致
        AABB detectionBox = getBoundingBox().expandTowards(step).inflate(resolveProximityFuseMaxRadius(radius));
        // [RVP] §48：巨型载具分节盲区补筛（同 findEntityOnPathForSegment）
        // 反鱼雷近炸：仅鱼雷弹体可触发且不受离地高度限制（开关取 fuse_data 同名参数）
        boolean antiTorpedo = rvpData != null && rvpData.getFuseData().isProximityFuseAntiTorpedo();
        // 同 tickProximityFuse：ARM 打地面雷达，不能套近地保护门（onGround 判定无法用 height=0 关闭）
        boolean armIgnoresGround = rvpData != null && rvpData.isAntiRadiationMissile();
        java.util.function.Predicate<Entity> proximityFilter = entity -> canDamageEntity(entity)
                && (antiTorpedo ? isTorpedoAmmoTarget(entity)
                        : (armIgnoresGround || !isProximityFuseTargetTooLow(entity, fuseHeight)
                            || isMissileOrRocketAmmoTarget(entity)))
                && acceptsArmProximityTarget(entity)
                && !isProximityDamageImmune(entity)
                && !isAmmoIgnoredByProximityFuse(entity) // 机枪弹丸不触发近炸（精确按弹种过滤）
                && (!rvpData.getFuseData().isProximityFuseRequireRadarLock()
                    || isRadarIlluminatedTarget(entity));
        List<Entity> nearbyEntities = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.mergeWithVehicleIndex(level(),
                detectionBox, level().getEntities(this, detectionBox, proximityFilter), proximityFilter);
        Entity closest = null;
        double closestDistance = Double.MAX_VALUE;
        for (Entity entity : nearbyEntities) {
            AABB inflated = entity.getBoundingBox().inflate(resolveProximityFuseRadius(entity, radius));
            Vec3 hitPoint = null;
            if (inflated.contains(startVec)) {
                hitPoint = startVec;
            } else if (inflated.contains(endVec)) {
                hitPoint = endVec;
            } else {
                Optional<Vec3> clip = inflated.clip(startVec, endVec);
                if (clip.isPresent()) {
                    hitPoint = clip.get();
                }
            }
            if (hitPoint == null) {
                continue;
            }
            double hitDistance = startVec.distanceToSqr(hitPoint);
            if (hitDistance < closestDistance) {
                closestDistance = hitDistance;
                closest = entity;
            }
        }
        return closest;
    }

    protected void onAmmoBlockHit(BlockHitResult result) {
        if (handleBlockImpact(result)) {
            return;
        }
    }

    protected boolean handleBlockImpact(BlockHitResult firstHit) {
        Vec3 segmentEnd = collisionSegmentEnd();
        BlockHitResult result = firstHit;
        int guard = 0;
        // [RVP] 穿墙循环边界（2026-10-25 修复"配 1 格穿多格"）：
        // ① pass-through 块（玻璃/树叶等不耗配额）累计推进不得超过本 tick 剩余飞行距离的
        //    1.5 倍——超限判定为穿出 segment 末端异常，回正常撞击；
        // ② 配额耗尽（wallPenetrationLeft==0）再遇实体墙时，弹丸位置必须回到入射点再撞击，
        //    禁止带着"已 setPos 到墙背面 0.35 格"的残留位移结算——那会表现为穿到墙后瞬移爆。
        Vec3 passThroughAnchor = firstHit.getLocation();
        double maxPassThroughDist = firstHit.getLocation().distanceTo(segmentEnd) * 1.5 + 2.0;
        while (result.getType() != HitResult.Type.MISS && guard++ < 32) {
            lastBlockHit = result;
            BlockHitResult debugHit = result;
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.BLOCK_HIT,
                    () -> "block=" + debugHit.getBlockPos()
                            + " face=" + debugHit.getDirection()
                            + " position=" + RVP_ProjectileLifecycleDebug.formatVec(debugHit.getLocation())
                            + " remainingWallPenetration=" + wallPenetrationLeft);
            spawnAmmoBlockImpactEffects(result);
            Vec3 hit = result.getLocation();
            if (tryBounceFromBlockHit(result)) {
                return true;
            }
            BlockPos blockPos = result.getBlockPos();
            BlockState blockState = level().getBlockState(blockPos);
            if (RVP_WallPenetrationUtil.isPassThroughBlock(blockState)) {
                Vec3 pastPos = RVP_WallPenetrationUtil.positionPastBlockFace(hit, getDeltaMovement(), result);
                // pass-through 无限推进护栏（B）：累计越过本 tick 段末端 1.5 倍即回正常撞击。
                if (passThroughAnchor.distanceTo(pastPos) > maxPassThroughDist) {
                    setPos(hit);
                    break;
                }
                setPos(pastPos);
                BlockHitResult next = clipBlockSegment(position(), segmentEnd);
                if (next.getType() == HitResult.Type.MISS) {
                    // segment 内已无碰撞：pass-through 属正常穿出障碍，保持原语义——
                    // 弹丸以推进后位置存活，下一 tick 继续飞行。
                    // 调用小口径声音服务：透明方块穿出后仍要检查本段剩余飞行路径。
                    RVP_SmallCaliberSoundService.publishIncoming(this, position(), segmentEnd);
                    return false;
                }
                // 调用小口径声音服务：继续检查透明方块与下一个接触面之间的实际路径。
                RVP_SmallCaliberSoundService.publishIncoming(this, position(), next.getLocation());
                result = next;
                continue;
            }
            if (wallPenetrationLeft > 0) {
                if (RVP_WallPenetrationUtil.isImpenetrable(blockState, level(), blockPos)) {
                    break;
                }
                if (!RVP_WallPenetrationUtil.destroyForPenetration(level(), blockPos, blockState, getOwner())) {
                    break;
                }
                wallPenetrationLeft--;
                applyPenetrationSpeedDecay();
                penetrationEventCount++;
                // [RVP] 穿透瞬间的可触发时机（PELE 等，2026-10-03）：按 trySubmunitionTrigger 返回值
                // （= parent_action 决定"是否立刻丢弃母弹"）分派——continue ⇒ false ⇒ 母弹穿墙后继续飞；
                // discard_* ⇒ true ⇒ 丢弃。与下方 on_block_hit 的无条件 discard 不同（撞击必然终结弹体）。
                if (trySubmunitionTrigger(RVP_EnumSubmunitionTrigger.ON_PENETRATE, hit, null)) {
                    compensatePenetrateImpactTrail(RVP_WallPenetrationUtil.positionPastBlockFace(hit, getDeltaMovement(), result));
                    discard();
                    return true;
                }
                BlockPos penetratedPos = blockPos;
                RVP_ProjectileLifecycleDebug.noteEvent(this,
                        RVP_ProjectileLifecycleDebug.Event.WALL_PENETRATION,
                        () -> "block=" + penetratedPos
                                + " remaining=" + wallPenetrationLeft
                                + " penetrationEvents=" + penetrationEventCount
                                + " velocity=" + RVP_ProjectileLifecycleDebug.formatVec(getDeltaMovement()));
                setPos(RVP_WallPenetrationUtil.positionPastBlockFace(hit, getDeltaMovement(), result));
                BlockHitResult next = clipBlockSegment(position(), segmentEnd);
                if (next.getType() == HitResult.Type.MISS) {
                    // [RVP] 配额已耗尽且 segment 内再无碰撞（2026-10-25 修复"越墙瞬移空爆"）：
                    // 弹丸已被 setPos 瞬移到墙背面，若就此存活会带着穿墙状态继续飞——下一 tick
                    // 的 clip 看不到身后的墙，最终在墙后数格空中引爆（第二三层墙完好）。
                    // 回到本次入射面走正常撞击，爆炸贴墙而非穿出。
                    if (wallPenetrationLeft <= 0) {
                        setPos(hit);
                        break;
                    }
                    // 调用小口径声音服务：穿墙后弹体继续存活时检查剩余飞行段。
                    RVP_SmallCaliberSoundService.publishIncoming(this, position(), segmentEnd);
                    return false;
                }
                // 调用小口径声音服务：检查穿墙出口到下一个接触面的路径。
                RVP_SmallCaliberSoundService.publishIncoming(this, position(), next.getLocation());
                result = next;
                continue;
            }
            // [RVP] 配额耗尽（A）：弹丸位置可能已被上一轮 setPos 推到墙背面/更深处，
            // 必须先回到本次入射点再走正常撞击，杜绝"穿到墙后瞬移爆"。
            setPos(hit);
            break;
        }
        Vec3 hit = result.getLocation();
        Vec3 blockFaceNormal = Vec3.atLowerCornerOf(result.getDirection().getNormal());
        rememberImpactIncidence(getDeltaMovement(), blockFaceNormal);
        if (dispenserOnlyImpact()) {
            applyDispenserAt(hit, result);
            compensateImpactTrail(hit);
            discard();
            return true;
        }
        // [RVP] 方块命中的子母弹释放锚点沿面法线外移 5cm（2026-10-31）：串联破甲撞墙时二级战斗部
        // 同样要释放并起爆。clip 命中点正好压在方块表面的浮点边界上，子体若原地出生，其首 tick 的
        // 弹道线段起点会落在方块内部而被 clip 判定为 MISS，表现为"二级战斗部钻进墙里不响"。
        // 锚点外移后子体稳定落在墙面外侧，下一 tick 正面撞墙引爆；对 spawn_forward_offset > 0
        // 的前推类释放（PELE 破片）只相当于前推距离少 5cm，不影响穿透语义。
        Vec3 blockReleaseAnchor = hit.add(blockFaceNormal.scale(0.05D));
        if (trySubmunitionTrigger(RVP_EnumSubmunitionTrigger.ON_BLOCK_HIT, hit, blockReleaseAnchor)
                || trySubmunitionTrigger(RVP_EnumSubmunitionTrigger.ON_IMPACT, hit, blockReleaseAnchor)) {
            compensateImpactTrail(hit);
            discard();
            return true;
        }
        resolveImpactDetonation(hit, result, true);
        compensateImpactTrail(hit);
        discard();
        return true;
    }

    protected BlockHitResult clipBlockSegment(Vec3 from, Vec3 to) {
        return level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
    }

    private void handleEntityImpact(BulletHitResult result) {
        Entity entity = result.getEntity();
        RVP_ProjectileLifecycleDebug.noteEvent(this,
                RVP_ProjectileLifecycleDebug.Event.ENTITY_HIT,
                () -> "target=" + RVP_ProjectileLifecycleDebug.formatEntity(entity)
                        + " position=" + RVP_ProjectileLifecycleDebug.formatVec(result.getLocation())
                        + " headshot=" + result.isHeadshot()
                        + " remainingLivingPenetration=" + livingPenetrationLeft);
        if (entity instanceof AbstractVehicle targetVehicle
                && ywzj_rvp$isOnlyPhysicsOnlyVehicleHit(targetVehicle, collisionSegmentStart(), collisionSegmentEnd())) {
            setPos(RVP_WallPenetrationUtil.positionPastEntityHit(result.getLocation(), getDeltaMovement()));
            return;
        }
        // 弹间直击拦截（2026-10-08，collision_box_size 配套结算）：命中敌对弹药即以其自身
        // 引信语义（detonateFuseAt，继承 ON_FUSE 子母弹等配置；无爆炸配置退化为消失）就地引爆，
        // 拦截弹同 tick 消耗（一发拦一枚）；跳过常规伤害/穿透/跳弹——弹药无血量，hurt 无意义。
        if ((entity instanceof RVP_BaseBullet || RVP_BaseAmmoCompat.isOrdnance(entity)
                && RVP_DeployableCiws.isCiwsRound(this)) && isInterceptableEnemyAmmo(entity)) {
            if (entity instanceof RVP_BaseBullet targetBullet) {
                targetBullet.detonateFuseAt(targetBullet.position(), FuseDetonation.NORMAL);
            } else {
                // 本体导弹、火箭和航弹没有 RVP 引信，沿用本项目近炸拦截的本体弹药处理。
                entity.discard();
            }
            this.discard();
            // 调用饰品烟花管理器：防空弹直击成功拦截敌方弹药，为发射载具广播一枚小烟花。
            RVP_OrnamentFireworkManager.trigger(getShooterVehicle());
            return;
        }
        Vec3 velocity = getDeltaMovement();
        // 命中载具/实体：溅射火星（方向 = 命中方向的反方向）。放在弹间拦截之后——
        // 拦截是弹打弹，不应产生载具命中火花。
        if (level() instanceof ServerLevel serverLevel) {
            spawnImpactSparks(serverLevel, result.getLocation(), velocity.scale(-1.0D));
        }
        // 调用本体碰撞根解析方法，把 PartEntity 命中统一归并到固定翼/旋翼载具后再做空中目标判定。
        Entity impactTarget = ywzj_rvp$resolveCollisionRoot(entity);
        Vec3 normal = entityImpactNormal(result, velocity);
        // 调用 RVP 命中火花出口：在跳弹返回及伤害结算前广播一次真实接触，未造成伤害也可擦出火星。
        org.ywzj.rvp.weapon.impact.RVP_VehicleImpactSparks.publish(
                level(), impactTarget, resolveWeaponConfig(), result.getLocation(), normal, velocity);
        // [RVP] 入射角记录前置 + 载具上界钳制（2026-10-21，替代已撤销的 ERA 全局上界）：
        // 上界取被命中根载具的 rvp_max_incidence_angle（未配置=90 不钳）+ 命中骨的
        // hitbox_max_incidence_angle（骨级，如首上/首上爆反 20 度）取二者更小值，记录点即钳制，
        // 直击角度衰减/跳弹门槛/爆炸引信衰减/调试包统一消费钳后角度；跳弹判定同样受上界约束。
        float impactAngleCap = Math.min(ywzj_rvp$vehicleImpactAngleCap(impactTarget),
                ywzj_rvp$hitBoneImpactAngleCap(impactTarget));
        rememberImpactIncidence(velocity, normal, impactAngleCap);
        boolean ignoresIncidence = isObbTopImpactIgnoringIncidence(result);
        if (!ignoresIncidence && tryBounceFromEntityHit(result, impactAngleCap, normal)) {
            return;
        }
        if (impactTarget instanceof AbstractVehicle vehicle && explosion != null && explosion.explode
                && RVP_VehicleHitboxFactorManager.INSTANCE.needsExplosionHitbox(vehicle)) {
            // 弱点倍率与部件虚拟血量共用同一条碰撞射线，即使直击伤害为零也记录实际命中的骨。
            var selected = org.ywzj.rvp.util.RVP_NamedVehicleObbs.raycast(
                    org.ywzj.rvp.util.RVP_NamedVehicleObbs.collect(vehicle), collisionSegmentStart(), collisionSegmentEnd());
            directExplosionHitbox = selected == null ? null
                    : new org.ywzj.rvp.weapon.damage.RVP_ExplosionHitboxContext.Impact(
                            vehicle.getUUID(), selected.box().key(), level().getGameTime());
        } else directExplosionHitbox = null;
        boolean hbmFuseTriggered = RVP_RadarContactHelper.triggerHbmMissileFuze(entity, result.getLocation());
        if (!hbmFuseTriggered) {
            applyEntityHitDamage(entity, result, ignoresIncidence);
        }
        if (entity instanceof LivingEntity && livingPenetrationLeft > 0) {
            livingPenetrationLeft--;
            piercedLivingIds.add(entity.getId());
            applyPenetrationSpeedDecay();
            penetrationEventCount++;
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.LIVING_PENETRATION,
                    () -> "target=" + RVP_ProjectileLifecycleDebug.formatEntity(entity)
                            + " remaining=" + livingPenetrationLeft
                            + " penetrationEvents=" + penetrationEventCount
                            + " velocity=" + RVP_ProjectileLifecycleDebug.formatVec(getDeltaMovement()));
            setPos(RVP_WallPenetrationUtil.positionPastEntityHit(result.getLocation(), getDeltaMovement()));
            return;
        }
        Vec3 hitPos = result.getLocation();
        if (trySubmunitionTrigger(RVP_EnumSubmunitionTrigger.ON_ENTITY_HIT, hitPos, hitPos)
                || trySubmunitionTrigger(RVP_EnumSubmunitionTrigger.ON_IMPACT, hitPos, hitPos)) {
            compensateImpactTrail(hitPos);
            discard();
            return;
        }
        // 读取爆炸调用前的权威运动速度，确保碎片继承的是爆炸时刻而非更早采样的速度。
        Vec3 impactVelocity = getDeltaMovement();
        resolveImpactDetonation(hitPos, null, false, hbmFuseTriggered ? entity : null,
                impactTarget, impactVelocity);
        if (explosion != null && explosion.explode) {
            compensateImpactTrail(hitPos);
            discard();
            return;
        }
        compensateImpactTrail(hitPos);
        discard();
    }

    protected void applyEntityHitDamage(Entity entity, BulletHitResult result, boolean ignoresIncidence) {
        Entity hitRoot = ywzj_rvp$resolveCollisionRoot(entity);
        if (hitRoot != null) {
            if (proximityDamagedIds.contains(hitRoot.getId())) {
                // 该目标已吃近炸全额伤害：直击不再叠加（互斥）
                return;
            }
            directHitIds.add(hitRoot.getId());
        }
        Entity owner = getOwner();
        boolean headshot = result.isHeadshot();
        // 命中箱结算前置（2026-09-20 ERA 入射角上界需要 hitboxRes 先行）：resolveHitboxDamage
        // 无累积副作用（sanitizeModuleState 幂等家务），上移安全
        float hitboxMult = 1f;
        RVP_VehicleHitboxFactorManager.HitboxDamageResult hitboxRes = null;
        if (entity instanceof AbstractVehicle targetVehicle) {
            hitboxRes = RVP_VehicleHitboxFactorManager.INSTANCE.resolveHitboxDamage(
                    targetVehicle, collisionSegmentStart(), collisionSegmentEnd());
            hitboxMult = hitboxRes.factor();
        }
        // 入射角已在记录点被命中载具的 rvp_max_incidence_angle 钳制（2026-10-21，替代已撤销
        // 的 ERA 全局上界 eraMaxIncidenceAngle），此处直接取记录角度做角度衰减。
        float effectiveIncidence = lastImpactIncidenceAngleDeg;
        // 直击距离衰减按真实命中点采样，不把碰撞段剩余的计划位移算成已飞距离。
        float directHitDistanceM = directHitDecayDistanceM(result.getLocation());
        float distanceMult = distanceDecayFactor(directHitDistanceM);
        // 角度减伤只对载具生效（2026-10-27 用户定版）：生物/玩家没有"跳弹角"语义——
        // 0.6 格宽的生物不该因为擦边吃掉 90% 伤害（其法线取自 AABB 最近面，斜射时角度虚高）。
        // 载具 AbstractVehicle 不是 LivingEntity，仍按入射角衰减并受上界钳制；玩家是 LivingEntity，
        // 与生物一并豁免。
        float incidenceMult = ignoresIncidence || entity instanceof LivingEntity ? 1f : incidenceDecayFactor(effectiveIncidence);
        float penetrationMult = penetrationDamageFactor();
        RVP_WeaponData config = resolveWeaponConfig();
        float vehicleMult = config != null ? config.getDirectDamageFactor().getFactor(entity) : 1f;
        float preHitboxMult = distanceMult * incidenceMult * penetrationMult * vehicleMult;
        float totalMult = preHitboxMult * hitboxMult;
        float base = headshot ? damage * headShot : damage;
        float preHitboxDamage = base * preHitboxMult;
        // 装甲层（armor_min_damage / armor_max_damage）：仅对载具目标生效，preHitboxDamage 尚未乘
        // 命中箱系数，由 applyArmor 按 MCH 不对称顺序统一施加（减伤先乘→扣装甲→保底 0.1→增伤后乘→
        // armor_max 封最终）；未配置装甲时等价于 preHitboxDamage * hitboxMult，行为与改动前一致。
        // 爆炸伤害不经此路径（triggerExplosion 走本体 VehicleExplosion），天然绕过装甲。
        float finalDamage = entity instanceof AbstractVehicle armoredTarget
                ? RVP_VehicleHurtScalingHandler.applyArmor(armoredTarget, preHitboxDamage, hitboxMult)
                : preHitboxDamage * hitboxMult;
        float resolvedHitboxMult = hitboxMult;
        RVP_ProjectileLifecycleDebug.noteEvent(this,
                RVP_ProjectileLifecycleDebug.Event.DIRECT_DAMAGE,
                () -> "target=" + RVP_ProjectileLifecycleDebug.formatEntity(entity)
                        + " headshot=" + headshot
                        + " base=" + RVP_ProjectileLifecycleDebug.decimal(base)
                        + " final=" + RVP_ProjectileLifecycleDebug.decimal(finalDamage)
                        + " distanceMult=" + RVP_ProjectileLifecycleDebug.decimal(distanceMult)
                        + " incidenceMult=" + RVP_ProjectileLifecycleDebug.decimal(incidenceMult)
                        + " penetrationMult=" + RVP_ProjectileLifecycleDebug.decimal(penetrationMult)
                        + " vehicleMult=" + RVP_ProjectileLifecycleDebug.decimal(vehicleMult)
                        + " hitboxMult=" + RVP_ProjectileLifecycleDebug.decimal(resolvedHitboxMult));
        if (entity instanceof AbstractVehicle && level() instanceof ServerLevel serverLevel) {
            RVP_BulletHitDebugNetworking.notifyVehicleHit(
                    serverLevel,
                    result.getLocation(),
                    lastImpactIncidenceAngleDeg,
                    directHitDistanceM,
                    totalMult,
                    distanceMult,
                    incidenceMult,
                    penetrationMult,
                    vehicleMult,
                    hitboxMult,
                    hitboxRes == null ? null : hitboxRes.hitBoneName());
        }
        DamageSource source = AllDamageTypes.Sources.bullet(level().registryAccess(), this, owner, result.getLocation());
        float hurtAmount = finalDamage;
        // [RVP] 2026-10-22：命中面板改用「实测血量差」——finalDamage 只是估算，残血封顶、
        // 装甲保底、命中箱重放都会让真实掉血偏离它，面板百分比必须与血条一致。
        float healthBeforeHit = Float.NaN;
        if (entity instanceof AbstractVehicle healthProbe) {
            healthBeforeHit = healthProbe.getHealth();
        }
        if (entity instanceof AbstractVehicle targetVehicleForHurt) {
            // 弹体已自行结算命中箱系数（pushSkip 跳过全局缩放），但 hurt 仍会走本体
            // DamageSystem.hurt 的核心距离衰减；按 core_distance_scale_multiplier 预补偿，
            // 使衰减后恰好等于期望伤害（0 = 命中点无关伤害，1 = 本体原值）。
            hurtAmount = RVP_VehicleHurtScalingHandler.compensateCoreDistanceFalloff(
                    targetVehicleForHurt,
                    finalDamage,
                    RVP_VehicleHurtScalingHandler.resolveBaseFalloffScale(targetVehicleForHurt, this));
            RVP_VehicleHurtScalingHandler.pushSkip(targetVehicleForHurt);
            // 标记 RVP 弹体伤害结算窗口：本体 DamageSystem.hurt 会 post HitVehicleEvent，
            // RVP_HitVehicleListener 在窗口内跳过，避免与下方的 RVP 命中包发送重复。
            RVP_HitVehicleListener.enterRvpDamage();
            try {
                EntityUtil.hurt(source, entity, hurtAmount);
            } finally {
                RVP_HitVehicleListener.exitRvpDamage();
                RVP_VehicleHurtScalingHandler.popSkip(targetVehicleForHurt);
            }
        } else if (entity instanceof LivingEntity living) {
            // 本体通用入口忽略 hurt 返回值。直击生物要按实际结算结果决定是否回报命中。
            hurtLivingTarget(source, living, hurtAmount);
        } else {
            EntityUtil.hurt(source, entity, hurtAmount);
        }
        if (config != null && !level().isClientSide()) {
            var incendiary = config.getCollisionData().getIncendiaryData();
            if (incendiary != null) {
                if (entity instanceof AbstractVehicle vehicle) {
                    // 比较扣血后的血量，避免大血量载具上浮点差值把 0.1 点擦伤算成有效直伤。
                    if (vehicle.getHealth() < healthBeforeHit - RVP_VehicleHurtScalingHandler.DAMAGE_FLOOR
                            && RVP_VehicleHurtScalingHandler.penetratesArmor(vehicle, preHitboxDamage, hitboxMult)) {
                        RVP_IncendiaryFire.tryIgnite(vehicle, owner, this, incendiary, config.getDirectDamageFactor(),
                                hitboxRes, collisionSegmentStart(), collisionSegmentEnd());
                    }
                } else if (entity instanceof LivingEntity living && !living.isInvulnerableTo(source)) {
                    RVP_IncendiaryFire.tryIgnite(living, owner, this, incendiary, config.getDirectDamageFactor(),
                            null, null, null);
                }
            }
        }
        // RVP 命中提示：仅向射手本人推送（右上角展板 UI）；载具 JSON 配置 hit_indicator_rvp=false 时走本体。
        // 必须在本体 DamageSystem.hurt（内部发送 ServerHitVehicleEvent 到附近玩家）之后再发包，
        // 使客户端收到的最后一个命中包是 RVP 包，随后清空本体 events 实现二选一。
        float reportedDamage = finalDamage;
        if (!Float.isNaN(healthBeforeHit) && entity instanceof AbstractVehicle afterHitProbe) {
            float actualDealt = healthBeforeHit - afterHitProbe.getHealth();
            if (actualDealt > 0f && Float.isFinite(actualDealt)) {
                reportedDamage = actualDealt;
            }
        }
        if (hitboxRes != null && entity instanceof AbstractVehicle targetVehicle && !level().isClientSide()) {
            // 记录直击命中的载具，用于 triggerExplosion 中区分 HE 直击与非直击
            directHitVehicleIds.add(targetVehicle.getId());
            // 区分 HE 弹与 AP 弹的 ERA 破坏路径
            if (explosion != null && explosion.explode && explosion.radius > 5f) {
                // HE 弹（爆炸半径 > 5）→ 机制二A（百分比破坏，按直击位置排序，至少 1 块保底）
                RVP_VehicleHitboxFactorManager.destroyModulesByExplosionRadius(
                        targetVehicle, explosion.radius, result.getLocation(), true, owner, this);
            } else {
                // AP 弹或小爆炸弹 → 机制一（OBB 单块）。
                // [RVP] 2026-09-27 分轨：finalDamage = preHitboxDamage 乘命中倍率+装甲后的
                // 实际入账伤害——ERA 仍按 preHitboxDamage（模块前，旧平衡），其余模块（引擎
                // 累计/雷达/APS 等）按实际到骨伤害判定（用户定版）
                RVP_VehicleHitboxFactorManager.INSTANCE.tryDestroyBoneModules(
                        targetVehicle, hitboxRes, preHitboxDamage, owner, true, finalDamage, source);
            }
        }
        if (owner instanceof ServerPlayer shooter && entity instanceof AbstractVehicle targetVehicle
                && !level().isClientSide()
                && RVP_VehicleHitboxFactorManager.INSTANCE.isHitIndicatorRvpEnabled(targetVehicle)) {
            String boneDisp = hitboxRes == null ? null
                    : RVP_VehicleHitboxFactorManager.INSTANCE.resolveHitboxDisplayName(
                            targetVehicle, hitboxRes.hitBoneName());
            String ammoKey = config != null ? config.getName() : "";
            ResourceLocation weaponId = getWeaponId();
            // 直击 HE 等带爆炸的弹药：附带爆炸半径，客户端据此渲染随爆炸范围扩大的扩散圈
            float explosionRadius = explosion != null && explosion.explode ? explosion.radius : 0f;
            // 来袭方向直接用弹体当前速度方向（getDeltaMovement）：位移方向在命中 tick 可能
            // 因 setPos/反弹而指向乱，实测会连累红线与弹体方向一起错。
            Vec3 vel = getDeltaMovement();
            RVP_Network.CHANNEL.send(
                    PacketDistributor.PLAYER.with(() -> shooter),
                    org.ywzj.rvp.replay.RVP_HitReplayRecorder.attach(S2CRvpHitIndicator.create(
                            targetVehicle.getId(),
                            result.getLocation(),
                            vel.lengthSqr() > 1.0E-6 ? vel.normalize() : Vec3.ZERO,
                            reportedDamage,
                            boneDisp,
                            ammoKey,
                            weaponId == null ? null : weaponId.toString(),
                            targetVehicle.position(),
                            targetVehicle.getDisplayId() == null ? null
                                    : targetVehicle.getDisplayId().toString(),
                            explosionRadius,
                            hitboxRes == null ? null : hitboxRes.hitBoneName()), shooter, targetVehicle, this));
        }
        // 直击命中药水效果（2026-09-22 MCH AddPotionEffect 移植）：命中载具→对全体乘员、
        // 命中生物→对其本体，均满时长施加（collision_data.hit_potion_effects）。
        // 与爆炸药水（explosion_data.potion_effects，距离衰减）独立互斥不叠加。
        if (!level().isClientSide() && level() instanceof ServerLevel serverLevel && config != null) {
            RVP_HitPotionEffectService.applyForDirectHit(serverLevel, entity,
                    config.getCollisionData().getHitPotionEffects(), owner, shooterVehicle);
        }
    }

    /** 直击独立结算，仍由原版和事件处理器判定护盾、免疫与对局保护。 */
    private static void hurtLivingTarget(DamageSource source, LivingEntity target, float damage) {
        int cooldown = target.invulnerableTime;
        float health = target.getHealth();
        float absorption = target.getAbsorptionAmount();
        boolean applied = false;
        try {
            // 受伤冷却必须在 hurt 前清除，否则上一击会抵消本次直击。
            target.invulnerableTime = 0;
            applied = target.hurt(source, damage)
                    && (target.getHealth() < health || target.getAbsorptionAmount() < absorption);
        } finally {
            // 成功直击沿用原有的无冷却行为，拒伤时不消除其他伤害留下的保护。
            target.invulnerableTime = applied ? 0 : cooldown;
        }
        if (applied && source.getEntity() instanceof ServerPlayer shooter
                && shooter.getVehicle() instanceof AbstractVehicle vehicle) {
            // 沿用本体命中包与击杀判定，只向实际射手回报一次。
            Channel.CHANNEL.send(PacketDistributor.PLAYER.with(() -> shooter),
                    new ServerVehicleHurtEntity(vehicle.getId(), target.getId(), false, target.isDeadOrDying()));
        }
    }

    protected float distanceDecayFactor() {
        return distanceDecayFactor(decaySampleDistanceM());
    }

    /** 按给定已飞行距离（格）求距离衰减系数，供直击真实命中点采样与爆炸路径共用同一套规则。 */
    protected float distanceDecayFactor(float sampleDistanceM) {
        List<RVP_DamageDecayRuleData> rules = damageDecayRules();
        if (rules.isEmpty()) {
            return 1f;
        }
        return RVP_DamageDecayUtil.distanceFactor(rules, sampleDistanceM);
    }

    /** 带角形态：角度已在记录点按命中载具 rvp_max_incidence_angle 钳制，调用方直接传记录值。 */
    protected float incidenceDecayFactor(float incidenceAngleDeg) {
        List<RVP_DamageDecayRuleData> rules = damageDecayRules();
        if (rules.isEmpty()) {
            return 1f;
        }
        return RVP_DamageDecayUtil.angleFactor(rules, incidenceAngleDeg);
    }

    protected void rememberImpactIncidence(Vec3 velocity, Vec3 surfaceNormal) {
        rememberImpactIncidence(velocity, surfaceNormal, 90f);
    }

    /**
     * [RVP] 带上界形态（2026-10-21，替代已撤销的 ERA 全局上界）：载具命中路径在记录点即钳制，
     * {@code min(实际角, 上界)}——直击角度衰减/跳弹门槛/爆炸引信衰减/调试包统一消费钳后角度。
     * 2 参形态（方块路径）上界恒 90，行为不变。
     */
    protected void rememberImpactIncidence(Vec3 velocity, Vec3 surfaceNormal, float maxAngleDeg) {
        float raw = RVP_BounceUtil.incidenceAngleDegrees(velocity, surfaceNormal);
        lastImpactIncidenceAngleDeg = maxAngleDeg >= 90f ? raw : Math.min(raw, maxAngleDeg);
    }

    /** [RVP] 命中目标的入射角上界（2026-10-21）：根载具查 rvp_max_incidence_angle，其余恒 90（不钳）。 */
    private float ywzj_rvp$vehicleImpactAngleCap(Entity impactTarget) {
        return impactTarget instanceof AbstractVehicle vehicle
                ? RVP_VehicleExtendedConfigManager.getMaxIncidenceAngle(vehicle)
                : 90f;
    }

    /**
     * [RVP] 供子类（客户端弹跳预测）使用的
     * 上界入口：内部先做碰撞根归并再查上界，与服务端 {@code handleEntityImpact} 判定一致。
     */
    protected float ywzj_rvp$impactAngleCapFor(@Nullable Entity entity) {
        Entity root = ywzj_rvp$resolveCollisionRoot(entity);
        return Math.min(ywzj_rvp$vehicleImpactAngleCap(root), ywzj_rvp$hitBoneImpactAngleCap(root));
    }

    /**
     * [RVP] 命中骨级入射角上界（hitbox_max_incidence_angle，2026-10-21）：对命中骨做归属后
     * 查其骨级上界（如首上/首上爆反 20 度），与车级上界取更小值组合使用。
     */
    private float ywzj_rvp$hitBoneImpactAngleCap(@Nullable Entity vehicleEntity) {
        if (!(vehicleEntity instanceof AbstractVehicle vehicle)) {
            return 90f;
        }
        var res = RVP_VehicleHitboxFactorManager.INSTANCE.resolveHitboxDamage(
                vehicle, collisionSegmentStart(), collisionSegmentEnd());
        String bone = res.hitBoneName();
        return bone == null ? 90f
                : RVP_VehicleHitboxFactorManager.INSTANCE.resolveBoneMaxIncidenceAngle(vehicle, bone);
    }

    // [RVP] 2026-10-21 清理：impactDecayFactor（距离×角度组合）与 computeDamage（全库零调用的
    // 死方法）已删——入射角衰减仅作用于直击伤害（applyEntityHitDamage 内 incidenceMult），
    // 碰撞引信爆炸只乘 distanceDecayFactor，不再存在"距离×角度"组合衰减的消费方。

    /** Damage scale from prior penetrations: mult^penetrationEventCount (first hit = full damage). */
    protected float penetrationDamageFactor() {
        if (penetrationDamageMultiplier >= 0.999f || penetrationEventCount <= 0) {
            return 1f;
        }
        return (float) Math.pow(penetrationDamageMultiplier, penetrationEventCount);
    }

    protected void applyPenetrationSpeedDecay() {
        if (penetrationSpeedMultiplier >= 0.999f) {
            return;
        }
        Vec3 velocity = getDeltaMovement().scale(penetrationSpeedMultiplier);
        setDeltaMovement(velocity);
        updateFlightSpeedState(velocity);
        applyRotationFromVelocity(velocity);
    }

    /** Returns true if bounce fuse detonated/discarded this tick. */
    protected boolean tickBounceFuse() {
        if (bounceFuseCountdown <= 0) {
            return false;
        }
        bounceFuseCountdown--;
        if (bounceFuseCountdown == 0) {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.FUSE,
                    () -> "type=BOUNCE position="
                            + RVP_ProjectileLifecycleDebug.formatVec(position()));
            explodeAndDiscard(position());
            return true;
        }
        return false;
    }

    protected boolean isBounceEnabledForEntity(Entity entity) {
        if (!(entity instanceof AbstractVehicle)) {
            return false;
        }
        RVP_WeaponData config = resolveWeaponConfig();
        return config != null ? config.isBounceOnVehicle() : bounceOnVehicle;
    }

    /**
     * Restore bounce budget when spawn used stale weapon data but {@link #damageDecayRules()} later synced.
     */
    protected void syncBounceBudgetFromConfig() {
        if (bounceLeft > 0 || bouncesConsumed > 0) {
            return;
        }
        RVP_WeaponData config = resolveWeaponConfig();
        if (config == null || config.getBounce() <= 0) {
            return;
        }
        bounceLeft = config.getBounce();
        bounceStrength = config.getBounceStrength();
        bounceFuseTick = config.getBounceFuseTick();
        bounceIncidenceAngleMin = config.getBounceIncidenceAngle();
        bounceOnVehicle = config.isBounceOnVehicle();
    }

    /**
     * Apply ricochet when incidence angle and target type allow it. Safe on client for prediction.
     */
    protected boolean tryApplyBounce(Vec3 hitLocation, Vec3 surfaceNormal) {
        return tryApplyBounce(hitLocation, surfaceNormal, 90f);
    }

    /**
     * [RVP] 带上界形态（2026-10-21）：跳弹门槛比较角 = min(现算入射角, 载具入射角上界)——
     * 上界来自被命中载具的 rvp_max_incidence_angle（未配置/方块路径=90 不钳），
     * 保留 {@code meetsIncidenceThreshold} 的"minIncidence≤0 不设门槛"语义。
     */
    protected boolean tryApplyBounce(Vec3 hitLocation, Vec3 surfaceNormal, float impactAngleCap) {
        syncBounceBudgetFromConfig();
        if (bounceLeft <= 0 || getDeltaMovement().lengthSqr() <= 0.05) {
            return false;
        }
        RVP_WeaponData config = resolveWeaponConfig();
        float minIncidence = config != null ? config.getBounceIncidenceAngle() : bounceIncidenceAngleMin;
        float strength = config != null ? config.getBounceStrength() : bounceStrength;
        Vec3 velocity = getDeltaMovement();
        float incidence = RVP_BounceUtil.incidenceAngleDegrees(velocity, surfaceNormal);
        if (minIncidence > 0f && Math.min(incidence, impactAngleCap) < minIncidence) {
            return false;
        }
        Vec3 normal = surfaceNormal.normalize();
        Vec3 reflected = RVP_BounceUtil.reflect(velocity, normal, strength);
        bounceLeft--;
        bouncesConsumed++;
        penetrationEventCount++;      // 跳弹计入伤害衰减计数
        if (!level().isClientSide() && bounceFuseTick > 0 && bounceFuseCountdown < 0) {
            bounceFuseCountdown = bounceFuseTick;
        }
        ricochetContact = hitLocation;
        // OBB 由 float 计算，按坐标精度微移出表面，避免复碰原面或跨过邻接薄盒。
        double separation = Math.max(1.0e-4, 2.0 * Math.max(Math.ulp((float) hitLocation.x),
                Math.max(Math.ulp((float) hitLocation.y), Math.ulp((float) hitLocation.z))));
        setPos(hitLocation.add(normal.scale(separation)));
        setDeltaMovement(reflected);
        applyRotationFromVelocity(reflected);
        RVP_ProjectileLifecycleDebug.noteEvent(this,
                RVP_ProjectileLifecycleDebug.Event.BOUNCE,
                () -> "position=" + RVP_ProjectileLifecycleDebug.formatVec(hitLocation)
                        + " normal=" + RVP_ProjectileLifecycleDebug.formatVec(normal)
                        + " reflectedVelocity=" + RVP_ProjectileLifecycleDebug.formatVec(reflected)
                        + " remaining=" + bounceLeft
                        + " fuseCountdown=" + bounceFuseCountdown);
        return true;
    }

    protected boolean tryBounceFromBlockHit(BlockHitResult result) {
        BlockPos blockPos = result.getBlockPos();
        BlockState blockState = level().getBlockState(blockPos);
        RVP_WeaponData config = resolveWeaponConfig();
        float minHardness = config != null
                ? config.getBounceMinBlockHardness()
                : RVP_CollisionData.DEFAULT_BOUNCE_MIN_BLOCK_HARDNESS;
        if (!RVP_WallPenetrationUtil.canBlockBounce(blockState, level(), blockPos, minHardness)) {
            return false;
        }
        Vec3 normal = Vec3.atLowerCornerOf(result.getDirection().getNormal());
        if (!tryApplyBounce(result.getLocation(), normal)) {
            return false;
        }
        onBounceApplied();
        return true;
    }

    protected boolean isObbTopImpactIgnoringIncidence(BulletHitResult result) {
        return result instanceof VehicleObbHitResult vehicleHit
                && RVP_VehicleExtendedConfigManager.INSTANCE.get(vehicleHit.vehicle).obbTopIgnoresIncidence()
                && RVP_ObbHitUtil.isTopFace(vehicleHit.hit.obb(), result.getLocation());
    }

    private static final class VehicleObbHitResult extends BulletHitResult {
        private final AbstractVehicle vehicle;
        private final RVP_PhysicsOnlyCollisionHelper.ObbHit hit;

        private VehicleObbHitResult(AbstractVehicle vehicle, RVP_PhysicsOnlyCollisionHelper.ObbHit hit, boolean headshot) {
            super(vehicle, hit.position(), headshot);
            this.vehicle = vehicle;
            this.hit = hit;
        }
    }

    protected boolean tryBounceFromEntityHit(BulletHitResult result, float impactAngleCap) {
        return tryBounceFromEntityHit(result, impactAngleCap, entityImpactNormal(result, getDeltaMovement()));
    }

    private boolean tryBounceFromEntityHit(BulletHitResult result, float impactAngleCap, Vec3 normal) {
        if (!isBounceEnabledForEntity(result.getEntity()) || !tryApplyBounce(result.getLocation(), normal, impactAngleCap)) {
            return false;
        }
        onBounceApplied();
        return true;
    }

    private Vec3 entityImpactNormal(BulletHitResult result, Vec3 velocity) {
        if (result instanceof VehicleObbHitResult vehicleHit) {
            // 使用碰撞已选中的可受击盒，避免较外层的纯物理盒改变反射法线。
            return RVP_ObbHitUtil.faceNormalAtHit(vehicleHit.hit.obb(), result.getLocation(), velocity);
        }
        return RVP_BounceUtil.impactNormal(result.getEntity(), collisionSegmentStart(), collisionSegmentEnd(),
                result.getLocation(), velocity);
    }

    /** Hook after a bounce; resets rotation lerp anchors on both sides. */
    protected void onBounceApplied() {
        yRotO = getYRot();
        xRotO = getXRot();
    }

    /** 本弹碰撞箱边长（格）；实体注册默认 1/16，配置就绪后经 {@link #applyCollisionBoxSize(float)} 刷新。 */
    private float collisionBoxSize = org.ywzj.rvp.weapon.data.RVP_ProjectileData.COLLISION_BOX_SIZE_DEFAULT;

    /**
     * 应用弹体碰撞箱边长（2026-10-07 新参数 {@code projectile_data.collision_box_size}）：
     * 边长变化时 {@link #refreshDimensions()} 重建 AABB——直击命中（弹幕拦弹）、方块碰撞与
     * 弹间碰撞按新尺寸判定；默认 1/16 格与实体注册一致，不配置零变化。
     */
    private void applyCollisionBoxSize(float size) {
        float clamped = java.lang.Math.max(
                org.ywzj.rvp.weapon.data.RVP_ProjectileData.COLLISION_BOX_SIZE_DEFAULT,
                java.lang.Math.min(size, 16.0F));
        if (clamped != collisionBoxSize) {
            collisionBoxSize = clamped;
            refreshDimensions();
        }
    }

    @Override
    public net.minecraft.world.entity.EntityDimensions getDimensions(net.minecraft.world.entity.Pose pose) {
        // 覆写实体尺寸来源：注册尺寸恒 1/16，本弹按武器配置返回（客户端 readSpawnData 后与服务端一致）
        return net.minecraft.world.entity.EntityDimensions.scalable(collisionBoxSize, collisionBoxSize);
    }

    /**
     * 该实体是否可作为"可直击拦截的敌对弹药"进入直击候选（2026-10-08 collision_box_size 配套）：
     * 仅服务端判定（客户端预测不放行，直击命中以服务端结算为准）；目标为其它弹药实体、
     * 非发射者自身、通过 canDamageEntity 既有约束（同车弹药/干扰物/本车乘客已排除），
     * 且两弹发射载具按 {@link org.ywzj.rvp.ecm.RVP_EcmIff#areVehiclesFriendly} 口径敌对
     * （gunner faction/Team 联盟；无车队与玩家车互不拦截，防己方弹幕自伤）。
     */
    private boolean isInterceptableEnemyAmmo(Entity entity) {
        if (level().isClientSide() || entity == this || !(entity instanceof AmmoEntity ammo)) {
            return false;
        }
        // 已部署（待发）的 RVP 炸弹退出弹间直击候选，避免被其他弹体当作来袭弹药拦截引爆。
        if (entity instanceof RVP_BombEntity bomb && bomb.rvp$isDeployed()) {
            return false;
        }
        if (!canDamageEntity(entity)) {
            return false;
        }
        // 当前载具可能已被接管，局内只比较两个历史事件的原始阵营。
        var relation = org.ywzj.rvp.iff.api.RVP_IffApi.managedRelation(this, ammo);
        if (relation != null) return relation == org.ywzj.rvp.iff.api.RVP_EnumIffRelation.HOSTILE;
        // 子车无人时也要按母车识别同队和自身发射的弹药，避免弹道途中的友弹被误拦。
        if (RVP_DeployableCiws.isCiwsRound(this)) {
            var parent = org.ywzj.rvp.uav.RVP_LinkedUavStateTable.getLinkedParentVehicleUuid(vehicle);
            if (parent != null && level() instanceof ServerLevel server
                    && server.getEntity(parent) instanceof AbstractVehicle source
                    && RVP_EcmIff.isFriendlyProjectile(source, ammo)) return false;
            if (RVP_EcmIff.isFriendlyProjectile(vehicle, ammo)) return false;
        }
        return !RVP_EcmIff.areVehiclesFriendly(this.vehicle, ammo.vehicle);
    }

    protected boolean canDamageEntity(Entity entity) {
        if (entity == null || !entity.isAlive()) {
            return false;
        }
        // 干扰物（热焰弹/箔条）不触发近炸、不与弹药碰撞：不参与任何伤害/命中判定
        if (entity instanceof RVP_Decoy) {
            return false;
        }
        if (ywzj_rvp$isEntityAttachedToShooterVehicle(entity)) {
            return false;
        }
        // 同一载具发射的其它弹药不互伤（含近炸和直击）
        if (entity instanceof AmmoEntity otherAmmo && otherAmmo.vehicle != null && otherAmmo.vehicle == vehicle) {
            return false;
        }
        Entity rootEntity = ywzj_rvp$resolveCollisionRoot(entity);
        return vehicle == null || rootEntity == null || !vehicle.getPassengers().contains(rootEntity);
    }

    /** 飞越攻顶引信仅响应可命中的非友方载具。 */
    private boolean isTopAttackTarget(Entity entity) {
        if (!canDamageEntity(entity)) {
            return false;
        }
        Entity rootEntity = ywzj_rvp$resolveCollisionRoot(entity);
        // 局内只响应已确认敌对的历史归属，独立运行继续排除友方来源。
        return rootEntity instanceof AbstractVehicle targetVehicle
                && RVP_EcmIff.isHostileProjectile(targetVehicle, this);
    }

    @Nullable
    private BulletHitResult ywzj_rvp$normalizeBulletHitResult(Entity fallbackEntity, BulletHitResult result) {
        Entity hitEntity = result.getEntity() == this ? fallbackEntity : result.getEntity();
        Entity rootEntity = ywzj_rvp$resolveCollisionRoot(hitEntity);
        if (rootEntity == null) {
            return null;
        }
        if (rootEntity == hitEntity) {
            return new BulletHitResult(hitEntity, result.getLocation(), result.isHeadshot());
        }
        if (!rootEntity.isAlive()) {
            return null;
        }
        return new BulletHitResult(rootEntity, result.getLocation(), result.isHeadshot());
    }

    private boolean ywzj_rvp$isOnlyPhysicsOnlyVehicleHit(AbstractVehicle targetVehicle, Vec3 startVec, Vec3 endVec) {
        return !RVP_PhysicsOnlyCollisionHelper.getPhysicsOnlyCubes(targetVehicle).isEmpty()
                && RVP_PhysicsOnlyCollisionHelper.closestNonPhysicsOnlyHitPosition(targetVehicle, startVec, endVec) == null
                && RVP_PhysicsOnlyCollisionHelper.closestPhysicsOnlyHitPosition(targetVehicle, startVec, endVec) != null;
    }

    @Nullable
    private Entity ywzj_rvp$resolveCollisionRoot(@Nullable Entity entity) {
        Entity current = entity;
        int guard = 0;
        while (current instanceof PartEntity<?> partEntity && guard++ < 8) {
            current = partEntity.getParent();
        }
        return current;
    }

    private boolean ywzj_rvp$isEntityAttachedToShooterVehicle(@Nullable Entity entity) {
        Entity rootEntity = ywzj_rvp$resolveCollisionRoot(entity);
        if (rootEntity == null) {
            return false;
        }
        if (rootEntity == this || rootEntity == getOwner()) {
            return true;
        }
        if (rootEntity == vehicle || rootEntity == shooterVehicle) {
            return true;
        }
        // 发射身份在出膛时固定。客户端即使尚未解析载具引用，也能按同步 ID 排除本车和本车乘客。
        if (syncedShooterVehicleId >= 0) {
            Entity mount = rootEntity.getVehicle();
            if (rootEntity.getId() == syncedShooterVehicleId
                    || mount != null && mount.getId() == syncedShooterVehicleId) {
                return true;
            }
        }
        if (remoteOwnerId >= 0 && rootEntity.getId() == remoteOwnerId) {
            return true;
        }
        // 服务端以发射载具引用为准，射手换乘后仍按原发射车过滤。
        return shooterVehicle != null && shooterVehicle.getPassengers().contains(rootEntity);
    }

    protected boolean checkShooterValid() {
        if (shooterVehicle == null && getOwner() == null) {
            return false;
        }
        // 注意：不再检查 shooterVehicle.isAlive()，允许弹药在发射者载具被摧毁后继续飞行
        Entity shooter = getOwner() != null ? getOwner() : shooterVehicle;
        if (shooter == null) {
            return true;
        }
        // 不再限制导弹飞行距离
        //double dx = getX() - shooter.getX();
        //double dz = getZ() - shooter.getZ();
        //return dx * dx + dz * dz < 3.38724E7D;
        return true;
    }

    protected void applyDetonateAt(Vec3 pos, @org.jetbrains.annotations.Nullable BlockHitResult blockHit,
                                   boolean blockImpact) {
        if (!(level() instanceof net.minecraft.server.level.ServerLevel serverLevel) || rvpData == null) {
            return;
        }
        if (!rvpData.getDetonateData().hasAnyEffect()) {
            return;
        }
        RVP_DetonateApplier.apply(serverLevel, pos, blockHit, rvpData.getDetonateData(),
                getOwner(), shooterVehicle, blockImpact);
    }

    /**
     * 按 {@link org.ywzj.rvp.weapon.data.RVP_DetonateData#isEffectsBeforeExplosion()} 顺序触发自定义落点效果与爆炸。
     */
    protected void resolveImpactDetonation(Vec3 pos, @org.jetbrains.annotations.Nullable BlockHitResult blockHit,
                                           boolean blockImpact) {
        resolveImpactDetonation(pos, blockHit, blockImpact, null, null, null);
    }

    protected void resolveImpactDetonation(Vec3 pos, @org.jetbrains.annotations.Nullable BlockHitResult blockHit,
                                           boolean blockImpact, @Nullable Entity excludeEntity) {
        resolveImpactDetonation(pos, blockHit, blockImpact, excludeEntity, null, null);
    }

    /**
     * 解析爆炸前置效果，并在实体直击场景携带命中目标和导弹初速度给纯视觉碎片服务。
     *
     * @param impactTarget 实体直击时的碰撞根目标；非实体命中时为空
     * @param impactVelocity 实体命中瞬间的导弹速度；非实体命中时为空
     */
    protected void resolveImpactDetonation(Vec3 pos, @org.jetbrains.annotations.Nullable BlockHitResult blockHit,
                                           boolean blockImpact, @Nullable Entity excludeEntity,
                                           @Nullable Entity impactTarget, @Nullable Vec3 impactVelocity) {
        if (rvpData == null) {
            triggerExplosion(pos, FuseDetonation.NORMAL, excludeEntity, impactTarget, impactVelocity);
            return;
        }
        org.ywzj.rvp.weapon.data.RVP_DetonateData detonate = rvpData.getDetonateData();
        boolean applyDispenser = shouldApplyDispenser() && !dispenserOnlyImpact();
        if (detonate.isEffectsBeforeExplosion()) {
            if (applyDispenser) {
                applyDispenserAt(pos, blockHit);
            }
            applyDetonateAt(pos, blockHit, blockImpact);
            triggerExplosion(pos, FuseDetonation.NORMAL, excludeEntity, impactTarget, impactVelocity);
        } else {
            triggerExplosion(pos, FuseDetonation.NORMAL, excludeEntity, impactTarget, impactVelocity);
            if (applyDispenser) {
                applyDispenserAt(pos, blockHit);
            }
            applyDetonateAt(pos, blockHit, blockImpact);
        }
    }

    protected enum FuseDetonation {
        NORMAL,
        AIRBURST,
        PROXIMITY,
        GROUND_PROXIMITY
    }

    /**
     * RVP 弹体爆炸强制即时破坏路径窗口（2026-09-20 用户定版）：配置
     * {@code forceImmediateExplosionDestruction}（默认 true）开启时，把爆炸调用包进
     * {@link RVP_ExplosionImmediatePath} ThreadLocal 窗口——窗口内
     * {@code RVP_VehicleExplosion#batchedDestructionRadiusThreshold()} 将批量破坏半径阈值（32）抬到正无穷，
     * 任意半径都走 ≤32 的即时破坏路径（GridCollectionTask + destroyBlocksImmediately，
     * 单 tick 完成、无烧灼方块替换、无跨 tick 服务端持续负载），不再被 32 截断进核爆炸
     * 批处理。RVP 核爆视觉同样使用此路径；普通弹药由服务端设置决定。
     */
    private static Runnable wrapImmediatePath(Runnable action, boolean rvpNuclearVisual) {
        return rvpNuclearVisual || RVP_Config.isForceImmediateExplosionDestruction()
                ? () -> RVP_ExplosionImmediatePath.run(action)
                : action;
    }

    /**
     * 弹药爆炸对载具的伤害倍率窗口（2026-09-20 拆分，武器侧
     * {@code explosion_data.explosion_damage_factor}）：倍率表已配置（{@code isConfigured()}）
     * 时把爆炸调用包进 {@link RVP_ExplosionDamageFactor} 窗口，handler 爆炸分支按受击载具
     * 机型求倍率（2026-10-12 起窗口存 {@link RVP_DamageFactor}，数字写法语义不变）。
     */
    private static Runnable wrapExplosionDamageFactor(Runnable action, RVP_DamageFactor damageFactor) {
        return damageFactor != null && damageFactor.isConfigured()
                ? () -> RVP_ExplosionDamageFactor.run(damageFactor, action)
                : action;
    }

    /** 自爆炸弹使用现有战斗部；排除载体，避免本体 hurt 再触发一次载具死亡爆炸。 */
    public void detonateAtCarrier(Vec3 pos, AbstractVehicle carrier) {
        if (!level().isClientSide()) triggerExplosion(pos, FuseDetonation.NORMAL, carrier);
    }

    protected void triggerExplosion(Vec3 pos) {
        triggerExplosion(pos, FuseDetonation.NORMAL, null);
    }

    protected void triggerExplosion(Vec3 pos, FuseDetonation kind) {
        triggerExplosion(pos, kind, null);
    }

    /** 发布实体直击后的导弹空中目标视觉碎片；普通爆炸路径没有命中目标，因此自然跳过。 */
    private void publishMissileAirTargetImpactFragments(Vec3 impactPosition,
                                                        @Nullable Entity impactTarget,
                                                        @Nullable Vec3 impactVelocity) {
        if (impactTarget == null || !(level() instanceof ServerLevel serverLevel)) {
            return;
        }
        // 调用本项目视觉碎片服务，按固定翼/旋翼且离地条件向附近客户端广播纯视觉事件。
        RVP_MissileAirTargetImpactFragmentService.tryPublish(
                serverLevel, this, impactTarget, impactPosition, impactVelocity);
    }

    /**
     * @param excludeEntity 如果非空，该实体将不会受到 {@link RVP_VehicleExplosion} 伤害（已通过近炸直伤扣血，避免重复）。
     */
    /**
     * [RVP] 判定世界坐标是否处于水中（鱼雷水下参数/特效共用，2026-10-02）：
     * 该坐标所在方块的水流体是否为水。含流动水；不含岩浆等其他流体。
     */
    protected static boolean isWaterAt(net.minecraft.world.level.Level level, Vec3 pos) {
        return level.getFluidState(net.minecraft.core.BlockPos.containing(pos.x, pos.y, pos.z))
                .is(net.minecraft.tags.FluidTags.WATER);
    }

    protected void triggerExplosion(Vec3 pos, FuseDetonation kind, @Nullable Entity excludeEntity) {
        triggerExplosion(pos, kind, excludeEntity, null, null);
    }

    /** 一个弹体在首次实际爆炸时散布烟幕，避免穿透与引信入口叠加生成。 */
    /** 读取当前引信的爆炸半径，水下配置存在时采用水下值。 */
    private float resolveDetonationRadius(FuseDetonation kind, boolean inWater) {
        if (inWater && explosion instanceof org.ywzj.rvp.weapon.data.RVP_Explosion waterExplosion
                && waterExplosion.getRadiusInWater() != null) {
            return waterExplosion.getRadiusInWater();
        }
        if (rvpData == null) return explosion.radius;
        return switch (kind) {
            case AIRBURST -> rvpData.resolveAirburstExplosionRadius();
            case PROXIMITY -> rvpData.resolveProximityFuseExplosionRadius();
            default -> explosion.radius;
        };
    }

    private void spawnDetonationSmoke(@Nullable org.ywzj.rvp.weapon.data.RVP_DetonateData data, Vec3 position) {
        if (detonationSmokeSpawned || data == null || !(level() instanceof ServerLevel serverLevel)) {
            return;
        }
        // 调用弹药爆点配置与现有烟幕实体的生成入口，保障 IR 遮挡和客户端表现一致。
        var smoke = data.getSmokeScreenData();
        if (smoke != null && smoke.isActive()) {
            RVP_SmokeEntity cloud = RVP_SmokeEntity.createDetonationCloud(
                    serverLevel, position, smoke.getSize(), smoke.getLifetimeTick());
            detonationSmokeSpawned = serverLevel.addFreshEntity(cloud);
        }
    }

    /**
     * 触发爆炸，并可选发布实体直击或近炸空中目标后的导弹视觉碎片。
     *
     * <p>“是否空中起爆”不在这里判定：发布默认爆炸事件时按爆心真实离地高度计算
     * （见 {@code RVP_DefaultExplosionVisualService#clearance}），命中与空爆走同一条链。</p>
     *
     * @param impactTarget 实体直击或近炸时的碰撞根目标；普通引信路径为空
     * @param impactVelocity 实体直击或近炸瞬间的导弹速度；普通引信路径为空
     */
    protected void triggerExplosion(Vec3 pos, FuseDetonation kind, @Nullable Entity excludeEntity,
                                    @Nullable Entity impactTarget, @Nullable Vec3 impactVelocity) {
        org.ywzj.rvp.weapon.data.RVP_DetonateData detonateData = rvpData != null ? rvpData.getDetonateData() : null;
        boolean hasExplosion = explosion != null && explosion.explode;
        RVP_Explosion rvpExplosion = explosion instanceof RVP_Explosion spec ? spec : null;
        boolean inWater = hasExplosion && rvpExplosion != null && isWaterAt(level(), pos);
        // 读取武器爆炸配置，选择独立的蘑菇云与球壳组合。
        boolean rvpNuclearVisual = hasExplosion && rvpExplosion != null && rvpExplosion.isRvpNuclearVisual();
        // 先解析引信和水下覆盖，后续爆炸和火场使用同一个半径。
        float radius = hasExplosion ? resolveDetonationRadius(kind, inWater) : 0f;
        var napalm = detonateData == null ? null : detonateData.getNapalmData();
        boolean napalmEnabled = !rvpNuclearVisual && napalm != null && napalm.isEnabled(radius);
        // 调用自动冲击波服务，按原始 explosion_data.radius >= 8 准备附加效果；
        // 必须早于 HBM 和普通爆炸破坏地形，且不使用引信覆盖或 destroy_radius 作为门槛。
        RVP_VisualEffectEvent automaticShockwave = hasExplosion && !napalmEnabled && !rvpNuclearVisual
                && level() instanceof ServerLevel shockwaveLevel
                ? RVP_AutomaticShockwaveService.prepare(shockwaveLevel, pos, explosion.radius) : null;
        // HBM 特效实际生效标记（由 hbm_effect_data 在数据层推导，经桥接层 Result.anyApplied 判定）。
        // 生效时本爆进入"HBM 特效接管视觉"模式：屏蔽 RVP MCHR 烟雾 / 本体爆炸视觉 / 配置的其它主特效，
        // 半径门槛自动追加的三种冲击前沿独立保留。
        // 避免画面出现双重特效（任务1）。anyApplied 已包含 visualApplied，故不依赖 suppress_native_explosion_effect 开关。
        boolean hbmApplied = false;
        if (!rvpNuclearVisual && !napalmEnabled && detonateData != null && detonateData.hasHbmEffect()
                && level() instanceof ServerLevel serverLevel) {
            RVP_HbmEffectBridge.Result hbmResult =
                    RVP_HbmEffectBridge.apply(serverLevel, pos, detonateData.getHbmEffectData(), getOwner());
            if (hbmResult.realExplosionApplied()) {
                // 外部爆炸实际结算后也可生成同一套烟幕。
                spawnDetonationSmoke(detonateData, pos);
                // 调用自动冲击波发布入口，覆盖 HBM 真实爆炸接管后提前返回的路径。
                RVP_AutomaticShockwaveService.publish(serverLevel, automaticShockwave, false);
                publishMissileAirTargetImpactFragments(pos, impactTarget, impactVelocity);
                if (hasExplosion) {
                    scheduleDeployedBombChainReaction(pos, radius);
                }
                return;
            }
            hbmApplied = hbmResult.anyApplied();
        }
        if (!napalmEnabled) publishMissileAirTargetImpactFragments(pos, impactTarget, impactVelocity);
        if (!hasExplosion) {
            RVP_ProjectileLifecycleDebug.noteEvent(this,
                    RVP_ProjectileLifecycleDebug.Event.EXPLOSION,
                    () -> "kind=" + kind + " skipped=no_explosion_config position="
                            + RVP_ProjectileLifecycleDebug.formatVec(pos));
            return;
        }
        float damage = explosion.damage;
        if (rvpData != null) {
            damage = switch (kind) {
                case AIRBURST -> rvpData.resolveAirburstExplosionDamage();
                case PROXIMITY -> rvpData.resolveProximityFuseExplosionDamage();
                default -> explosion.damage;
            };
            if (kind == FuseDetonation.NORMAL && !Float.isNaN(lastImpactIncidenceAngleDeg)) {
                // [RVP] 2026-10-21 用户定版：入射角衰减仅作用于直击伤害——爆炸伤害只保留
                // 距离衰减分量，不再乘 incidenceDecayFactor（原 impactDecayFactor = 距离×角度）。
                damage *= distanceDecayFactor();
            }
        }
        // [RVP] 水下爆炸独立威力（2026-10-02，rvp:torpedo，MCHeli ExplosionInWater 语义对齐）：
        // 爆心处于水中时使用 explosion_data.damage_in_water / radius_in_water（null=复用
        // damage/radius）。只改参数选择，不触碰 RVP 自维护的爆炸链路；直击/近炸/寿终
        // 自爆全部经本解析点，一处生效。
        if (inWater) {
            Float damageInWater = rvpExplosion.getDamageInWater();
            if (damageInWater != null) {
                damage = damageInWater;
            }
        }
        float resolvedDamage = damage;
        float resolvedRadius = radius;
        // destroy_radius 参数拆分（语义对齐 MCHeli 的 ExplosionBlock）：
        // null/缺省 = 继承 radius（历史单爆炸行为，零变化）；0 = 只伤人不破坏地形；
        // >0 且 ≠ radius = 独立的方块破坏半径，走"地形爆炸(A) + 杀伤爆炸(B)"双爆炸路径。
        // explosion 字段声明类型是本体 AmmoEntity 的基类 Explosion，实际持有 RVP_Explosion；
        // 防御式取值：类型不符时按未配置处理（继承 radius，历史行为）。
        Float destroyRadiusCfg = rvpExplosion == null ? null : rvpExplosion.getDestroyRadius();
        // 武器侧爆炸伤害倍率（2026-09-20 拆分，仅载具目标乘算）：窗口包装见 wrapExplosionDamageFactor。
        // 2026-10-12 起取整张倍率表（null=未配置），handler 爆炸分支按受击载具机型求值；
        // 数字写法经 RVP_DamageFactorAdapter 归一为 vehicle_default，≤0/非有限已由 adapter 过滤为 null。
        RVP_DamageFactor explosionDamageFactor = rvpExplosion == null ? null : rvpExplosion.getExplosionDamageFactor();
        boolean disableTerrain = destroyRadiusCfg != null && destroyRadiusCfg <= 0f;
        boolean splitDestroyRadius = explosion.destroyBlock && destroyRadiusCfg != null
                && !disableTerrain && destroyRadiusCfg != radius;
        // 调用 RVP 核爆视觉发布入口，仅发送最终爆炸半径和视觉数据。
        boolean nuclearVisualPublished = rvpNuclearVisual && level() instanceof ServerLevel nuclearLevel
                && RVP_NuclearExplosionVisualService.spawn(
                        nuclearLevel, pos, radius, weaponKind, rvpExplosion.getExplosionSound());
        RVP_VisualPublishResult visualResult = RVP_VisualPublishResult.NONE;
        // HBM 特效生效时跳过视觉工厂发布（任务1）：视觉工厂与 HBM 同属特效类参数，双发会造成双重特效。
        if (!rvpNuclearVisual && !napalmEnabled && !hbmApplied && detonateData != null
                && level() instanceof ServerLevel serverLevel) {
            Entity owner = getOwner();
            RVP_DetonationVisualContext visualContext = new RVP_DetonationVisualContext(
                    serverLevel,
                    pos,
                    radius,
                    kind.name(),
                    owner == null ? null : owner.getUUID(),
                    owner == null ? -1 : owner.getId(),
                    serverLevel.getGameTime());
            // 调用 RVP 视觉协调器，把服务端权威爆心和最终半径发布为一次性客户端视觉事件。
            visualResult = RVP_VisualEffects.publishDetonation(
                    visualContext,
                    detonateData.getVisualEffectData());
        }
        if (level() instanceof ServerLevel shockwaveLevel) {
            // 调用独立附加发布入口，不改变主特效互斥；完整威尔逊效果已成功发布时跳过重复项。
            RVP_AutomaticShockwaveService.publish(shockwaveLevel, automaticShockwave,
                    visualResult.shockwavePublished());
        }
        // ── RVP 内置默认爆炸视觉（MCHR 风格）屏蔽判定（方案 v2 屏蔽矩阵）──
        // a) 视觉工厂其它特效发布成功（温压等已完整替代爆炸视觉）→ 屏蔽默认视觉；
        // b) 任一 visual_effect_data 显式 suppress_rvp_default_explosion=true → 屏蔽（走本体视觉）。
        //    该标记读取不受 enabled 门控——条目可以只作为屏蔽标记存在（无 effect_type）。
        // 默认路径（无视觉工厂/无屏蔽标记）：广播 RVP 内置 MCHR 爆炸视觉（数值按最终半径自动算）
        // + 同一事件在客户端按武器类型、半径和听者距离播放近音或远音。
        // HBM 特效生效时同样跳过 MCHR 默认烟雾（任务1），避免与 HBM 视觉叠加。
        boolean suppressRvpDefault = napalmEnabled || hbmApplied || nuclearVisualPublished
                || visualResult.publishedCount() > 0
                || (detonateData != null && detonateData.getVisualEffectData() != null
                && detonateData.getVisualEffectData().stream()
                .anyMatch(org.ywzj.rvp.weapon.data.RVP_VisualEffectData::isSuppressRvpDefaultExplosion));
        boolean defaultVisualSpawned = false;
        if (!suppressRvpDefault && level() instanceof ServerLevel defaultVisualLevel) {
            // 水中水花由客户端按爆心流体状态自行判定（事件不含 water 标记）
            // 调用本项目配置解析，按顶层 caliber 与 effects_data.caliber 为机炮弹选择炮音效档案。
            boolean cannonSound = RVP_DefaultExplosionVisualService.shouldUseCannonSound(
                    weaponKind, resolveWeaponConfig());
            // 暂时关闭 RVP 武器 MCHR 默认爆炸视觉，改用本体普通爆炸特效；>32 格不会自动转核爆。
            // 恢复 MCHR 时把最后一个参数改回 false（或调用 6 参重载）。
            RVP_DefaultExplosionVisualService.spawn(defaultVisualLevel, pos, radius, weaponKind,
                    detonateData == null ? null : detonateData.getExplosionData().getExplosionSound(),
                    cannonSound, RVP_DefaultExplosionVisualService.clearance(defaultVisualLevel, pos), true);
            defaultVisualSpawned = true;
        }
        boolean resolvedSuppressNative = napalmEnabled || hbmApplied || nuclearVisualPublished
                || visualResult.shouldSuppressNativeExplosionEffect()
                || defaultVisualSpawned;
        RVP_ProjectileLifecycleDebug.noteEvent(this,
                RVP_ProjectileLifecycleDebug.Event.EXPLOSION,
                () -> "kind=" + kind
                        + " position=" + RVP_ProjectileLifecycleDebug.formatVec(pos)
                        + " damage=" + RVP_ProjectileLifecycleDebug.decimal(resolvedDamage)
                        + " radius=" + RVP_ProjectileLifecycleDebug.decimal(resolvedRadius)
                        + " destroyBlock=" + explosion.destroyBlock
                        + " destroyRadius=" + (disableTerrain ? "0(off)"
                                : splitDestroyRadius ? RVP_ProjectileLifecycleDebug.decimal(destroyRadiusCfg)
                                : "inherit")
                        + " exclude=" + RVP_ProjectileLifecycleDebug.formatEntity(excludeEntity)
                        + " suppressNativeVisual=" + resolvedSuppressNative);
        // 爆炸 A（地形）：只破坏方块——引擎的 ≤32 即时 Grid 与 >32 核爆炸批量路径均由破坏半径驱动，
        // 实体伤害由 RVP_TerrainOnlyExplosion 窗口在 RVP_VehicleExplosion.hurt 里直接跳过。
        // [RVP] 飞行方向给墙后衰减的起点探针用（沿入射反方向贴入射面），必须在 explode() 前设置。
        // [RVP] 爆炸直击实体：有射手载具时保持原口径；无载具投送（炮火支援/火力终端）
        // 本体 DamageSystem 会因 getDirectEntity()==null 把整次爆炸按 0.2 结算，改为用弹主，
        // 让终端呼叫与载具自射走同一条爆炸伤害路径。
        Entity explosionDirectEntity = vehicle != null ? vehicle : (getOwner() != null ? getOwner() : this);
        RVP_VehicleExplosion terrainExplosion = null;
        if (splitDestroyRadius) {
            terrainExplosion = new RVP_VehicleExplosion(level(), getOwner(), explosionDirectEntity, pos, destroyRadiusCfg, 0f, true);
            terrainExplosion.setFlightDirection(getDeltaMovement());
        }
        // 供 lambda 捕获的最终引用（terrainExplosion 为条件赋值非事实最终，直接捕获编译不过）。
        final RVP_VehicleExplosion terrainExplosionFinal = terrainExplosion;
        // 爆炸 B / 默认单爆炸：对实体杀伤 + 客户端视觉档位按杀伤半径；destroy_radius=0 时不破坏方块。
        // 拆分模式（destroy_radius>0 且 ≠ radius）下 B 必须 destroyBlock=false——地形破坏全权归
        // 爆炸 A（按 destroy_radius），否则 B 仍按完整杀伤 radius 走核爆炸批量路径把地形炸到
        // radius，destroy_radius 完全失效且（9M723 的 64）方块扫描/灼烧替换量是 A 的数倍
        //（2026-09-20 审计发现的实现与文档语义矛盾，也是">32 爆炸卡顿"的主因）。
        // 本体 explode() 的 if (destroyBlocks) 门控会跳过全部方块扫描/入队，B 只做杀伤与发包。
        RVP_VehicleExplosion ex = new RVP_VehicleExplosion(level(), getOwner(), explosionDirectEntity, pos,
                radius, damage, explosion.destroyBlock && !disableTerrain && !splitDestroyRadius);
        ex.setFlightDirection(getDeltaMovement());
        // [RVP] 直击目标保底半伤：小半径高爆弹命中大载具时，爆心到载具锚点常超出半径，
        // 原逻辑直接跳过 ⇒ 命中却零爆炸伤害。此处把本发弹直击过的载具集合传给爆炸。
        // 传引用安全：RVP_VehicleExplosion 内部会 Set.copyOf（大半径爆炸走批处理时集合已被 clear）。
        ex.setDirectHitEntityIds(directHitVehicleIds);
        // 命中包补发同样要对直击载具豁免半径截断（与 RVP_VehicleExplosion.hurt 的直击规则一致）：
        // 巨型舰船锚点离命中点常超过爆炸半径，受伤照算但补发包被 dist 过滤掉 ⇒ 展板只累计直击那部分
        // （实测 052D 130mm：真实掉血 375、展板 0.1%）。必须在下面 ERA 循环 clear 之前快照。
        Set<Integer> directHitIdsForReport = Set.copyOf(directHitVehicleIds);
        Set<Entity> excluded = new HashSet<>();
        if (excludeEntity != null) {
            excluded.add(excludeEntity);
        }
        if (getOwner() instanceof org.ywzj.rvp.entity.gunner.GunnerEntity) {
            excluded.add(getOwner());
            if (shooterVehicle != null) {
                excluded.add(shooterVehicle);
            }
        }
        // excluded 供两处 lambda 捕获（本体爆炸与地形爆炸），Java 要求捕获变量为事实上最终值，
        // 故组装完成后不再原地修改（后续新增排除目标应先加进 excluded 再到达本行）。
        Set<Entity> excludedSnapshot = Set.copyOf(excluded);
        Runnable baseExplosionAction = wrapImmediatePath(wrapExplosionDamageFactor(!excludedSnapshot.isEmpty()
                ? () -> ex.explode(List.copyOf(excludedSnapshot))
                : ex::explode, explosionDamageFactor), rvpNuclearVisual);
        var directObb = directExplosionHitbox != null && impactTarget instanceof AbstractVehicle
                && directExplosionHitbox.vehicle().equals(impactTarget.getUUID())
                && directExplosionHitbox.tick() == level().getGameTime() ? directExplosionHitbox : null;
        // 调用可嵌套的直击爆炸窗口；外层载具身份不得泄漏给波及载具或下次近炸。
        var directVehicle = kind == FuseDetonation.NORMAL && impactTarget instanceof AbstractVehicle
                && directHitIds.contains(impactTarget.getId()) ? impactTarget.getUUID() : null;
        Runnable explosionAction = () -> org.ywzj.rvp.weapon.damage.RVP_ExplosionHitboxContext.run(
                directObb, directVehicle, baseExplosionAction);
        Runnable terrainExplosionAction = terrainExplosionFinal == null ? null
                : wrapImmediatePath(wrapExplosionDamageFactor(!excludedSnapshot.isEmpty()
                        ? () -> terrainExplosionFinal.explode(List.copyOf(excludedSnapshot))
                        : terrainExplosionFinal::explode, explosionDamageFactor), rvpNuclearVisual);
        // RVP 爆炸命中提示：载具集合必须在爆炸伤害结算前快照 —— AbstractVehicle.hurt
        // 会把被炸死的载具同步 setDestroyed()（已在销毁状态的直接 discard），若结算后再
        // 查询/按 isDestroyed 过滤，被秒杀载具会被全部跳过，客户端只剩本体
        // ServerHitVehicleEvent 到达 → 命中提示回退到本体（大范围秒杀爆炸的回退根因）。
        List<AbstractVehicle> blastTargets = new ArrayList<>();
        // 爆炸前的血量快照（与 blastTargets 同批采集）：结算后用差值上报面板，
        // 天然包含武器侧/受击方爆炸倍率、本体距离衰减、秒杀封顶等全部真实因素。
        Map<Integer, Float> blastHealthBefore = new HashMap<>();
        if (!level().isClientSide() && explosion != null && explosion.explode
                && getOwner() instanceof ServerPlayer) {
            double half = radius;
            AABB hitBox = new AABB(
                    pos.x - half, pos.y - half, pos.z - half,
                    pos.x + half, pos.y + half, pos.z + half);
            for (AbstractVehicle v : level().getEntitiesOfClass(AbstractVehicle.class, hitBox)) {
                if (!v.isDestroyed()
                        && RVP_VehicleHitboxFactorManager.INSTANCE.isHitIndicatorRvpEnabled(v)) {
                    blastTargets.add(v);
                    blastHealthBefore.put(v.getId(), v.getHealth());
                }
            }
        }
        // 标记 RVP 弹体爆炸结算窗口：RVP_VehicleExplosion 内每辆载具的伤害都会走本体
        // DamageSystem.hurt 并 post HitVehicleEvent，监听器窗口内跳过，避免与下方
        // 爆炸波及的 sendHitIndicator 重复（RVP 弹体爆炸语义由自身发送覆盖）。
        // [RVP] 登记本次爆炸半径（§41.9）：部件虚拟血量距离衰减（Handler 爆炸钩子）读真实半径；
        // 与 enterRvpDamage 同窗 pop，防泄漏到后续伤害
        RVP_VehicleHitboxFactorManager.INSTANCE.pushExplosionRadius(radius);
        RVP_HitVehicleListener.enterRvpDamage();
        // 调用 RVP 现有爆炸视觉抑制门面，HBM 特效生效或视觉成功发布且配置要求替换本体视觉时屏蔽本体视觉包。
        // 地形爆炸（A）先于杀伤爆炸（B）结算。双爆炸时只有半径更大的一发包保留本体视觉
        // （两个半径可能都 >32，都放行会出双份蘑菇云）：A 按 destroy_radius、B 按 radius 定档。
        try {
            if (terrainExplosionAction != null) {
                if (resolvedSuppressNative || destroyRadiusCfg <= radius) {
                    RVP_ExplosionVisualSuppression.run(
                            () -> RVP_TerrainOnlyExplosion.run(terrainExplosionAction));
                } else {
                    RVP_TerrainOnlyExplosion.run(terrainExplosionAction);
                }
            }
            boolean suppressHurtVisual = resolvedSuppressNative
                    || (terrainExplosionAction != null && destroyRadiusCfg > radius);
            if (suppressHurtVisual) {
                RVP_ExplosionVisualSuppression.run(explosionAction);
            } else {
                explosionAction.run();
            }
        } finally {
            RVP_HitVehicleListener.exitRvpDamage();
            RVP_VehicleHitboxFactorManager.INSTANCE.popExplosionRadius();
        }
        // 调用烟幕生成入口，等爆炸伤害完成后再把遮挡实体加入世界。
        spawnDetonationSmoke(detonateData, pos);
        if (rvpNuclearVisual && !inWater && level() instanceof ServerLevel serverLevel) {
            // 地形结算后只采样一次，音效由核爆事件负责。水下爆炸不建立火场。
            RVP_NapalmAreas.spawnNuclear(serverLevel, pos, resolvedRadius, getOwner(), this);
        } else if (napalmEnabled && level() instanceof ServerLevel serverLevel) {
            // 爆炸只创建一次火场，使用已结算的实际半径及地面。
            RVP_NapalmAreas.spawn(serverLevel, pos, resolvedRadius, napalm, explosionDamageFactor,
                    getOwner(), this, detonateData.getExplosionData().getExplosionSound());
        }
        // 爆炸药水效果（2026-09-22）：explosion_data.potion_effects，对杀伤半径内全体
        // LivingEntity（含载具乘员——乘员作为独立实体按各自离爆心距离判定）施加，
        // 时长线性衰减：爆心满时长 → 半径边缘 0。只随杀伤爆炸施加一次（地形爆炸 A 的
        // hurt 已被跳过，且本调用不依赖爆炸事件，双爆炸场景天然只走一次）。
        // 注意父类 explosion 字段声明为本体 Explosion，取子类 RVP_Explosion 的新 getter 须走 config。
        if (!level().isClientSide() && level() instanceof ServerLevel serverLevel) {
            RVP_WeaponData potionConfig = resolveWeaponConfig();
            RVP_HitPotionEffectService.applyForExplosion(serverLevel, pos, radius,
                    potionConfig == null ? java.util.List.of() : potionConfig.getExplosionData().getPotionEffects(),
                    getOwner(), shooterVehicle);
        }
        if (!resolvedSuppressNative && level() instanceof ServerLevel serverLevel && rvpData != null) {
            RVP_ProjectileParticleEffects.spawnExplosion(
                    serverLevel, pos, rvpData.getEffectsData(), radius);
        }
        // 机制二B：非直击爆炸 — 对爆炸范围内的其他载具按距离衰减破坏 ERA
        if (!level().isClientSide() && radius > 5f) {
            double half = radius;
            AABB eraBox = new AABB(
                    pos.x - half, pos.y - half, pos.z - half,
                    pos.x + half, pos.y + half, pos.z + half);
            for (AbstractVehicle v : level().getEntitiesOfClass(AbstractVehicle.class, eraBox)) {
                if (v.isDestroyed() || directHitVehicleIds.contains(v.getId())) {
                    continue;
                }
                RVP_VehicleHitboxFactorManager.destroyModulesByExplosionRadius(
                        v, radius, pos, false, getOwner(), this);
            }
            directHitVehicleIds.clear();
        }
        // 爆炸波及命中包补发：blastTargets 已在爆炸结算前快照（含被本爆秒杀的载具），
        // 结算后一律按距离衰减补发（客户端把直击与爆炸伤害短时间累积）。
        if (!blastTargets.isEmpty()) {
            for (AbstractVehicle v : blastTargets) {
                double dist = v.position().distanceTo(pos);
                // 直击载具不受半径截断（与伤害侧一致）：锚点在半径外也要补发，否则面板少算爆炸伤害
                if (dist > radius && !directHitIdsForReport.contains(v.getId())) {
                    continue;
                }
                Float healthBefore = blastHealthBefore.get(v.getId());
                // ⚠️ 被本发爆炸击毁的载具不能直接做血量差：本体 AbstractVehicle.setDestroyed()
                // （AbstractVehicle:1429-1433）会把血量重置为满血用于残骸表现，差值变负数后被下面的
                // >0 过滤掉 ⇒ RVP 命中包不发 ⇒ 客户端只剩本体 ServerHitVehicleEvent ⇒ 展板回退本体样式
                // （2026-10-25 实测：非直击击毁时显示本体展板）。销毁状态一律按 0 血计算。
                float healthAfter = v.isDestroyed() ? 0f : v.getHealth();
                float boomDamage = healthBefore != null
                        ? healthBefore - healthAfter
                        : (float) (resolvedDamage * (1.0 - 0.5 * dist / radius));
                if (!(boomDamage > 0f) || !Float.isFinite(boomDamage)) {
                    continue;
                }
                // 命中位置用爆炸中心 pos：客户端在“离车体一定距离”的爆炸中心渲染弹体/红圈/破片
                sendHitIndicator(v, pos, boomDamage, explosion.radius);
            }
        }
        // 调用本项目爆炸殉爆队列：任意 RVP 弹体在服务端真实爆炸结算后，
        // 将其实际爆炸半径内其他已部署待发且开启 chain_detonation 的 RVP_BombEntity 入队，
        // 延迟 2 Tick 后连锁起爆。
        scheduleDeployedBombChainReaction(pos, radius);
    }

    /**
     * 爆炸殉爆扫描入口：本弹在服务端世界完成带爆炸的真实爆炸结算后，
     * 把本次爆炸实际半径内的其他已部署待发弹交给殉爆队列；不限制弹药类型与自身开关。
     */
    private void scheduleDeployedBombChainReaction(Vec3 pos, float radius) {
        if (!(level() instanceof ServerLevel serverLevel)) {
            return;
        }
        // 调用本项目爆炸殉爆队列：按 resolveDetonationRadius 得到的本次实际半径入队，2 Tick 后再次确认并起爆。
        RVP_DeployedBombChain.onExplosion(serverLevel, this, pos, radius);
    }

    /**
     * 向射手本人发送 RVP 命中提示包（直击/近炸/爆炸波及统一出口）。
     * 命中位置用爆炸中心 pos：客户端在“离车体一定距离”的爆炸中心渲染弹体/红圈/破片，
     * 命中向量为冲击波方向（爆炸点 → 载具），客户端红线沿其反方向指向爆炸点。
     */
    private void sendHitIndicator(Entity target, Vec3 pos, float damage, float explosionRadius) {
        if (target == null || target.level().isClientSide() || !(damage > 0f)) {
            return;
        }
        if (!(getOwner() instanceof ServerPlayer shooter)) {
            return;
        }
        if (target instanceof AbstractVehicle v
                && !RVP_VehicleHitboxFactorManager.INSTANCE.isHitIndicatorRvpEnabled(v)) {
            return;
        }
        Vec3 boomVec = target.position().subtract(pos);
        Vec3 hitVector = boomVec.lengthSqr() > 1.0E-6 ? boomVec.normalize() : Vec3.ZERO;
        ResourceLocation weaponId = getWeaponId();
        RVP_Network.CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> shooter),
                org.ywzj.rvp.replay.RVP_HitReplayRecorder.attach(S2CRvpHitIndicator.create(target.getId(), pos, hitVector, damage, "", "",
                        weaponId == null ? null : weaponId.toString(),
                        target.position(),
                        target instanceof AbstractVehicle tv && tv.getDisplayId() != null
                                ? tv.getDisplayId().toString() : null,
                        explosionRadius), shooter, target, this));
    }

    protected void detonateFuseAt(Vec3 pos, FuseDetonation kind) {
        detonateFuseAt(pos, kind, null);
    }

    protected void detonateFuseAt(Vec3 pos, FuseDetonation kind, @Nullable Entity proximityTarget) {
        RVP_ProjectileLifecycleDebug.noteEvent(this,
                RVP_ProjectileLifecycleDebug.Event.FUSE,
                () -> "type=" + kind
                        + " position=" + RVP_ProjectileLifecycleDebug.formatVec(pos)
                        + " proximityTarget=" + RVP_ProjectileLifecycleDebug.formatEntity(proximityTarget));
        if (trySubmunitionTrigger(RVP_EnumSubmunitionTrigger.ON_FUSE, pos, null)) {
            discard();
            return;
        }
        Entity resolvedProximityTarget = kind == FuseDetonation.PROXIMITY
                ? ywzj_rvp$resolveProximityDamageTarget(proximityTarget)
                : proximityTarget;
        boolean hadGuaranteedDamage = false;
        if (kind == FuseDetonation.PROXIMITY && resolvedProximityTarget != null && rvpData != null) {
            if (resolvedProximityTarget instanceof AmmoEntity) {
                // 弹药实体逻辑不变：近炸触发后强制将其引爆/销毁（防空拦截敌方导弹）
                if (resolvedProximityTarget instanceof RVP_BaseBullet targetBullet) {
                    targetBullet.rvp$detonateByAps();
                } else if (resolvedProximityTarget instanceof AmmoEntity targetAmmo) {
                    targetAmmo.discard();
                }
                // 调用饰品烟花管理器：防空弹近炸成功拦截敌方弹药，为发射载具广播一枚小烟花。
                RVP_OrnamentFireworkManager.trigger(getShooterVehicle());
            } else if (!directHitIds.contains(resolvedProximityTarget.getId())
                    && !proximityDamagedIds.contains(resolvedProximityTarget.getId())) {
                // 非弹药实体：直击与近炸互斥，同一目标不叠加第二次伤害。
                // 强制对触发近炸的目标造成全额爆炸伤害，不依赖 RVP_VehicleExplosion 距离衰减
                // （修复高速目标炸不到的 bug）；触发即全额，目标随后逃出范围也照样扣满。
                float guaranteed = rvpData.getProximityFuseDirectDamage();
                if (guaranteed <= 0f) {
                    guaranteed = rvpData.resolveProximityFuseExplosionDamage();
                }
                if (guaranteed <= 0f && explosion != null) {
                    guaranteed = explosion.damage;
                }
                if (RVP_RadarContactHelper.triggerHbmMissileFuze(resolvedProximityTarget, pos)) {
                    hadGuaranteedDamage = true;
                } else if (guaranteed > 0f) {
                    guaranteed = RVP_DamageApplier.applyScaled(guaranteed, resolvedProximityTarget, rvpData);
                    // [RVP] 墙后衰减：近炸直伤直接 hurt、绕过 RVP_VehicleExplosion，必须在这里单独乘一次。
                    guaranteed *= RVP_ExplosionWallOcclusion.factorFor(level(), pos, resolvedProximityTarget, getDeltaMovement());
                    DamageSource source = AllDamageTypes.Sources.explosion(
                            level().registryAccess(), this, getOwner(), pos);
                    // 标记近炸伤害结算窗口：resolvedProximityTarget.hurt 会走本体 DamageSystem.hurt
                    // post HitVehicleEvent，监听器窗口内跳过，避免与下方 sendHitIndicator 重复。
                    RVP_HitVehicleListener.enterRvpDamage();
                    try {
                        resolvedProximityTarget.hurt(source, guaranteed);
                    } finally {
                        RVP_HitVehicleListener.exitRvpDamage();
                    }
                    proximityDamagedIds.add(resolvedProximityTarget.getId());
                    hadGuaranteedDamage = true;
                    // RVP 命中提示：近炸目标独立补发爆炸命中包。
                    // 近炸触发距离可能超过爆炸半径，爆炸波及循环会跳过它，否则客户端
                    // 只收到本体命中包（DamageSystem 触发）而“退化成原版命中”。
                    sendHitIndicator(resolvedProximityTarget, pos, guaranteed,
                            explosion != null && explosion.explode ? explosion.radius : 0f);
                }
            }
        }
        // 已吃全额近炸的目标排除在 RVP_VehicleExplosion 之外，避免二次伤害
        Entity exclude = hadGuaranteedDamage ? resolvedProximityTarget : null;
        // 近炸也要把解析后的空中目标和引爆瞬间速度传给视觉链，复用实体直击的碎片与白烟拖尾。
        // 调用本项目视觉发布链的目的：近炸伤害与视觉事件保持同一次引爆，不让近炸退化为只有爆炸的路径。
        Entity impactTarget = kind == FuseDetonation.PROXIMITY ? resolvedProximityTarget : null;
        Vec3 impactVelocity = kind == FuseDetonation.PROXIMITY ? getDeltaMovement() : null;
        if (rvpData == null) {
            triggerExplosion(pos, FuseDetonation.NORMAL, exclude, impactTarget, impactVelocity);
            discard();
            return;
        }
        org.ywzj.rvp.weapon.data.RVP_DetonateData detonate = rvpData.getDetonateData();
        boolean applyDispenser = shouldApplyDispenser() && !dispenserOnlyImpact();
        if (detonate.isEffectsBeforeExplosion()) {
            if (applyDispenser) {
                applyDispenserAt(pos, lastBlockHit);
            }
            applyDetonateAt(pos, null, false);
            triggerExplosion(pos, kind, exclude, impactTarget, impactVelocity);
        } else {
            triggerExplosion(pos, kind, exclude, impactTarget, impactVelocity);
            if (applyDispenser) {
                applyDispenserAt(pos, lastBlockHit);
            }
            applyDetonateAt(pos, null, false);
        }
        discard();
    }

    @Nullable
    private Entity ywzj_rvp$resolveProximityDamageTarget(@Nullable Entity target) {
        Entity resolved = ywzj_rvp$resolveCollisionRoot(target);
        if (resolved == null || !resolved.isAlive()) {
            return null;
        }
        return canDamageEntity(resolved) ? resolved : null;
    }

    protected void explodeAndDiscard(Vec3 pos) {
        if (dispenserOnlyImpact()) {
            applyDispenserAt(pos, lastBlockHit);
            discard();
            return;
        }
        // 调用统一引爆链；是否空中起爆由发布端按爆心离地高度判定。
        detonateFuseAt(pos, FuseDetonation.NORMAL);
    }

    public void rvp$detonateByAps() {
        // 已部署（待发）炸弹不参与 APS/弹间硬杀伤拦截：仅允许外部遥控、部署接近触发或寿命到期起爆。
        if (this instanceof RVP_BombEntity bomb && bomb.rvp$isDeployed()) {
            return;
        }
        Vec3 pos = position();
        // [RVP] APS / 弹间硬杀伤拦截的子弹药释放（2026-11-06 用户定版）：母弹引爆前先触发
        // on_aps_intercept 释放方案——子体沿用 referenceAim（母弹当前速度方向）并继承速度，
        // 因此母弹被拦截后子弹药仍沿原弹道继续飞行；无此触发条件时行为与原逻辑一致。
        trySubmunitionTrigger(RVP_EnumSubmunitionTrigger.ON_APS_INTERCEPT, pos, pos);
        RVP_WeaponData config = resolveWeaponConfig();
        // 调用六参入口并显式标记空中起爆：APS 拦截发生在弹体飞行途中，属于空中爆炸。
        if (config == null) {
            triggerExplosion(pos, FuseDetonation.NORMAL, null);
            discard();
            return;
        }
        org.ywzj.rvp.weapon.data.RVP_DetonateData detonate = config.getDetonateData();
        if (detonate.isEffectsBeforeExplosion()) {
            applyDetonateAt(pos, null, false);
            triggerExplosion(pos, FuseDetonation.NORMAL, null);
        } else {
            triggerExplosion(pos, FuseDetonation.NORMAL, null);
            applyDetonateAt(pos, null, false);
        }
        discard();
    }

    protected boolean shouldApplyDispenser() {
        if (rvpData == null) {
            return false;
        }
        RVP_DispenserPayloadData payload = rvpData.getDispenserData();
        return payload.hasItem() && payload.isPlaceOnImpact();
    }

    /**
     * {@code rvp:dispenser} with {@code dispenser_data} places items only (no explosion/detonate chain).
     */
    protected boolean dispenserOnlyImpact() {
        return shouldApplyDispenser() && weaponKind == RVP_EnumWeaponKind.DISPENSER;
    }

    protected int applyDispenserAt(Vec3 pos, @Nullable BlockHitResult blockHit) {
        if (level().isClientSide() || rvpData == null || !shouldApplyDispenser()) {
            return 0;
        }
        if (!(level() instanceof ServerLevel serverLevel)) {
            return 0;
        }
        RVP_DispenserPayloadData payload = rvpData.getDispenserData();
        int placed;
        if (blockHit != null) {
            placed = RVP_DispenserPlacement.placeAtHit(serverLevel, blockHit, payload, getOwner());
        } else {
            placed = RVP_DispenserPlacement.placeAtPosition(serverLevel, pos, payload, getOwner(), lastBlockHit);
        }
        int placedCount = placed;
        RVP_ProjectileLifecycleDebug.noteEvent(this,
                RVP_ProjectileLifecycleDebug.Event.DISPENSER,
                () -> "position=" + RVP_ProjectileLifecycleDebug.formatVec(pos)
                        + " blockHit=" + (blockHit != null)
                        + " placed=" + placedCount);
        return placed;
    }

    public void applyRotationFromVelocity(Vec3 velocity) {
        RVP_ProjectileMotion.applyRotationFromVelocity(this, velocity);
    }

    void applyCannonFacingFromVelocity(Vec3 velocity, boolean lerp) {
        if (velocity.lengthSqr() <= 1.0E-8) {
            return;
        }
        double horizontal = velocity.horizontalDistance();
        float targetYRot = (float) Math.toDegrees(Mth.atan2(velocity.x, velocity.z));
        float targetXRot = (float) Math.toDegrees(Mth.atan2(velocity.y, horizontal));
        if (!lerp) {
            setYRot(targetYRot);
            setXRot(targetXRot);
            return;
        }
        if (xRotO == 0.0F && yRotO == 0.0F) {
            yRotO = targetYRot;
            xRotO = targetXRot;
        }
        setYRot(targetYRot);
        setXRot(targetXRot);
        setXRot(lerpRotation(xRotO, getXRot()));
        setYRot(lerpRotation(yRotO, getYRot()));
    }

    void applySpawnAimRot(AimRot aim) {
        setYRot(aim.yRot());
        setXRot(aim.xRot());
    }

    protected Vec3 aimPoint(Entity entity) {
        // [RVP] §46（2026-10-01 用户定版）：载具目标 = 最大体积 OBB 中心（长/斜载具不再瞄
        // 悬空的 AABB 中心）；其余实体保持 position+半高旧口径（零回归）。
        Vec3 fallback = entity.position().add(0, entity.getBbHeight() * 0.5, 0);
        // [RVP] §49（2026-11-01 用户定版）：红外族（IR/AIR）改锁点——舰船仍锁最大 OBB，
        // 其余目标按 (本弹 ID, 目标 UUID) 种子固定抽一块 OBB；记忆点/惯性点随之同源。
        if (activeSourceType == RVP_EnumGuidanceType.IR || activeSourceType == RVP_EnumGuidanceType.AIR) {
            return org.ywzj.rvp.util.RVP_AimPointResolver.resolveIrLockPoint(entity,
                    org.ywzj.rvp.util.RVP_AimPointResolver.lockSeed(getId(), entity), fallback);
        }
        return org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(entity, fallback);
    }

    /** 从普通弹体的生成包恢复碰撞过滤所需的发射载具身份。 */
    protected final void restoreSpawnShooterVehicle(int entityId) {
        syncedShooterVehicleId = entityId > 0 ? entityId : -1;
        // 调用与远距快照相同的实体解析，载具尚未可见时保留 ID 供预测过滤。
        resolveRemoteRefs();
    }

    private void resolveRemoteRefs() {
        if (remoteOwnerId >= 0) {
            Entity owner = level().getEntity(remoteOwnerId);
            if (owner != null) {
                setOwner(owner);
            }
        }
        if (syncedShooterVehicleId >= 0) {
            Entity entity = level().getEntity(syncedShooterVehicleId);
            if (entity instanceof AbstractVehicle vehicle) {
                shooterVehicle = vehicle;
                this.vehicle = vehicle;
            }
        }
    }

    private static void writeRemoteVec3(CompoundTag data, String key, @Nullable Vec3 vec) {
        if (vec == null) {
            return;
        }
        CompoundTag tag = new CompoundTag();
        tag.putDouble("x", vec.x);
        tag.putDouble("y", vec.y);
        tag.putDouble("z", vec.z);
        data.put(key, tag);
    }

    @Nullable
    private static Vec3 readRemoteVec3(CompoundTag data, String key) {
        if (!data.contains(key, CompoundTag.TAG_COMPOUND)) {
            return null;
        }
        CompoundTag tag = data.getCompound(key);
        return new Vec3(tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z"));
    }

    protected void spawnTrailParticles() {
        boolean motorBurning = isMotorBurning();
        RVP_WeaponData config = resolveWeaponConfig();
        RVP_EffectsData effects = config != null ? config.getEffectsData() : new RVP_EffectsData();
        // 目的：发射段贴地烟浪须在燃烧期门控之前执行——冷发射弹点火前（弹射气体）也冲刷地面
        spawnLaunchWash(effects, motorBurning);
        // 观瞄伪装期内跳过客户端本地尾迹：粒子生成在真实弹道位置，会出卖炮口伪装
        if (sightDisguiseRenderOffset != null && tickCount < sightDisguiseTicks) {
            // 调用体积烟断链，观瞄伪装结束后不能把隐藏期间的路径重新补成一条烟线。
            stopRocketVolumeTrail(effects);
            trailMotorBurningO = false;
            return;
        }
        // 目的：导弹沿用原生尾迹链路；普通火箭只有在 effects_data 明确配置自定义尾迹时才接入，
        // 避免未配置的其他火箭弹被意外改变。不按武器 ID 分支。
        boolean missileNativeTrail = this instanceof RVP_MissileEntity
                || (this instanceof RVP_RocketEntity
                && (effects.hasMissileNativeTrailParticleOverride()
                || effects.hasMissileNativeTrailParticleStyle()));
        if (missileNativeTrail) {
            // 调用导弹尾迹入口，原生尾迹与原版烟共用同一个弹尾点。
            spawnMissileTrailParticles(config, effects, motorBurning);
            return;
        }
        if (!motorBurning) {
            // 调用体积烟断链，燃尽不再排烟，但已经生成的烟段继续按自身寿命消散。
            stopRocketVolumeTrail(effects);
            trailMotorBurningO = false;
            return;
        }

        Vec3 pos = this.position().add(this.getLookAngle().scale(-3));
        if (!trailMotorBurningO || trailParticleTickO != getFlightTickCount() - 1) {
            particlePosO = pos;
        } else if (particlePosO == null) {
            particlePosO = pos;
        }
        Vec3 step = pos.subtract(particlePosO);
        double dist = step.length();
        String configured = config != null ? effects.getTrajectoryParticle() : "";
        ParticleOptions primary = resolveParticle(configured, ParticleTypes.CAMPFIRE_SIGNAL_SMOKE);
        if (primary != null) {
            // 先按原间距申请，再沿整段均匀布点。
            int requested = 1 + (int) Math.min(Integer.MAX_VALUE - 1D, dist / 0.5D);
            int count = RVP_ClientActionsAccess.trailSamples(getId(), pos, primary, false, requested);
            // 只为已知原版烟、火补偿面积，第三方粒子保留自己的缩放逻辑和添加入口。
            boolean smoke = primary == ParticleTypes.CAMPFIRE_SIGNAL_SMOKE || primary == ParticleTypes.CAMPFIRE_COSY_SMOKE;
            float size = primary == ParticleTypes.FLAME || smoke
                    ? RVP_TrailSampling.size(count, requested, smoke ? 1.36f : 1.46f) : 1;
            for (int i = 0; i < count; i++) {
                // 减量时不同弹药错开采样，避免同刻多条轨迹对齐成断续的烟团。
                double u = RVP_TrailSampling.fraction(getId(), i, count, requested);
                double px = particlePosO.x + step.x * u, py = particlePosO.y + step.y * u, pz = particlePosO.z + step.z * u;
                if (size > 1) {
                    // 沿用现有客户端桥的原版粒子创建与缩放，仍使用原版材质和寿命。
                    RVP_ClientActionsAccess.addScaledParticle(primary, px, py, pz, size);
                } else {
                    level().addParticle(primary, true, px, py, pz, 0.0D, 0.0D, 0.0D);
                }
            }
        }
        // 复用上方弹药配置判断动力类型，保留弹头附近原有隔刻的火焰和烟。
        if (config != null && config.usesPropulsion() && getFlightTickCount() % 2 == 0) {
            level().addParticle(ParticleTypes.FLAME, true,
                    getX(), getY(), getZ(),
                    -getDeltaMovement().x * 0.02, -getDeltaMovement().y * 0.02, -getDeltaMovement().z * 0.02);
            level().addParticle(ParticleTypes.CAMPFIRE_COSY_SMOKE, true,
                    getX(), getY(), getZ(),
                    -getDeltaMovement().x * 0.01, 0.05, -getDeltaMovement().z * 0.01);
        }
        particlePosO = pos;
        trailParticleTickO = getFlightTickCount();
        trailMotorBurningO = true;
    }

    /**
     * 客户端本地补渲轨迹粒子：用 force=true 绕过原版 LevelRenderer 对非强制粒子的
     * 1024²（32格）距离裁剪，使显式配置了 trajectory_particle 的子弹（如 TOW-2B EFP 的
     * minecraft:flame）在远距离也可见。
     *
     * <p>仅当 effects_data.trajectory_particle 显式配置时生效，避免改变未配置轨迹粒子的
     * 普通机炮/机枪弹的既有视觉。节奏与量级对齐服务端 {@link #broadcastTrailParticles()}。</p>
     */
    protected void spawnClientLocalTrailParticles() {
        if (!level().isClientSide()) {
            return;
        }
        RVP_WeaponData config = resolveWeaponConfig();
        if (config == null) {
            return;
        }
        String configured = config.getEffectsData().getTrajectoryParticle();
        ParticleOptions primary = resolveParticle(configured, null);
        if (primary == null) {
            return;
        }
        // 同一弹同一刻只算一次瞄准修正，客户端按当前齐射负载决定补渲点数。
        Vec3 visualPos = position().add(rvp$getSightDisguiseVisualOffset(0.0f));
        int count = RVP_ClientActionsAccess.trailSamples(getId(), visualPos, primary, false, 2);
        for (int i = 0; i < count; i++) {
            level().addParticle(primary, true,
                    visualPos.x, visualPos.y, visualPos.z,
                    level().random.nextGaussian() * 0.1D,
                    level().random.nextGaussian() * 0.1D,
                    level().random.nextGaussian() * 0.1D);
        }
    }

    /** 停止生成时只清理未来连接，使用既有客户端桥传零尺寸，不让公共实体加载渲染类。 */
    private void stopRocketVolumeTrail(RVP_EffectsData effects) {
        if (effects.isMissileNativeTrailRocketFlame()
                && org.ywzj.rvp.weapon.visual.RVP_RocketTrailParameters.volumeEnabled()) {
            // 调用客户端尾烟入口的零尺寸语义，客户端断链，专用服务端为空操作。
            RVP_ClientActionsAccess.addRocketVolumeTrail(this, this.position(), Vec3.ZERO, 0, 0);
        }
    }

    /** 用画面插值的起点计算一次弹尾，供两路客户端尾烟共用。 */
    private void spawnMissileTrailParticles(@Nullable RVP_WeaponData config, RVP_EffectsData effects,
                                           boolean motorBurning) {
        // 读取本项目尾迹风格和偏移配置，保留各风格的尾部距离。
        boolean rocketFlameStyle = effects.isMissileNativeTrailRocketFlame();
        float configuredOffset = effects.getMissileNativeTrailOffset();
        // 调用本项目运行时调参入口：仅对 rvp_rocket_flame 覆盖尾迹生成点偏移，其他风格保持原配置。
        double trailOffset = rocketFlameStyle
                ? RVP_RocketFlameRuntimeTuning.resolveOffset(configuredOffset) : configuredOffset;
        // 同时取上一刻的位置和朝向，避免首个位置包推进后，烟先于画面里的弹体向前跳。
        Vec3 exhaust = getViewVector(0.0F).scale(-1.0D);
        Vec3 pos = getPosition(0.0F).add(exhaust.scale(trailOffset));

        // 调用共用风格判断，保留原版粒子的独立配置，即使原生尾迹关闭也可排烟。
        if (this instanceof RVP_MissileEntity && config != null && !hasEnabledNativeTrailStyle(effects)) {
            // 调用原版尾迹入口，按武器推进配置保留补充烟和焰的生成条件。
            spawnVanillaMissileTrail(effects, pos, motorBurning, config.usesPropulsion());
        }
        // 调用本项目尾迹开关，按燃烧期及运行时调参决定是否继续生成原生尾迹。
        if (!motorBurning || !effects.isMissileNativeTrailEnabled()
                || (rocketFlameStyle && !RVP_RocketFlameRuntimeTuning.resolveEnabled(true))) {
            // 调用体积烟断链，燃尽或关闭期间的路径不在恢复时补画。
            stopRocketVolumeTrail(effects);
            trailMotorBurningO = false;
            return;
        }
        // 调用原生尾迹入口，让补点、体积烟和粒子初速使用同一尾部位姿。
        spawnMissileNativeTrailParticles(effects, rocketFlameStyle, pos, exhaust);
    }

    /** 原生尾迹已启用且指定风格时，省去原版补充烟和焰。 */
    private static boolean hasEnabledNativeTrailStyle(RVP_EffectsData effects) {
        // 调用本项目效果配置查询，由客户端出烟与服务端命中补渲共用。
        return effects.isMissileNativeTrailEnabled() && effects.hasMissileNativeTrailParticleStyle();
    }

    /** 将原先由服务端广播的导弹原版粒子生成在客户端的弹尾点。 */
    private void spawnVanillaMissileTrail(RVP_EffectsData effects, Vec3 pos, boolean motorBurning,
                                          boolean motorPropulsion) {
        if (motorPropulsion && !motorBurning) {
            return;
        }
        // 调用本项目粒子解析，沿用 trajectory_particle 的类型、默认粒子和 none 语义。
        ParticleOptions primary = resolveParticle(effects.getTrajectoryParticle(), ParticleTypes.LARGE_SMOKE);
        if (primary != null) {
            // 调用原版粒子散布入口，沿用原广播每刻三颗烟的数量、散布和初速。
            spawnVanillaTrailBurst(primary, pos, 3, 0.1D, 0.01D);
        }
        if (motorPropulsion && effects.isMissileNativeTrailExtraFlameEnabled()) {
            // 调用同一个粒子散布入口，推进类导弹在燃烧时每刻额外生成一颗原版火焰。
            spawnVanillaTrailBurst(ParticleTypes.FLAME, pos, 1, 0.03D, 0.002D);
        }
    }

    /** 复用原版粒子包的高斯散布与速度，经世界粒子入口保留距离裁剪和 TV 视角屏蔽。 */
    private void spawnVanillaTrailBurst(ParticleOptions particle, Vec3 pos, int count, double spread, double speed) {
        Level clientLevel = level();
        RandomSource random = clientLevel.random;
        // 在六次高斯采样之前分配原版导弹烟火的名额。
        count = RVP_ClientActionsAccess.trailSamples(getId(), pos, particle, false, count);
        for (int i = 0; i < count; i++) {
            clientLevel.addParticle(particle, false,
                    pos.x + random.nextGaussian() * spread,
                    pos.y + random.nextGaussian() * spread,
                    pos.z + random.nextGaussian() * spread,
                    random.nextGaussian() * speed, random.nextGaussian() * speed, random.nextGaussian() * speed);
        }
    }

    private void spawnMissileNativeTrailParticles(RVP_EffectsData effects, boolean rocketFlameStyle,
                                                 Vec3 pos, Vec3 exhaust) {
        // 读取本项目尾迹风格，选择原生烟粒子的构造方式。
        boolean rvpSmokeStyle = effects.isMissileNativeTrailRvpSmoke();
        boolean keroseneBlackStyle = effects.isMissileNativeTrailKeroseneBlackSmoke();
        if (!trailMotorBurningO || trailParticleTickO != getFlightTickCount() - 1 || particlePosO == null) {
            particlePosO = pos;
        }
        ParticleOptions primary = resolveParticle(
                effects.hasMissileNativeTrailParticleOverride() ? effects.getMissileNativeTrailParticle() : "",
                ParticleTypes.CAMPFIRE_SIGNAL_SMOKE
        );
        // 目的：rvp_smoke/rvp_rocket_flame/rvp_kerosene_black_smoke 风格下粒子来源是自定义粒子构造，不依赖
        // 原版粒子类型，故此时即使 missile_native_trail_particle 配成 none（primary 为 null）也应继续生成。
        // HITL 屏蔽（2026-09-19 回归修复）：HBM 风格尾迹经 particleEngine.add 直通粒子引擎，
        // 绕过了 ClientLevel.addParticle 的 HITL 拦截 Mixin，TV 导弹视角会看见自身尾焰——
        // 生成前经桥查询激活导弹屏蔽半径（修复回归）。
        if (RVP_ClientActionsAccess.shouldSuppressTrailParticleNearHitlMissile(pos.x, pos.y, pos.z)) {
            // 调用体积烟断链，从 TV 相机切回后不补出被屏蔽期间的烟。
            stopRocketVolumeTrail(effects);
            particlePosO = pos;
            trailParticleTickO = getFlightTickCount();
            return;
        }
        if (rocketFlameStyle && org.ywzj.rvp.weapon.visual.RVP_RocketTrailParameters.volumeEnabled()) {
            // 调用既有尺寸/发射段加粗解析，将同一个 rvp_rocket_flame 配置交给新的世界烟段通道。
            float volumeScale = RVP_RocketFlameRuntimeTuning.resolveParticleScale(effects.getMissileNativeTrailParticleScale())
                    * resolveLaunchBoostFactor(effects);
            // 调用双端安全桥；公共弹体不引用客户端管理器或显卡类型，且不进入旧逐颗粒子补点循环。
            RVP_ClientActionsAccess.addRocketVolumeTrail(this, pos, exhaust,
                    volumeScale, ticksUntilMotorStopsBurning());
            particlePosO = pos;
            trailParticleTickO = getFlightTickCount();
            trailMotorBurningO = true;
            return;
        }
        if (rocketFlameStyle && !org.ywzj.rvp.weapon.visual.RVP_RocketTrailParameters.originalParticlesEnabled()) {
            return;
        }
        int configuredSpawnInterval = effects.getMissileNativeTrailSpawnIntervalTick();
        // 调用本项目运行时调参入口：仅对 rvp_rocket_flame 覆盖路径采样和生成频率。
        int spawnInterval = rocketFlameStyle
                ? RVP_RocketFlameRuntimeTuning.resolveSpawnInterval(configuredSpawnInterval)
                : configuredSpawnInterval;
        if ((rvpSmokeStyle || rocketFlameStyle || keroseneBlackStyle || primary != null) && getFlightTickCount() % spawnInterval == 0) {
            Vec3 posO = particlePosO == null ? pos : particlePosO;
            Vec3 step = pos.subtract(posO);
            double dist = step.length();
            double configuredStep = effects.getMissileNativeTrailStep();
            // 调用本项目运行时调参入口：运行时步长覆盖只改变火箭凝结云的采样间距。
            double segmentStep = rocketFlameStyle
                    ? RVP_RocketFlameRuntimeTuning.resolveStep((float) configuredStep) : configuredStep;
            int baseSegments = (int) (dist / segmentStep);
            float configuredDensityScale = effects.getMissileNativeTrailDensityScale();
            // 调用本项目运行时调参入口：运行时密度覆盖只改变火箭凝结云的粒子数量。
            float densityScale = rocketFlameStyle
                    ? RVP_RocketFlameRuntimeTuning.resolveDensityScale(configuredDensityScale)
                    : configuredDensityScale;
            // 自定义尾焰独立于原版烟火。即使没有名额，仍在下方推进采样起点，避免恢复时追补一整段。
            int requested = densityScale <= 0f ? 0
                    : 1 + Math.min(Integer.MAX_VALUE - 1, Math.max(0, Math.round(baseSegments * densityScale)));
            int segments = RVP_ClientActionsAccess.trailSamples(getId(), pos, primary,
                    rocketFlameStyle || rvpSmokeStyle || keroseneBlackStyle, requested) - 1;
            if (segments >= 0) {
                // 目的：尾迹观感可配（effects_data.missile_native_trail_particle_style + _particle_scale）。
                // vanilla：经客户端桥缩放原版粒子渲染尺寸；rvp_smoke：直接构造 MCHR 风格翻滚烟团；
                // rvp_rocket_flame：HBM 风格火箭尾焰·固体发动机凝结云款（先火后烟膨胀柱，初速沿弹轴
                // 反方向喷出）；rvp_kerosene_black_smoke：液氧煤油黑烟技术储备款（09-19 前原始观感）。
                // 服务端无粒子渲染管线（桥为 NOOP），本方法本就只在客户端实体 Tick 中调用。
                float configuredParticleScale = effects.getMissileNativeTrailParticleScale();
                // 调用本项目运行时调参入口：运行时尺寸覆盖同步作用于空中尾迹和本地发射烟浪。
                float particleScale = rocketFlameStyle
                        ? RVP_RocketFlameRuntimeTuning.resolveParticleScale(configuredParticleScale)
                        : configuredParticleScale;
                // 将剩余燃烧时长传给凝结云，粒子侧在总寿命上限内分配保持和淡出。
                int holdTicks = rocketFlameStyle ? ticksUntilMotorStopsBurning() : 0;
                // 目的：凝结云时长三项按武器 JSON 配置（2026-10-30 M142 需求）——保持期保底 /
                // 淡出基础 / 淡出随机会直接影响单个烟粒子的总寿命（此前只有代码默认
                // 108 + 120~180t ≈ 11~14 秒，火箭类尾迹过长过浓）。未配置传 -1 回落默认。
                int trailHoldMinTicks = rocketFlameStyle
                        ? effects.getMissileNativeTrailHoldMinTicks() : -1;
                int trailFadeTicks = rocketFlameStyle ? effects.getMissileNativeTrailFadeTicks() : -1;
                int trailFadeRandomTicks = rocketFlameStyle
                        ? effects.getMissileNativeTrailFadeRandomTicks() : -1;
                // alpha 保持期占寿命比例：总寿命与"浓多久"解耦，解决缩短寿命后浓烟仍挂满保持期的问题。
                float trailAlphaHoldRatio = rocketFlameStyle
                        ? effects.getMissileNativeTrailAlphaHoldRatio() : -1f;
                // 目的：发射段烟柱加粗（effects_data.missile_native_trail_launch_boost）——
                // 在一级燃烧窗口（motorBurnEndTick = 点火延迟 + 一级燃烧时长，随生成数据包同步）
                // 内随飞行进度线性回落到 1.0，发射时全额加粗、一级燃尽恢复常规粗细，平滑无突变
                particleScale *= resolveLaunchBoostFactor(effects);
                // 多层尾焰只做小幅宽度补偿，维持原本随寿命增长的半宽曲线。
                if (rocketFlameStyle) particleScale *= RVP_TrailSampling.size(segments + 1, requested, 1.13f);
                // HBM 风格粒子沿同一弹尾方向喷出，粒子自身随阻尼 0.91/tick 后抛。
                for (int i = 0; i <= segments; i++) {
                    // 插值只用标量，避免按层发射时每个采样都创建方向和位置向量。
                    double u = RVP_TrailSampling.fraction(getId(), i, segments + 1, requested);
                    double px = posO.x + step.x * u, py = posO.y + step.y * u, pz = posO.z + step.z * u;
                    if (rocketFlameStyle) {
                        RVP_ClientActionsAccess.addRocketFlameTrailParticle(
                                px, py, pz,
                                exhaust.x, exhaust.y, exhaust.z, particleScale, holdTicks,
                                trailHoldMinTicks, trailFadeTicks, trailFadeRandomTicks,
                                trailAlphaHoldRatio);
                    } else if (keroseneBlackStyle) {
                        RVP_ClientActionsAccess.addKeroseneBlackSmokeTrailParticle(
                                px, py, pz,
                                exhaust.x, exhaust.y, exhaust.z, particleScale);
                    } else if (rvpSmokeStyle) {
                        RVP_ClientActionsAccess.addTrailSmokeParticle(
                                px, py, pz, particleScale);
                    } else {
                        RVP_ClientActionsAccess.addScaledParticle(primary,
                                px, py, pz, particleScale);
                    }
                }
            }
        }
        // 目的：发射段贴地烟浪已前置到 spawnLaunchWash（含冷发射弹射段），此处不再重复生成
        particlePosO = pos;
        trailParticleTickO = getFlightTickCount();
        trailMotorBurningO = true;
    }

    /**
     * [RVP] 发射段贴地烟浪（HBM 发射台 launchSmoke 观感，"大发散"的唯一归属地）：
     * {@code rvp_rocket_flame} 风格 + wash 开启 +（发动机燃烧中<b>或</b>冷发射弹射段）+
     * 距地不足 20 格时，在弹体地面投影点生成贴地横向冲刷的灰烟团——爬升过阈值或燃尽后自然停止。
     *
     * <p>与空中 TRAIL 尾迹分离：烟浪靠径向初速 + 大尺寸膨胀（0.3 → 3.0 × scale）在地面铺开发散，
     * 空中尾迹保持柱状（末端发散已收敛为线性小系数）。须在 {@link #spawnTrailParticles()}
     * 的燃烧期门控之前调用，否则点火前的弹射段没有烟。</p>
     */
    private void spawnLaunchWash(RVP_EffectsData effects, boolean motorBurning) {
        if (!(this instanceof RVP_MissileEntity)) {
            return;
        }
        boolean rocketFlameStyle = effects.isMissileNativeTrailRocketFlame();
        // 调用本项目运行时调参入口：贴地烟浪复用火箭尾焰总开关，避免只关闭空中尾迹。
        boolean enabled = effects.isMissileNativeTrailEnabled()
                && (!rocketFlameStyle || RVP_RocketFlameRuntimeTuning.resolveEnabled(true));
        boolean groundWashEnabled = effects.isMissileNativeTrailGroundWashEnabled();
        if (rocketFlameStyle) {
            // 调用本项目运行时调参入口：允许命令单独开关发射段贴地烟浪。
            groundWashEnabled = RVP_RocketFlameRuntimeTuning.resolveGroundWash(groundWashEnabled);
        }
        if (!enabled || !groundWashEnabled) {
            return;
        }
        // 冷发射弹射段：点火前（flightTick ≤ coldLaunchTimeTick）也出烟——弹射气体冲刷
        if (!motorBurning && getFlightTickCount() > this.coldLaunchTimeTick) {
            return;
        }
        // HITL 屏蔽：贴地烟浪同样会被 TV 导弹视角看见，生成前查激活导弹屏蔽半径
        if (RVP_ClientActionsAccess.shouldSuppressTrailParticleNearHitlMissile(
                this.getX(), this.getY(), this.getZ())) {
            return;
        }
        double groundY = level().getHeight(
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                this.getBlockX(), this.getBlockZ());
        if (this.getY() - groundY >= 20.0D) {
            return;
        }
        float configuredParticleScale = effects.getMissileNativeTrailParticleScale();
        // 调用本项目运行时调参入口：贴地烟浪复用火箭尾焰的尺寸覆盖，保证两条视觉链路一致。
        float washScale = rocketFlameStyle
                ? RVP_RocketFlameRuntimeTuning.resolveParticleScale(configuredParticleScale)
                : configuredParticleScale;
        // 目的：烟浪滞留时长与扩散范围跟随"尾迹尺寸 × 发射段加粗"提升——
        // 粒子侧按 sizeScale 等比放大寿命与膨胀末端，发射段加粗窗口内同样全额生效
        washScale *= resolveLaunchBoostFactor(effects);
        if (rocketFlameStyle && org.ywzj.rvp.weapon.visual.RVP_RocketTrailParameters.volumeEnabled()) {
            // 调用新的体积贴地烟浪，保持原发射/冷发射条件，旧 WASH 贴图粒子不再生成。
            RVP_ClientActionsAccess.addRocketVolumeWash(this, new Vec3(this.getX(), groundY + 0.5D, this.getZ()), washScale);
            return;
        }
        if (rocketFlameStyle && !org.ywzj.rvp.weapon.visual.RVP_RocketTrailParameters.originalParticlesEnabled()) { return; }
        // 每 tick 8 粒（HBM 发射台为 15 粒/固定烟源，本处跟随弹体按观感收敛）
        for (int i = 0; i < 8; i++) {
            RVP_ClientActionsAccess.addLaunchWashParticle(
                    this.getX(), groundY + 0.5D, this.getZ(), washScale);
        }
    }

    /**
     * 发射段加粗系数（{@code missile_native_trail_launch_boost}）：在一级燃烧窗口
     * （{@code motorBurnEndTick}）内随飞行进度从全额线性回落到 1.0；未配置（1.0）时快速返回。
     * 供空中尾迹与地面烟浪共同使用，保证两者发射段观感同步提升。
     */
    public float resolveLaunchBoostFactor(RVP_EffectsData effects) {
        float boost = effects.getMissileNativeTrailLaunchBoost();
        if (effects.isMissileNativeTrailRocketFlame()) {
            // 调用本项目运行时调参入口：仅对火箭尾焰覆盖发射段加粗倍率。
            boost = RVP_RocketFlameRuntimeTuning.resolveLaunchBoost(boost);
        }
        if (boost == 1.0f || level().isClientSide() && motorBurnEndTick == Integer.MAX_VALUE) {
            return 1.0f;
        }
        float window = Math.max(this.motorBurnEndTick, 1);
        // 调用既有显示时钟，真实客户端沿用生成包偏移，克隆按样本推进，服务端仍用权威飞行刻。
        float fade = Mth.clamp(1.0f - getDisplayFlightTickCount() / window, 0.0f, 1.0f);
        return 1.0f + (boost - 1.0f) * fade;
    }

    protected boolean isHeavyProjectile() {
        return this instanceof RVP_MissileEntity || this instanceof RVP_RocketEntity
                || this instanceof RVP_BombEntity || this instanceof RVP_DispensedEntity;
    }

    /** 是否有火箭推进发动机（推力弹道）。 */
    protected boolean isMotorPropulsion() {
        RVP_WeaponData config = resolveWeaponConfig();
        return config != null && config.usesPropulsion();
    }

    /** HUD 和尾烟显示时钟：客户端使用生成包或克隆样本；服务端始终返回权威飞行刻。 */
    public final int getDisplayFlightTickCount() {
        return level().isClientSide() ? clientVisualFlightTickCount() : getFlightTickCount();
    }

    /** 客户端视觉进度；克隆按收包后的本地世界时间有界推进，真实实体沿用生成包偏移。 */
    protected final int clientVisualFlightTickCount() {
        if (remoteVisualClone) {
            long now = level().getGameTime();
            long elapsed = now - remoteVisualSampleGameTime;
            // 无效时间、回退和 long 减法溢出不提供初段进度；查询只读，下一份合法样本才能换基准。
            if (now == Long.MIN_VALUE || remoteVisualSampleGameTime == Long.MIN_VALUE
                    || now < remoteVisualSampleGameTime || elapsed < 0) {
                return Integer.MAX_VALUE;
            }
            return (int) Math.min(Integer.MAX_VALUE,
                    (long) remoteVisualFlightTick + Math.min(elapsed, REMOTE_VISUAL_EXTRAPOLATION_TICKS));
        }
        // 用 long 相加并饱和，避免极端年龄溢出回到发射初段；不改权威 Tick 的既有语义。
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, (long) clientSpawnFlightTick + this.tickCount));
    }

    protected boolean isMotorBurning() {
        // 客户端 rvpData 为 null，用生成数据包同步的 motorBurnEndTick
        if (rvpData == null) {
            // 上下界夹取燃烧窗口：motorIgnitionStartTick 为生成包同步的点火起点（延迟点火），
            // 只有上界会让延迟点火的导弹出管即喷焰（与服务端运动学脱节）；
            // 飞行进度用 clientVisualFlightTickCount（含发包时已飞过的 tick，防窗口重放）
            if (clientVisualFlightTickCount() >= motorIgnitionStartTick
                    && clientVisualFlightTickCount() <= motorBurnEndTick) {
                return true;
            }
            int start = this.entityData.get(DATA_SECOND_PULSE_START_TICK);
            int burn = this.entityData.get(DATA_SECOND_PULSE_BURN_TIME_TICK);
            if (start >= 0 && burn > 0 && !entityData.get(DATA_SECOND_PULSE_EXTINGUISHED)) {
                int t2 = clientVisualFlightTickCount() - start;
                return t2 >= 0 && t2 <= burn;
            }
            return false;
        }
        if (!isMotorPropulsion()) {
            return true;
        }
        if (rvpData.getProjectileData().usesSecondPulse() && isMissile()) {
            int ignition = rvpData.getResolvedIgnitionDelayTick();
            float burnTime = rvpData.getResolvedMotorBurnTime();
            int motorTick = getFlightTickCount() - ignition;
            if (motorTick >= 0 && motorTick <= burnTime) {
                return true;
            }
            int start = secondPulseStartTick;
            if (start >= 0 && !isSecondPulseExtinguished()) {
                int t2 = getFlightTickCount() - start;
                float burn2 = rvpData.getProjectileData().getResolvedSecondPulseBurnTime();
                return t2 >= 0 && t2 <= burn2;
            }
            return false;
        }
        int ignition = rvpData.getResolvedIgnitionDelayTick();
        float burnTime = rvpData.getResolvedMotorBurnTime();
        int motorTick = getFlightTickCount() - ignition;
        return motorTick >= 0 && motorTick <= burnTime;
    }

    public final boolean isMotorBurningNow() {
        return isMotorBurning();
    }

    /** 只读当前二脉冲燃烧阶段，复用已同步窗口，供灯光调整一级/二级强度；不新增网络字段。 */
    public final boolean isSecondMotorPulseBurningNow() {
        if (isSecondPulseExtinguished()) {
            return false;
        }
        int start = rvpData == null ? entityData.get(DATA_SECOND_PULSE_START_TICK) : secondPulseStartTick;
        float duration = rvpData == null ? entityData.get(DATA_SECOND_PULSE_BURN_TIME_TICK)
                : rvpData.getProjectileData().getResolvedSecondPulseBurnTime();
        // 调用本项目现有飞行时钟，客户端包含生成包到达前已飞过的时间，不能重播一级窗口。
        int flight = rvpData == null ? clientVisualFlightTickCount() : getFlightTickCount();
        return start >= 0 && duration > 0 && flight >= start && flight - start <= duration;
    }

    /**
     * 当前燃烧窗口距燃尽的剩余 tick，仅供已确认燃烧的本地喷焰平滑收束。
     * 与尾烟保持期不同，不把未来二脉冲算进一级窗口；-1 表示没有有限窗口。
     */
    public final int ticksUntilCurrentMotorStopsBurning() {
        // 调用现有阶段查询与飞行时钟，复用生成包偏移和已同步的二脉冲窗口，不改变推进状态。
        int flight = rvpData == null ? clientVisualFlightTickCount() : getFlightTickCount();
        double end = motorBurnEndTick;
        if (isSecondMotorPulseBurningNow()) {
            int start = rvpData == null ? entityData.get(DATA_SECOND_PULSE_START_TICK) : secondPulseStartTick;
            float duration = rvpData == null ? entityData.get(DATA_SECOND_PULSE_BURN_TIME_TICK)
                    : rvpData.getProjectileData().getResolvedSecondPulseBurnTime();
            end = (double) start + duration;
        } else if (motorBurnEndTick == Integer.MAX_VALUE) {
            return -1;
        }
        return (int) Math.max(0, Math.min(1200, Math.ceil(end - flight)));
    }

    /**
     * 距发动机最后一次燃烧结束还剩多少 tick（固体款凝结云保持期输入，2026-09-20）：
     * 取一级燃尽与二脉冲燃尽的最晚者减当前飞行 tick，钳 [0, 1200]——上限防
     * {@code motorBurnEndTick} 默认 {@code Integer.MAX_VALUE}（生成包未到达/未设置）把粒子
     * 寿命撑爆。数据源与 {@link #isMotorBurning()} 同款（客户端 {@code rvpData} 为 null 走
     * 生成包同步的 {@code motorBurnEndTick} + 二脉冲 entityData）；非推进弹体返回 0
     * （保持期走粒子侧保底值 108t）。供近距客户端尾迹与服务端超视距燃烧快照共同调用。
     */
    public final int ticksUntilMotorStopsBurning() {
        int lastBurningTick;
        if (rvpData == null) {
            // 客户端克隆/同步实体：生成数据包同步的标量（与 isMotorBurning 客户端分支同源）；
            // 差值用 clientVisualFlightTickCount（含发包时已飞 tick），防迟生成实体保持期重放
            int start = this.entityData.get(DATA_SECOND_PULSE_START_TICK);
            int burn = this.entityData.get(DATA_SECOND_PULSE_BURN_TIME_TICK);
            boolean hasSecondPulse = start >= 0 && burn > 0 && !entityData.get(DATA_SECOND_PULSE_EXTINGUISHED);
            // [RVP] 2026-10-30 修复：非推进弹体（火箭/炮弹）的 motorBurnEndTick 由
            // refreshMotorBurnWindow() 显式写成 Integer.MAX_VALUE 表示"无燃烧期"。
            // 旧写法 min(MAX_VALUE - flight, 1200) 恒等于 1200，被凝结云当成"还要烧 60 秒"，
            // 于是远程克隆/超视距实体的火箭尾迹粒子寿命被撑到 60 秒（实测"烟雾存在几十秒"）。
            // MAX_VALUE 且无二脉冲 ⇒ 无燃烧期，按非推进弹体返回 0（与服务端 rvpData 分支一致）。
            if (this.motorBurnEndTick == Integer.MAX_VALUE && !hasSecondPulse) {
                return 0;
            }
            lastBurningTick = this.motorBurnEndTick == Integer.MAX_VALUE
                    ? start + burn
                    : (hasSecondPulse ? Math.max(this.motorBurnEndTick, start + burn) : this.motorBurnEndTick);
            return Math.max(0, Math.min(lastBurningTick - clientVisualFlightTickCount(), 1200));
        } else {
            if (!isMotorPropulsion()) {
                return 0;
            }
            lastBurningTick = rvpData.getResolvedIgnitionDelayTick()
                    + (int) Math.ceil(rvpData.getResolvedMotorBurnTime());
            if (rvpData.getProjectileData().usesSecondPulse() && isMissile()
                    && secondPulseStartTick >= 0 && !isSecondPulseExtinguished()) {
                int secondEnd = secondPulseStartTick + (int) Math.ceil(
                        rvpData.getProjectileData().getResolvedSecondPulseBurnTime());
                lastBurningTick = Math.max(lastBurningTick, secondEnd);
            }
        }
        return Math.max(0, Math.min(lastBurningTick - getFlightTickCount(), 1200));
    }

    public final int getSecondPulseStartTick() {
        return secondPulseStartTick;
    }

    /** @return 二段推力是否已因过载熄火；一旦为 true 不可重新点燃。 */
    public final boolean isSecondPulseExtinguished() {
        return secondPulseExtinguished || entityData.get(DATA_SECOND_PULSE_EXTINGUISHED);
    }

    /** 二段过载熄火：立刻结束二段推力并同步客户端与远程视觉，禁止重新点燃。 */
    public final void extinguishSecondPulse() {
        if (secondPulseExtinguished && entityData.get(DATA_SECOND_PULSE_EXTINGUISHED)) {
            return;
        }
        secondPulseExtinguished = true;
        entityData.set(DATA_SECOND_PULSE_EXTINGUISHED, true);
    }

    /** 重置二段过载熄火的转向角滑动窗口；二段点火时调用。 */
    public final void resetSecondPulseManeuverWindow(int windowTicks) {
        secondPulseManeuverWindow.reset(windowTicks);
    }

    /** 记录二段燃烧期本 Tick 转向角，返回窗口满时的平均值；窗口未满返回 NaN。 */
    public final double recordSecondPulseManeuverTurn(double turnDeg, int windowTicks) {
        secondPulseManeuverWindow.ensureCapacity(windowTicks);
        secondPulseManeuverWindow.record(turnDeg);
        return secondPulseManeuverWindow.isFull() ? secondPulseManeuverWindow.average() : Double.NaN;
    }

    /** @return 本 Tick 制导实际施加的速度方向转角，单位度。 */
    public final double getLastManeuverTurnDeg() {
        return lastManeuverTurnDeg;
    }

    /** @return 当前二段过载熄火窗口样本（度/Tick，时间顺序），供虚拟中段交接。 */
    public final List<Double> copySecondPulseManeuverSamples() {
        return secondPulseManeuverWindow.snapshotList();
    }

    /** 恢复二段过载熄火状态与窗口样本；虚拟中段返回真实实体时调用。 */
    public final void restoreSecondPulseManeuverState(boolean extinguished, List<Double> samples) {
        secondPulseExtinguished = extinguished;
        entityData.set(DATA_SECOND_PULSE_EXTINGUISHED, extinguished);
        secondPulseManeuverWindow.restore(samples);
    }

    public final double getPreviousVerticalSpeed() {
        return previousVerticalSpeed;
    }

    public final boolean hasPreviousVerticalSpeed() {
        return previousVerticalSpeedValid;
    }

    /** 记录本 Tick 起始的竖直速度，供下一 Tick 判断"由爬升转为到达顶点"。 */
    public final void updatePreviousVerticalSpeed(double verticalSpeed) {
        this.previousVerticalSpeed = verticalSpeed;
        this.previousVerticalSpeedValid = true;
    }

    protected void broadcastTrailParticles() {
        if (!(level() instanceof ServerLevel serverLevel)) {
            return;
        }
        // 服务端广播的粒子也按虚拟炮口出生点平移，与客户端弹体和本地尾迹同轨。
        Vec3 visualPos = position().add(rvp$getSightDisguiseVisualOffset(0.0f));
        RVP_WeaponData config = resolveWeaponConfig();
        if (config == null) {
            return;
        }
        RVP_EffectsData effects = config.getEffectsData();
        // 调用共用风格判断，导弹或火箭的自定义风格已提供整套尾迹时不再叠加原版粒子。
        if ((this instanceof RVP_MissileEntity || this instanceof RVP_RocketEntity)
                && hasEnabledNativeTrailStyle(effects)) {
            return;
        }
        // 导弹的原版粒子由客户端从画面中的弹尾生成，服务端只记录命中补渲需要的正常出烟次数。
        boolean missileUsesClientTrail = this instanceof RVP_MissileEntity;
        String configured = effects.getTrajectoryParticle();
        boolean heavy = isHeavyProjectile();
        boolean motorBurning = isMotorBurning();
        // 轨迹粒子：推进类弹体仅在燃烧期发送
        if ((!heavy || motorBurning) || !isMotorPropulsion()) {
            ParticleOptions primary = resolveParticle(configured,
                    heavy ? ParticleTypes.LARGE_SMOKE : ParticleTypes.SMOKE);
            if (primary != null) {
                // 轻弹（机炮/破片）：count 2、spread 0.1 —— 让短命的下坠破片也有可辨识尾迹
                double spread = 0.1;
                int count = heavy ? 3 : 2;
                if (!missileUsesClientTrail) {
                    serverLevel.sendParticles(primary, visualPos.x, visualPos.y, visualPos.z, count, spread, spread, spread, 0.01);
                }
                trailBroadcastCount++;
                if (RVP_TopAttackDebug.isEnabled()) {
                    RVP_TopAttackDebug.noteTick(this, "TRAIL particle="
                            + (configured == null ? ("fallback:" + primary) : configured)
                            + " count=" + count + " heavy=" + heavy
                            + " motorBurn=" + motorBurning + " motorProp=" + isMotorPropulsion()
                            + " clientTrail=" + missileUsesClientTrail
                            + " pos=(" + String.format("%.1f,%.1f,%.1f", getX(), getY(), getZ()) + ")");
                }
            }
        }
        // 尾焰：仅推进类弹体燃烧期
        if (!missileUsesClientTrail && heavy && isMotorPropulsion() && motorBurning) {
            serverLevel.sendParticles(ParticleTypes.FLAME, visualPos.x, visualPos.y, visualPos.z, 1, 0.03, 0.03, 0.03, 0.002);
        }
    }

    /**
     * 命中瞬间补渲轨迹粒子（effects_data.impact_trail_particles）。
     *
     * <p>弹体在常规轨迹生成前就命中死亡时（如 1 tick 落地的下坠破片），
     * 如果配置开启本开关，就在命中点沿来袭方向补渲一段轨迹粒子簇。</p>
     */
    protected void compensateImpactTrail(Vec3 hitPos) {
        RVP_WeaponData config = resolveWeaponConfig();
        compensateImpactTrail(hitPos, config != null && config.getEffectsData().isImpactTrailParticles());
    }

    /**
     * 穿透丢弃路径（PELE 等子弹药 {@code on_penetrate} parent_action）专用补渲，
     * 独立开关 {@code effects_data.penetrate_impact_trail_particles}（缺省关）：
     * 该路径的轨迹簇观感欠佳，仅 PELE 类子弹药数据显式开启时生效，
     * 与 {@code impact_trail_particles} 互不联动。
     */
    protected void compensatePenetrateImpactTrail(Vec3 hitPos) {
        RVP_WeaponData config = resolveWeaponConfig();
        compensateImpactTrail(hitPos, config != null && config.getEffectsData().isPenetrateImpactTrailParticles());
    }

    private void compensateImpactTrail(Vec3 hitPos, boolean enabled) {
        if (!(level() instanceof ServerLevel serverLevel)) {
            return;
        }
        // 已到过常规轨迹生成时机的弹体已有尾迹，无需命中补渲。
        if (trailBroadcastCount > 0) {
            return;
        }
        RVP_WeaponData config = resolveWeaponConfig();
        if (config == null || !enabled) {
            return;
        }
        String configured = config.getEffectsData().getTrajectoryParticle();
        boolean heavy = isHeavyProjectile();
        ParticleOptions primary = resolveParticle(configured,
                heavy ? ParticleTypes.LARGE_SMOKE : ParticleTypes.SMOKE);
        if (primary == null) {
            return;
        }
        // 沿来袭方向补渲一段尾迹（从命中点向后约 1.5 米）
        Vec3 delta = getDeltaMovement();
        double len = delta.length();
        Vec3 back = len > 1.0E-4 ? delta.scale(-1.0 / len) : new Vec3(0, 1, 0);
        Vec3 tailStart = hitPos.add(back.scale(1.5));
        double step = 0.3;
        for (double d = 0; d <= 1.5 + 0.001; d += step) {
            Vec3 p = tailStart.subtract(back.scale(d));
            serverLevel.sendParticles(primary, p.x, p.y, p.z, 1, 0.06, 0.06, 0.06, 0.01);
        }
        // 命中点处补一簇粒子强调落点
        serverLevel.sendParticles(primary, hitPos.x, hitPos.y, hitPos.z, 4, 0.15, 0.15, 0.15, 0.02);
        if (RVP_TopAttackDebug.isEnabled()) {
            RVP_TopAttackDebug.noteTick(this, "COMPENSATE_TRAIL particle="
                    + (configured == null ? ("fallback:" + primary) : configured)
                    + " hit=(" + String.format("%.1f,%.1f,%.1f", hitPos.x, hitPos.y, hitPos.z) + ")");
        }
    }

    /** 曳光线补渲触发上限（tick）：超过视为"客户端曳光已正常显示"，不补。 */
    private static final int TRACER_COMPENSATE_MAX_FLIGHT_TICK = 2;

    /**
     * 沿来袭方向补一条与客户端曳光同款的自绘发光箱体（{@code rvp:tracer_ghost}）：
     * 长度复用客户端同款公式 {@code min(0.3 × 速度 × tracer_length_scale, 已飞距离 × 0.8)}（钳 [0.5, 8]），
     * 颜色/宽度用弹体自身的 {@code tracer_r/g/b} 与 {@code tracer_caliber}。残影粒子不受
     * "客户端实体是否存在"影响，专补近距离命中的曳光空窗，观感与正常曳光一致。
     */
    private void compensateTracerLine(ServerLevel serverLevel, RVP_BulletEntity tracerBullet, Vec3 hitPos) {
        if (tracerBullet.getTracerLengthScale() <= 0f) {
            return;
        }
        Vec3 delta = getDeltaMovement();
        double speed = delta.length();
        if (speed <= 1.0E-4D) {
            return;
        }
        Vec3 dir = delta.normalize();
        double length = Math.min(0.3D * speed * tracerBullet.getTracerLengthScale(), flightDistance * 0.8D);
        length = net.minecraft.util.Mth.clamp(length, 0.5D, 8.0D);
        float width = (float) Math.min(0.04D * tracerBullet.getTracerCaliber() / 7.62D, 0.2D);
        Vec3 center = hitPos.add(dir.scale(-length / 2.0D));
        // 2026-10-24 曾尝试在伪装期内给补渲叠加 disguise offset（与客户端模型同走炮口平行线），
        // 用户实测观感更差，已回退：补渲仍直接用真实弹道上的 hitPos。
        serverLevel.sendParticles(new RVP_TracerGhostOptions(
                        tracerBullet.getTracerR(), tracerBullet.getTracerG(), tracerBullet.getTracerB(),
                        width, (float) length, dir.x, dir.y, dir.z),
                center.x, center.y, center.z, 0, 0.0D, 0.0D, 0.0D, 0.0D);
    }

    /**
     * 命中火星：弹药命中载具/方块后在命中点溅出的扩散火花（仅 MACHINEGUN 类）。
     *
     * <ul>
     *   <li>数量与尺寸：随 {@code effects_data.caliber}（mm）放大，小口径稀疏、大口径成簇；</li>
     *   <li>方向：{@code reflect}（= 命中方向的反方向，调用方传 {@code -deltaMovement}）为基准轴，
     *       客户端在锥内随机展开；</li>
     *   <li>速度：命中弹速打 {@link #IMPACT_SPARK_SPEED_SCALE} 折（刻意不是原速），并设上限，
     *       避免高速弹一发喷出几十格远的火线；</li>
     *   <li>阻力：由粒子端 {@code RVP_ImpactSparkParticle.DRAG} 全轴衰减，形成快速减速下坠。</li>
     * </ul>
     *
     * <p>2026-10-24 视觉加强：原实现大口径只有 16 颗、尺寸斜率 1/1100，且速度上限 1.2 让所有
     * 弹种（7.62 到 125mm）撞上限后速度完全一样——观感是"几个亮点"而不是锥形喷溅。现在数量斜率
     * 改为 1/4（7.62 仍是 3 颗，125mm 到 31 颗）、尺寸/锥角斜率同步调陡、寿命随口径略增，
     * 速度上限抬到 2.0 让大口径真正打得更远，锥形才立得住。</p>
     *
     * @param reflect 命中方向的反方向（未归一化亦可，粒子端会归一化）
     */
    protected void spawnImpactSparks(ServerLevel serverLevel, Vec3 hitPos, Vec3 reflect) {
        if (!IMPACT_SPARK_ENABLED || weaponKind != RVP_EnumWeaponKind.MACHINEGUN || rvpData == null) {
            return;
        }
        // 不要用 gameTime 奇偶做"远距节流"：单发武器的弹道固定，命中 tick 的奇偶也恒定
        // （例：20 格/tick 的主炮在 80 格外飞行 > 4 tick 后，奇数 gameTime 命中会把该武器
        // 全部远距火星节流掉，表现为 90 格左右突然完全无粒子）。火星密度由武器射速与
        // 粒子寿命自然约束，无需额外按 tick 抽稀。
        float caliber = rvpData.getEffectsData().getCaliber();
        // 数量：7.62mm ≈ round(1.9) 后仍被下限兜到 3 颗（用户认可的小口径观感不变），
        // 20mm=5、30mm=8、105mm=26、125mm≈31、130mm≈33，大口径成簇才看得见锥形。
        int count = Mth.clamp(Math.round(caliber / 4.0F), 3, 36);
        double impactSpeed = getDeltaMovement().length();
        double speed = Math.min(impactSpeed * IMPACT_SPARK_SPEED_SCALE, IMPACT_SPARK_SPEED_MAX);
        if (speed <= 0.01D) {
            return;
        }
        // 尺寸斜率由 1/1100 提高到 1/700：大口径单颗也够醒目，不会被新加的数量稀释。
        float size = Mth.clamp(0.035F + caliber / 700.0F, 0.04F, 0.34F);
        // 锥角斜率由 1/320 提高到 1/240：125/130mm 到 0.77~0.79（半角约 42~43°），
        // 7.62mm 仍约 0.28（半角约 15°），小口径的紧凑感不变。
        float spread = Mth.clamp(0.25F + caliber / 240.0F, 0.25F, 1.0F);
        // 寿命：7.62mm 保持 8~16 tick 不变；大口径每 40mm 多 1 tick（125mm 为 11~19），
        // 让高速喷溅有足够时间把锥形尾巴铺开，而不是刚起飞就消失。
        int lifetime = 8 + Math.round(caliber / 40.0F) + serverLevel.random.nextInt(9);
        org.ywzj.rvp.all.RVP_ImpactSparkOptions options =
                new org.ywzj.rvp.all.RVP_ImpactSparkOptions(
                        1.0F, 0.78F, 0.35F, size,
                        reflect.x, reflect.y, reflect.z,
                        speed, spread, lifetime);
        // 必须逐玩家 force=true 发送：服务端不带 longDistance 的 sendParticles 只投递给命中点
        // 32 格内的玩家（ServerLevel 的 32/512 两个门限），客户端 LevelRenderer 同样会裁掉
        // 相机 1024²（32 格）以外的非强制粒子。命中点通常在数十格外，非强制发送等于一个包都不发。
        // force=true 已跳过客户端距离裁剪，故这里不再沿用弹孔/碎块的 128 格门限，改用原版
        // 远距粒子上限 512 格（超出最大视距，火星也已小于一个像素）。
        for (ServerPlayer player : serverLevel.players()) {
            if (player.distanceToSqr(hitPos) < 512.0D * 512.0D) {
                serverLevel.sendParticles(player, options, true,
                        hitPos.x, hitPos.y, hitPos.z, count, 0.0D, 0.0D, 0.0D, 0.0D);
            }
        }
    }

    /**
     * 命中火星速度相对命中弹速的折减。
     *
     * <p>0.12 让 10 格/tick 的 7.62 步枪弹保持原观感的 1.2 格/tick，而 20 格/tick 及以上的
     * 坦克炮弹顶到 {@link #IMPACT_SPARK_SPEED_MAX}——既满足"速度取决于弹速但绝不是原速"，
     * 又让大口径喷溅明显更有冲劲（原 0.22 + 上限 1.2 使所有弹种撞上限后速度完全相同）。</p>
     */
    private static final double IMPACT_SPARK_SPEED_SCALE = 0.12D;

    /** 命中火星初速上限（格/tick）：2.0 为大口径喷溅的冲劲上限，再高会喷出十几格长的火线。 */
    private static final double IMPACT_SPARK_SPEED_MAX = 2.0D;

    /**
     * RVP 自研命中火星总开关（{@code rvp:impact_spark}）。
     *
     * <p>2026-10-24 二选一对照：设为 false 时本实现（载具与方块）完全不再发包，场上只剩鱼王的载具/方块命中火星；改回 true 即恢复。
     * 粒子类型注册与客户端实现保持不变。</p>
     */
    private static boolean IMPACT_SPARK_ENABLED = false;

    /** Base block-hit VFX from {@link AmmoEntity#tickHit()} plus optional RVP impact particles. */
    protected void spawnAmmoBlockImpactEffects(BlockHitResult result) {
        if (level() instanceof ServerLevel serverLevel) {
            // 调用小口径声音服务：仅服务端确认的方块接触发声，并按爆炸半径过滤。
            RVP_SmallCaliberSoundService.publishBlockImpact(this, result.getLocation());
            spawnImpactSparks(serverLevel, result.getLocation(), getDeltaMovement().scale(-1.0D));
            // 调用 RVP 方块表面命中火花出口：法线取命中面朝向，与载具命中共用同一套广播与客户端生成。
            org.ywzj.rvp.weapon.impact.RVP_VehicleImpactSparks.publishBlock(
                    serverLevel, resolveWeaponConfig(), result.getLocation(),
                    Vec3.atLowerCornerOf(result.getDirection().getNormal()), getDeltaMovement());
            if (rvpData != null) {
                RVP_ProjectileParticleEffects.spawnBlockImpact(
                        serverLevel, result, rvpData.getEffectsData(), getBbWidth());
            }
            BlockPos hitPos = result.getBlockPos();
            BlockState hitBlock = level().getBlockState(hitPos);
            Vec3 normal = Vec3.atLowerCornerOf(result.getDirection().getNormal());
            Vec3 loc1 = result.getLocation().add(normal.scale(0.3));
            Vec3 loc2 = result.getLocation().add(normal.scale(0.01));
            BlockParticleOption option = new BlockParticleOption(ParticleTypes.BLOCK, hitBlock);
            for (ServerPlayer player : serverLevel.players()) {
                if (player.distanceToSqr(loc1) < 128 * 128) {
                    serverLevel.sendParticles(player, option, true,
                            loc1.x, loc1.y, loc1.z,
                            5, 0, 0, 0, 0.1);
                    BulletHoleOption bulletHole = new BulletHoleOption(
                            result.getDirection(), hitPos, 1, 0, 0, getCaliber());
                    serverLevel.sendParticles(player, bulletHole, true,
                            loc2.x, loc2.y, loc2.z,
                            1, 0, 0, 0, 0);
                }
            }
        }
    }

    private static ParticleOptions resolveParticle(String id, ParticleOptions fallback) {
        if (id == null || id.isBlank()) {
            return fallback;
        }
        return switch (id) {
            case "none", "minecraft:none" -> null;
            case "flame", "minecraft:flame" -> ParticleTypes.FLAME;
            case "large_smoke", "minecraft:large_smoke" -> ParticleTypes.LARGE_SMOKE;
            case "cloud", "minecraft:cloud" -> ParticleTypes.CLOUD;
            case "lava", "minecraft:lava" -> ParticleTypes.LAVA;
            case "campfire_smoke", "minecraft:campfire_cosy_smoke" -> ParticleTypes.CAMPFIRE_COSY_SMOKE;
            case "campfire_signal_smoke", "minecraft:campfire_signal_smoke" -> ParticleTypes.CAMPFIRE_SIGNAL_SMOKE;
            case "explosion", "minecraft:explosion" -> ParticleTypes.EXPLOSION;
            case "explosion_emitter", "minecraft:explosion_emitter" -> ParticleTypes.EXPLOSION_EMITTER;
            case "smoke", "minecraft:smoke" -> ParticleTypes.SMOKE;
            case "block", "minecraft:block" -> fallback;
            default -> fallback;
        };
    }

    public record AimRot(float xRot, float yRot) {}

    protected void refreshMotorBurnWindow() {
        if (rvpData != null && rvpData.usesPropulsion()) {
            int ignition = Math.max(rvpData.getResolvedIgnitionDelayTick(), coldLaunchTimeTick);
            int burnTicks = Math.round(rvpData.getResolvedMotorBurnTime());
            this.motorIgnitionStartTick = ignition;
            this.motorBurnEndTick = ignition + burnTicks;
        } else {
            this.motorIgnitionStartTick = 0;
            this.motorBurnEndTick = Integer.MAX_VALUE;
        }
    }

    @Override
    public void writeSpawnData(FriendlyByteBuf buffer) {
        super.writeSpawnData(buffer);
        buffer.writeEnum(getWeaponKind());
        buffer.writeFloat(getXRot());
        buffer.writeFloat(getYRot());
        buffer.writeDouble(getDeltaMovement().x);
        buffer.writeDouble(getDeltaMovement().y);
        buffer.writeDouble(getDeltaMovement().z);
        buffer.writeDouble(currentFlightSpeed);
        buffer.writeVarInt(motorBurnEndTick);
        buffer.writeVarInt(motorIgnitionStartTick);
        // 尾焰修复（2026-10-06）：同步发包时飞行 tick，客户端据此 + 本地 tickCount 重建燃烧窗口进度
        buffer.writeVarInt(Math.max(getFlightTickCount(), 0));
        buffer.writeVarInt(coldLaunchTimeTick);
        buffer.writeDouble(coldLaunchVelocity.x);
        buffer.writeDouble(coldLaunchVelocity.y);
        buffer.writeDouble(coldLaunchVelocity.z);
        buffer.writeBoolean(showMslIndicator);
        buffer.writeFloat(radarRcsFront);
        buffer.writeFloat(radarRcsSide);
        buffer.writeFloat(radarRcsRear);
        buffer.writeBoolean(launchTargetSnapshot);
        buffer.writeVarInt(Math.max(irSeekerGraceUntilTick, Integer.MIN_VALUE + 1));
        buffer.writeVarInt(targetEntity != null ? targetEntity.getId() : 0);
        buffer.writeBoolean(targetPos != null);
        if (targetPos != null) {
            buffer.writeDouble(targetPos.x);
            buffer.writeDouble(targetPos.y);
            buffer.writeDouble(targetPos.z);
        }
        buffer.writeBoolean(gpsTargetOffset != null);
        if (gpsTargetOffset != null) {
            buffer.writeDouble(gpsTargetOffset.x);
            buffer.writeDouble(gpsTargetOffset.y);
            buffer.writeDouble(gpsTargetOffset.z);
        }
        // 观瞄视角射弹原点分离：伪装出发点（炮口）+ 时长；actualSpawn 不重复同步（readSpawnData
        // 时实体坐标已由生成包落位，直接按当时 position() 冻结为渲染平移常量）
        buffer.writeBoolean(sightFireDisguise != null);
        if (sightFireDisguise != null) {
            Vec3 visual = sightFireDisguise.visualMuzzle();
            buffer.writeDouble(visual.x);
            buffer.writeDouble(visual.y);
            buffer.writeDouble(visual.z);
            buffer.writeVarInt(sightFireDisguise.disguiseTicks());
            buffer.writeVarInt(sightFireDisguise.blendTicks());
        }
    }

    @Override
    public void readSpawnData(FriendlyByteBuf buffer) {
        super.readSpawnData(buffer);
        // 碰撞箱边长：客户端按远端武器配置同步（spawn 包不含 projectile_data），与双端判定保持一致
        RVP_WeaponData spawnConfig = getResolvedWeaponConfig();
        if (spawnConfig != null) {
            applyCollisionBoxSize(spawnConfig.getProjectileData().getCollisionBoxSize());
        }
        this.weaponKind = buffer.readEnum(RVP_EnumWeaponKind.class);
        setXRot(buffer.readFloat());
        setYRot(buffer.readFloat());
        setDeltaMovement(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
        this.currentFlightSpeed = buffer.readDouble();
        this.peakFlightSpeed = this.currentFlightSpeed;
        this.motorBurnEndTick = buffer.readVarInt();
        this.motorIgnitionStartTick = buffer.readVarInt();
        this.clientSpawnFlightTick = buffer.readVarInt();
        this.coldLaunchTimeTick = buffer.readVarInt();
        this.coldLaunchVelocity = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
        this.showMslIndicator = buffer.readBoolean();
        this.radarRcsFront = buffer.readFloat();
        this.radarRcsSide = buffer.readFloat();
        this.radarRcsRear = buffer.readFloat();
        this.signatureSize = this.radarRcsSide;
        this.launchTargetSnapshot = buffer.readBoolean();
        this.irSeekerGraceUntilTick = buffer.readVarInt();
        yRotO = getYRot();
        xRotO = getXRot();
        int id = buffer.readVarInt();
        if (id > 0) {
            Entity e = level().getEntity(id);
            if (e != null) {
                this.targetEntity = e;
            }
        }
        if (buffer.readBoolean()) {
            this.targetPos = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
            this.lastGuidancePos = this.targetPos;
        }
        if (buffer.readBoolean()) {
            this.gpsTargetOffset = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
            this.gpsTargetOffsetResolved = true;
        } else {
            this.gpsTargetOffset = null;
            this.gpsTargetOffsetResolved = false;
        }
        if (buffer.readBoolean()) {
            Vec3 visual = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
            this.sightDisguiseTicks = buffer.readVarInt();
            int blendTicks = Math.max(1, buffer.readVarInt());
            // 实际出弹点 = 生成包已落位的当前坐标；冻结差值常量供渲染期平移
            this.sightDisguiseRenderOffset = visual.subtract(this.position());
            this.sightDisguiseEndTick = this.sightDisguiseTicks + blendTicks;
        } else {
            this.sightDisguiseRenderOffset = null;
            this.sightDisguiseTicks = 0;
            this.sightDisguiseEndTick = 0;
        }
    }
}

