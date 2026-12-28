package org.ywzj.rvp.weapon.core;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BombEntity;
import org.ywzj.rvp.debug.RVP_WeaponOriginDebug;
import org.ywzj.rvp.debug.RVP_ProjectileLifecycleDebug;
import org.ywzj.rvp.config.RVP_SightFireDisguiseConfig;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CGPSStateSync;
import org.ywzj.rvp.sight.RVP_SightFireDisguise;
import org.ywzj.rvp.sight.RVP_ScopeViewStateTable;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.gps.GPSTarget;
import org.ywzj.rvp.weapon.gps.GPSTargetManager;
import org.ywzj.rvp.weapon.util.RVP_WeaponLeafResolver;
import org.ywzj.rvp.client.state.RVP_ClientGPSState;
import org.ywzj.rvp.radar.RVP_RadarRoleHelper;
import org.ywzj.rvp.util.RVP_AimPointResolver;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.weapon.physics.RVP_UnguidedBallisticMath;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.pojo.AimContext;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Factory for RVP projectile entities. It centralizes spawn-time data expansion
 * so weapon classes stay focused on firing rules rather than entity wiring.
 */
public final class RVP_ProjectileSpawner {

    /**
     * [RVP] RADAR 模式标记门：雷达锁目标离地（MOTION_BLOCKING 地表）超过该高度不写 GPS 点
     * （发射标记与周期在途改靶同一道门），用于拦截"锁到高空飞机"这类非地面目标。代码常量不参数化。
     */
    public static final double RADAR_UPLINK_MAX_HEIGHT_ABOVE_GROUND = 25.0;

    private RVP_ProjectileSpawner() {}

    public static RVP_BaseBullet spawn(RVP_WeaponData data, RVP_EnumWeaponKind kind,
                                       Supplier<EntityType<? extends Projectile>> entityType,
                                       AbstractVehicle vehicle, LivingEntity shooter, AimContext aim,
                                       Entity lockTarget) {
        return spawn(data, kind, entityType, vehicle, shooter, aim, lockTarget, null, 1f, 0f);
    }

    public static RVP_BaseBullet spawn(RVP_WeaponData data, RVP_EnumWeaponKind kind,
                                       Supplier<EntityType<? extends Projectile>> entityType,
                                       AbstractVehicle vehicle, LivingEntity shooter, AimContext aim,
                                       Entity lockTarget, float powerScale, float extraSpread) {
        return spawn(data, kind, entityType, vehicle, shooter, aim, lockTarget, null, powerScale, extraSpread);
    }

    public static RVP_BaseBullet spawn(RVP_WeaponData data, RVP_EnumWeaponKind kind,
                                       Supplier<EntityType<? extends Projectile>> entityType,
                                       AbstractVehicle vehicle, LivingEntity shooter, AimContext aim,
                                       Entity lockTarget, WeaponUnit weaponUnit, float powerScale, float extraSpread) {
        return spawn(data, kind, entityType, vehicle, shooter, aim, lockTarget, weaponUnit, weaponUnit,
                powerScale, extraSpread, true);
    }

    public static RVP_BaseBullet spawn(RVP_WeaponData data, RVP_EnumWeaponKind kind,
                                       Supplier<EntityType<? extends Projectile>> entityType,
                                       AbstractVehicle vehicle, LivingEntity shooter, AimContext aim,
                                       Entity lockTarget, WeaponUnit weaponUnit, float powerScale,
                                       float extraSpread, boolean includeFireSpread) {
        return spawn(data, kind, entityType, vehicle, shooter, aim, lockTarget, weaponUnit, weaponUnit,
                powerScale, extraSpread, includeFireSpread);
    }

    public static RVP_BaseBullet spawn(RVP_WeaponData data, RVP_EnumWeaponKind kind,
                                       Supplier<EntityType<? extends Projectile>> entityType,
                                       AbstractVehicle vehicle, LivingEntity shooter, AimContext aim,
                                       Entity lockTarget, WeaponUnit weaponUnit, WeaponUnit launchUnit,
                                       float powerScale, float extraSpread, boolean includeFireSpread) {
        return spawn(data, kind, entityType, vehicle, shooter, aim, lockTarget, weaponUnit, launchUnit,
                powerScale, extraSpread, includeFireSpread, null);
    }

    /** 携带发射武器实例的重载：机枪类据此读取动态散布状态，其他武器忽略该参数。 */
    public static RVP_BaseBullet spawn(RVP_WeaponData data, RVP_EnumWeaponKind kind,
                                       Supplier<EntityType<? extends Projectile>> entityType,
                                       AbstractVehicle vehicle, LivingEntity shooter, AimContext aim,
                                       Entity lockTarget, WeaponUnit weaponUnit, WeaponUnit launchUnit,
                                       float powerScale, float extraSpread, boolean includeFireSpread,
                                       @Nullable RVP_WeaponBase sourceWeapon) {
        if (!(vehicle.level() instanceof ServerLevel level)) {
            return null;
        }
        float fireSpread = includeFireSpread ? resolveFireSpread(data, kind, sourceWeapon) : 0f;
        float spread = Math.max(fireSpread, 0f) + Math.max(extraSpread, 0f);
        float xRot = aim.direction.x + randomSpread(level, spread);
        float yRot = aim.direction.y + randomSpread(level, spread);
        Vec3 direction = VectorUtil.rotToVec(xRot, yRot).normalize();
        float muzzleSpeed = data.resolveMuzzleSpeed(kind);
        Vec3 motion = direction.scale(Math.max(muzzleSpeed * powerScale, 0.01f));
        Vec3 muzzle = RVP_AimContexts.muzzle(aim);
        Vec3 normalMuzzle = muzzle;
        // 观瞄视角射弹原点分离（rvp_sight_fire_disguise）：玩家处于本站观瞄视角开火时，
        // 实际出弹点覆盖为观瞄相机坐标（方向不变=炮管指向=准星方向，消除观瞄离炮闩枢轴的抵近偏差）；
        // 炮口位置本身不进 aimContext，本体枪口烟特效天然留在炮管。查不到有效状态即原样出弹。
        // 范围（2026-09-19 用户定版）：仅 MACHINEGUN 类（机枪/机炮/榴弹/APFSDS）；
        // 火箭/导弹/炸弹暂不适配（含推进段飞行模型，回退炮口出弹与本体准星原逻辑）。
        RVP_SightFireDisguise sightDisguise = kind == RVP_EnumWeaponKind.MACHINEGUN
                ? resolveSightFireDisguise(vehicle, weaponUnit, shooter, level, muzzle)
                : null;
        if (sightDisguise != null) {
            muzzle = sightDisguise.actualSpawn();
        }
        // [RVP] 单发取证（/rvpdebug shotdump 武装后才输出）：判定伪装平移向量是否与弹道平行
        org.ywzj.rvp.debug.RVP_ShotDumpDiag.capture(
                data.getWeaponId() == null ? null : data.getWeaponId().toString(),
                kind == null ? "<null>" : kind.name(),
                muzzle, normalMuzzle, motion, xRot, yRot, sightDisguise);
        RVP_WeaponOriginDebug.noteSpawnInvocation(
                vehicle,
                new RVP_WeaponOriginDebug.ResourceRef(
                        data.getWeaponId() == null ? null : data.getWeaponId().toString(),
                        kind == null ? "<null>" : kind.name()
                ),
                weaponUnit,
                aim,
                muzzle,
                motion,
                xRot,
                yRot,
                includeFireSpread,
                powerScale,
                extraSpread
        );
        var guidanceType = data.getGuidanceData().getGuidanceType();
        LegacyDesignatedTarget designated = switch (guidanceType) {
            case TV -> lockTarget == null && weaponUnit != null
                    ? new LegacyDesignatedTarget(org.ywzj.rvp.guidance.RVP_OpticalLock.groundPoint(shooter, weaponUnit, data),
                    false) : LegacyDesignatedTarget.NONE;
            case ATV -> LegacyDesignatedTarget.NONE;
            default -> resolveLegacyDesignatedTarget(data, kind, shooter, level, aim);
        };
        // 炮兵弹配置的初速就是地图和出膛共用的初速。抵消旧无动力火箭在实体初始化里的倍率。
        Vec3 spawnMotion = data.getMiscData().isArtilleryMap()
                ? RVP_UnguidedBallisticMath.resolveSpawnContextMotion(data, kind, motion) : motion;
        // 调用本项目统一生成核心：旧载具入口只负责解析散布/GPS/挂架上下文，实体接线只保留一份。
        RVP_ProjectileSpawnResult result = spawn(new RVP_ProjectileSpawnContext(
                level, data, kind, entityType.get(), vehicle, weaponUnit, launchUnit, shooter,
                muzzle, new RVP_BaseBullet.AimRot(xRot, yRot), spawnMotion, lockTarget, designated.pos(),
                data.isInheritVehicleVelocity(), weaponUnit != null, muzzle,
                RVP_ProjectileChunkLoadingPolicy.DEFAULT, sightDisguise));
        // [RVP] RADAR 模式上行弹标记：仅"RADAR 模式下发射且成功标记雷达锁目标（≤25m 离地）"的弹参与在途改靶
        // 必须先检查入世结果：构造出对象但 addFreshEntity 被拒绝仍然是发射失败。
        if (!result.spawned()) {
            return null;
        }
        if (designated.radarUplink() && result.projectile() != null) {
            result.projectile().radarUplinkTargeting = true;
        }
        return result.projectile();
    }

    /**
     * 唯一的服务端弹体接线与入世核心。无载具投送必须直接构造 context 调用此方法，
     * 不会触发弹仓、热量、后坐力、武器站锁定或 GPS 消耗。
     */
    public static RVP_ProjectileSpawnResult spawn(RVP_ProjectileSpawnContext context) {
        // 普通发射及既有外部调用不携带服务端炮火任务。
        return spawn(context, null);
    }

    /** 火力支援投送器传入任务 ID，来源在首次预热和任何实体入世事件前固定。 */
    public static RVP_ProjectileSpawnResult spawn(RVP_ProjectileSpawnContext context, @Nullable UUID missionId) {
        RVP_BaseBullet projectile = RVP_ProjectileEntityFactory.create(
                context.weaponKind(), context.entityType(), context.level(), context.weaponData());
        if (projectile == null) {
            RVP_ProjectileSpawnResult.Status status = RVP_ProjectileEntityFactory.supports(context.weaponKind())
                    ? RVP_ProjectileSpawnResult.Status.ENTITY_CREATION_FAILED
                    : RVP_ProjectileSpawnResult.Status.UNSUPPORTED_KIND;
            return new RVP_ProjectileSpawnResult(status, null);
        }

        projectile.initFromWeapon(context.weaponData(), context.weaponKind(), context.sourceVehicle(),
                context.owner(), context.spawnPosition(), context.aim(), context.initialMotion());
        // 观瞄伪装数据必须在 addFreshEntity 前烙上：生成包（writeSpawnData）在客户端开始追踪时即读
        if (context.sightFireDisguise() != null) {
            projectile.rvp$applySightFireDisguise(context.sightFireDisguise());
        }
        // 调用任务管理器查询已验证的吊舱来源，保留终端支援的区域限制。
        if (missionId != null && org.ywzj.rvp.firesupport.server.RVP_FireSupportMissionManager
                .isPodMission(context.level(), missionId)) {
            projectile.markPodFireSupport();
        }
        projectile.setRemoteChunkPathEnabled(
                context.chunkLoadingPolicy() == RVP_ProjectileChunkLoadingPolicy.REMOTE_FIRE_SUPPORT);
        projectile.setShooterWeaponUnit(context.sourceWeaponUnit());
        projectile.initColdLaunch(context.launchWeaponUnit(), context.weaponData().isColdLaunchExempt());
        if (context.launchWeaponUnit() != null && context.wireLaunchFrom() != null) {
            AimContext wireAim = new AimContext();
            wireAim.from = context.wireLaunchFrom();
            // 调用本项目线导挂接初始化：只临时重建所需管口，不把可变 AimContext 存入不可变 context。
            projectile.setWireLaunchUnit(context.launchWeaponUnit(), wireAim);
        }
        projectile.name = Component.translatable(context.weaponData().getName());
        if (context.bindProgrammableAirburst() && context.sourceWeaponUnit() != null) {
            // 2026-10-22：多弹种/分组槽下 getCurrentWeapon() 是外层 multi，其索引与装订时
            // 写入的叶子武器索引不一致（RVP_AirburstInput / C2SSetAirburstRange 均按叶子索引），
            // 必须解到当前选中叶子武器取索引，否则查不到装订距离、空爆不触发。
            int weaponIndex = RVP_WeaponLeafResolver.resolveLeafIndex(context.sourceWeaponUnit());
            // 调用本项目可编程引信存储：只对明确携带真实武器单元的旧载具入口生效。
            projectile.bindProgrammableAirburstRange(context.sourceWeaponUnit(), weaponIndex);
        }

        // 将本次已经获准的指示交给弹体，在入世和速度继承前写入发射初值。
        if (projectile instanceof org.ywzj.rvp.entity.projectile.RVP_MissileEntity missile
                && context.sourceVehicle() != null && context.owner() instanceof net.minecraft.server.level.ServerPlayer player
                && missile.isOpticalMissile() && context.weaponData().getGuidanceData().getGuidanceType()
                        == org.ywzj.rvp.guidance.RVP_EnumGuidanceType.ATV) {
            missile.opticalTrack().bindModels(org.ywzj.rvp.guidance.RVP_AtvBindings.read(
                    player, context.sourceVehicle().getVehicleId()));
        }
        projectile.initializeLaunchTarget(context.lockTarget(), context.designatedTarget(), context.owner());
        Vec3 launchVehicleVelocity = context.inheritVehicleVelocity() && context.sourceVehicle() != null
                ? context.sourceVehicle().getDeltaMovement()
                : Vec3.ZERO;
        // 调用本项目弹体快照入口：把是否继承载机速度固化为发射瞬间的世界速度，供冷发射运动和攻角初始化共用。
        projectile.captureLaunchVehicleVelocity(launchVehicleVelocity);
        if (launchVehicleVelocity.lengthSqr() > 1.0E-12) {
            // 调用本体实体速度入口：保留初始出膛速度与发射瞬间载机速度的合成结果。
            projectile.setDeltaMovement(projectile.getDeltaMovement().add(launchVehicleVelocity));
        }
        projectile.finalizeSpawnOrientation(context.aim());

        RVP_ProjectileLifecycleDebug.noteSpawnReady(projectile, null);
        if (!context.level().addFreshEntity(projectile)) {
            return new RVP_ProjectileSpawnResult(
                    RVP_ProjectileSpawnResult.Status.ADD_TO_WORLD_REJECTED, projectile);
        }
        org.ywzj.rvp.guidance.RVP_MissileDatalinks.registerLaunch(projectile);
        // 调用本项目动态路径加载器：仅在成功入世且最终速度已确定后预热飞行路径。
        projectile.primeDynamicChunkPath();
        return new RVP_ProjectileSpawnResult(RVP_ProjectileSpawnResult.Status.SPAWNED, projectile);
    }

    /**
     * 解析观瞄视角射弹原点分离：玩家状态表命中本站 + 站级配置启用 + 距离帽内，
     * 返回以观瞄相机为实际出弹点、炮口为伪装出发点的伪装数据；任一门不过返回 null（普通出弹）。
     */
    private static RVP_SightFireDisguise resolveSightFireDisguise(AbstractVehicle vehicle, WeaponUnit weaponUnit,
                                                                  LivingEntity shooter, ServerLevel level,
                                                                  Vec3 normalMuzzle) {
        if (weaponUnit == null || !(shooter instanceof ServerPlayer player)) {
            return null;
        }
        WeaponUnit root = weaponUnit.getRootParentWeaponUnit();
        if (root == null) {
            return null;
        }
        RVP_ScopeViewStateTable.ScopeState state = RVP_ScopeViewStateTable.get(player, level.getGameTime());
        if (state == null || state.vehicleId() != vehicle.getId()
                || stationIndexOf(vehicle, root) != state.partUnitIndex()) {
            return null;
        }
        if (!(root.getData() instanceof WeaponUnitDataExt ext) || ext.ywzj_rvp$getSightFireDisguise() == null) {
            return null;
        }
        RVP_SightFireDisguiseConfig config = ext.ywzj_rvp$getSightFireDisguise();
        // 观瞄相机坐标服务端现算（与本体 LocalVehiclePlayer SCOPE 分支同源；partialTick=1 取当前 tick）
        Vec3 sightMuzzle = org.ywzj.rvp.sight.RVP_ScopeOrigin.position(root, 1.0f);
        if (sightMuzzle.distanceTo(vehicle.position()) > config.maxDistance()) {
            return null;
        }
        // ===== 2026-10-24 回退到 2026-09-19 定版（commit b44d5dbc）=====
        // 原始实现：视觉出发点 = 真实炮口，实际出弹点 = 观瞄相机，时长取站配置。
        // 期间加过的「投影到弹道直线」「极近/失真门限」「视觉总开关」「首 tick 不渲染」全部撤回，
        // 便于排查「贴近俯射模型斜飞」的真实来源（当前怀疑曳光补渲，而非本功能）。
        return new RVP_SightFireDisguise(normalMuzzle, sightMuzzle, config.disguiseTicks(), config.blendTicks());
    }

    /** 求武器站在 getPartUnits() 中的序号（与客户端 RVP_ScopeViewSyncClient 同一套站序语义）。 */
    private static int stationIndexOf(AbstractVehicle vehicle, WeaponUnit root) {
        for (int i = 0; i < vehicle.getPartUnits().size(); i++) {
            if (vehicle.getPartUnits().get(i) == root) {
                return i;
            }
        }
        return -1;
    }

    /** 旧入口 designatedTarget 解析结果：坐标 + 是否为 RADAR 模式雷达锁上行点（供弹体打改靶标记）。 */
    private record LegacyDesignatedTarget(@Nullable Vec3 pos, boolean radarUplink) {
        private static final LegacyDesignatedTarget NONE = new LegacyDesignatedTarget(null, false);
    }

    /**
     * [RVP] RADAR 模式上行目标解析：射手处于 RADAR 模式时，GPS 目标不取自装订列表，
     * 而是发射瞬间写为雷达确认硬锁目标（含外置雷达锁）的位置——
     * 位置取 §46 最大 OBB 中心（非载具回退 position+半高），并过 <b>25 格离地门</b>
     * （目标 Y − 所处方块地表 heightmap > 25 不标记，走无 GPS 点回退并提示一次）。
     * 用于鹰击-20 这类反舰弹道导弹的"锁定即打、打后持续修正"。
     */
    @Nullable
    private static Vec3 resolveRadarUplinkTarget(ServerPlayer player, ServerLevel level, AimContext aim) {
        if (!(player.getVehicle() instanceof org.ywzj.vehicle.entity.vehicle.AbstractVehicle vehicle)
                || !(vehicle.getOwnOperatorUnit(player) instanceof WeaponUnit weaponUnit)) {
            return null;
        }
        Entity lockTarget = RVP_RadarRoleHelper.getConfirmedRFHardLockedEntity(weaponUnit);
        if (lockTarget == null || !lockTarget.isAlive()) {
            return null;
        }
        Vec3 pos = RVP_AimPointResolver.resolveLargestObbCenter(lockTarget);
        // 调用统一地形开关，虚拟目标坐标装订不再绕回原版高度图查询。
        if (org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.ignoresTerrainHeight(lockTarget)) return pos;
        double aboveGround = pos.y - level.getHeight(
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                (int) Math.floor(pos.x), (int) Math.floor(pos.z));
        if (aboveGround > RADAR_UPLINK_MAX_HEIGHT_ABOVE_GROUND) {
            // 超过 25 格离地门：不标记（含周期更新同理），提示一次
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    "message.ywzj_rvp.gps.radar_mark_high"), true);
            return null;
        }
        return pos;
    }

    private static LegacyDesignatedTarget resolveLegacyDesignatedTarget(RVP_WeaponData data, RVP_EnumWeaponKind kind,
                                                                       LivingEntity shooter, ServerLevel level, AimContext aim) {
        // [RVP] RADAR 模式优先：GPS 目标 = 雷达确认硬锁位置（≤25 格离地），不经装订列表
        if (data.usesGuidanceType(RVP_EnumGuidanceType.GPS)
                && shooter instanceof ServerPlayer player
                && GPSTargetManager.isMode(shooter, RVP_ClientGPSState.Mode.RADAR)) {
            Vec3 radarTarget = resolveRadarUplinkTarget(player, level, aim);
            if (radarTarget != null) {
                return new LegacyDesignatedTarget(radarTarget, true);
            }
            // 无锁/超高 → 落到下方装订列表（RADAR 进入时已清空，通常为空）→ 回退准星落点
        }
        GPSTarget gps = data.usesGuidanceType(RVP_EnumGuidanceType.GPS)
                ? GPSTargetManager.consumeAssignedTarget(shooter, level.dimension().location()) : null;
        if (gps != null && gps.dimension().equals(level.dimension().location())) {
            if (shooter instanceof ServerPlayer player) {
                // 调用本项目 GPS 同步包：旧载具入口消费目标后立即把剩余列表回传给该玩家。
                RVP_Network.CHANNEL.sendTo(S2CGPSStateSync.of(GPSTargetManager.snapshot(player)),
                        player.connection.connection, net.minecraftforge.network.NetworkDirection.PLAY_TO_CLIENT);
            }
            return new LegacyDesignatedTarget(gps.pos(), false);
        }
        return kind == RVP_EnumWeaponKind.MISSILE
                ? new LegacyDesignatedTarget(RVP_AimContexts.impactPoint(aim), false)
                : LegacyDesignatedTarget.NONE;
    }

    /**
     * 外部遥控起爆指定 UUID 的 RVP 炸弹（飞行态与已部署态均可）。
     *
     * @return 找到活着的 {@link RVP_BombEntity} 并成功触发外部起爆返回 true；实体不存在、类型不符或已死亡返回 false
     */
    public static boolean detonate(ServerLevel level, @Nullable UUID entityId) {
        if (level == null || entityId == null) {
            return false;
        }
        // 调用服务端已加载实体查询；区块未加载或实体已移除时返回 null。
        Entity entity = level.getEntity(entityId);
        if (!(entity instanceof RVP_BombEntity bomb) || !bomb.isAlive()) {
            return false;
        }
        // 调用炸弹的外部起爆入口：仅服务端生效，按现有自定义落点效果与爆炸链结算后移除。
        return bomb.rvp$detonateExternally(null);
    }

    /** 基础发射散布：机枪类按动态散布当前比例取值，其余武器沿用数据配置的固定散布。 */
    private static float resolveFireSpread(RVP_WeaponData data, RVP_EnumWeaponKind kind,
                                           @Nullable RVP_WeaponBase sourceWeapon) {
        if (kind == RVP_EnumWeaponKind.MACHINEGUN && sourceWeapon != null) {
            // 调用本项目动态散布管理：按该武器连续射击累积/停火恢复后的当前散布出弹。
            return RVP_WeaponSpreadManager.effectiveSpread(sourceWeapon);
        }
        return data.getInaccuracy();
    }

    private static float randomSpread(Level level, float spread) {
        if (spread <= 0f) {
            return 0f;
        }
        return (level.random.nextFloat() - 0.5f) * spread;
    }

    /**
     * Random pitch/yaw offset (degrees) for one shotgun volley center; pellets add {@code canister_diff} on top.
     */
    public static float[] sampleSpreadCenter(Level level, float spreadDegrees) {
        return new float[]{
                randomSpread(level, spreadDegrees),
                randomSpread(level, spreadDegrees)
        };
    }

}
