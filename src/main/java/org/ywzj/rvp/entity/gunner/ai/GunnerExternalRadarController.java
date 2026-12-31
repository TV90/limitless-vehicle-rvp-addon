package org.ywzj.rvp.entity.gunner.ai;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.countermeasure.RVP_ChaffJamState;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.entity.gunner.ai.profile.RVP_EnumGunnerFaction;
import org.ywzj.rvp.entity.gunner.behavior.runtime.RVP_GunnerObservationService;
import org.ywzj.rvp.ext.RadarUnitDataExt;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import org.ywzj.rvp.radar.RVP_AspectRcs;
import org.ywzj.rvp.radar.RVP_ExternalRadarLinkHelper;
import org.ywzj.rvp.radar.RVP_RadarRoleHelper;
import org.ywzj.rvp.uav.RVP_DeployableUavService;
import org.ywzj.rvp.vehicle.BoneModuleType;
import org.ywzj.rvp.vehicle.RVP_BoneModuleStateTable;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

public final class GunnerExternalRadarController {

    private GunnerExternalRadarController() {}

    public static void tick(GunnerEntity gunner,
                            AbstractVehicle launcher,
                            @Nullable WeaponUnit weaponUnit,
                            @Nullable Entity target,
                            boolean driverAi,
                            RVP_GunnerObservationService observations) {
        if (!driverAi || launcher.level().isClientSide() || weaponUnit == null) {
            return;
        }
        WeaponUnit root = weaponUnit.getRootParentWeaponUnit();
        if (root.getFireControlSensorType() != WeaponUnitData.FireControlSensorType.RF) {
            return;
        }

        // AI 可开机和改锁的设备仅限直属雷达车，母车共享的航迹不转交控制权。
        AbstractVehicle relayVehicle = RVP_ExternalRadarLinkHelper.getLinkedChildRelay(launcher).orElse(null);
        if ((relayVehicle == null || relayVehicle.isRemoved() || !relayVehicle.isAlive() || relayVehicle.isDestroyed())
                && gunner.tickCount % 20 == 0) {
            RVP_DeployableUavService.deployLinkedUav(launcher, gunner);
            relayVehicle = RVP_ExternalRadarLinkHelper.getLinkedChildRelay(launcher).orElse(null);
        }
        if (relayVehicle == null || relayVehicle.isRemoved() || !relayVehicle.isAlive() || relayVehicle.isDestroyed()) {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                RVP_GunnerLockDebug.logRelay(launcher, "RELAY_DOWN", null,
                        relayVehicle == null ? "无可用中继载具" : "中继载具已失效");
            }
            clearExternalLock(root, null);
            return;
        }

        turnOnRelayRadars(relayVehicle);
        // 2026-09-16 搜索中继定版：火控中继（如 IRIST TADS，radar_role 非 search）走原
        // 落锁/发射授权链路；仅搜索中继（如 96L6，radar_role=search → getPreferredRelayLockRadar
        // 返回 null）改走搜索分支——只喂探测表（RADAR_SEARCH "S400"）与指示目标（gunner
        // 转炮口），绝不落锁：无锁则 prepareLaunchLock 的 RF 授权失败，导弹不会发射，
        // 玩家 RWR 也不会出现 96L6 的锁定告警。
        RadarUnit lockRadar = RVP_ExternalRadarLinkHelper.getPreferredRelayLockRadar(relayVehicle);
        RadarUnit relayRadar = lockRadar != null
                ? lockRadar
                : RVP_ExternalRadarLinkHelper.getPreferredRelaySearchRadar(relayVehicle);
        if (relayRadar == null) {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                RVP_GunnerLockDebug.logRelay(launcher, "RELAY_DOWN", null, "中继无可用雷达");
            }
            clearExternalLock(root, relayVehicle);
            recordRelaySearchContact(launcher, null);
            return;
        }

        Entity lockTarget = observations.normalizeTarget(target);
        // 人员归并为车体后按车体身份重新核对，普通乘客无法改变整车归属。
        if (lockTarget != null) {
            var relation = observations.managedRelation(lockTarget);
            if (relation != null && relation != RVP_EnumIffRelation.HOSTILE) lockTarget = null;
        }
        if (lockTarget == null || !lockTarget.isAlive()) {
            // gunner 索敌半径太小（默认 96 格），无自身雷达的发射车只能靠外置雷达：
            // 直接按中继雷达扫描范围找最近敌对载具作为锁定目标，保证 RWR 告警生效
            lockTarget = findRelayScanTarget(launcher, relayVehicle, relayRadar, gunner, observations);
        }
        if (lockTarget == null || !lockTarget.isAlive()) {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                RVP_GunnerLockDebug.logRelay(launcher, "RELAY_UNLOCKED", null, "无有效锁目标");
            }
            clearExternalLock(root, relayVehicle);
            recordRelaySearchContact(launcher, null);
            return;
        }
        boolean searchOnly = lockRadar == null;
        if (searchOnly ? !isWithinRelaySearchVolume(relayRadar, lockTarget)
                       : !isWithinRelayLockVolume(relayRadar, lockTarget)) {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                RVP_GunnerLockDebug.logRelay(launcher, "RELAY_UNLOCKED", lockTarget, "目标在中继锁体积外");
            }
            clearExternalLock(root, relayVehicle);
            recordRelaySearchContact(launcher, null);
            return;
        }

        if (org.ywzj.rvp.radar.RVP_RadarOcclusion.isOccluded(relayRadar, lockTarget)) {
            clearExternalLock(root, relayVehicle);
            recordRelaySearchContact(launcher, null);
            return;
        }
        relayRadar.detect(lockTarget);
        if (searchOnly) {
            // 搜索中继：只喂探测表 + 记录指示接触，不落锁、不写发射授权。
            recordRelaySearchContact(launcher, lockTarget);
            return;
        }
        // 箔条禁锁期：目标被箔条干扰脱锁后短时间内不可被选中/锁定（仍可被扫描），
        // 否则炮手 AI 每 tick 重锁会令脱锁瞬间被还原，雷达看起来"怎么都脱不了锁"
        if (RVP_ChaffJamState.isInCooldown(lockTarget.getUUID(), launcher.level().getGameTime())) {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                RVP_GunnerLockDebug.logRelay(launcher, "RELAY_UNLOCKED", lockTarget, "箔条禁锁期");
            }
            clearExternalLock(root, relayVehicle);
            return;
        }
        if (!RVP_RadarRoleHelper.entityMatches(lockRadar.getLockedEntity(), lockTarget.getId())) {
            lockRadar.setLockedEntity(lockTarget);
        }
        if (!RVP_RadarRoleHelper.entityMatches(root.getLockedEntity(), lockTarget.getId())) {
            root.setLockedEntity(lockTarget);
        }
        RVP_WeaponLockStateTable.setExternalRadarRequestedEntityId(root, lockTarget.getId());
        RVP_WeaponLockStateTable.setExternalRadarLockedEntityId(root, lockTarget.getId());
        if (FMLEnvironment.dist == Dist.CLIENT) {
            // 按锁目标变化触发：换目标/从无到有才记一条，稳态持锁不刷日志
            RVP_GunnerLockDebug.logRelay(launcher, "RELAY_LOCKED", lockTarget,
                    String.format("dist=%.0f", relayVehicle.position().distanceTo(lockTarget.position())));
        }
    }

    /** 搜索中继接触侧表：launcher 实体 id → 最近指示接触（目标实体 id + 记录 game time）。 */
    private static final java.util.Map<Integer, SearchContact> SEARCH_CONTACTS = new java.util.HashMap<>();
    /** 指示接触新鲜度（tick）：超时视为中继已丢失该接触，gunner 不再据此转炮口。 */
    private static final long SEARCH_CONTACT_FRESH_TICKS = 40L;

    private record SearchContact(int targetEntityId, long gameTick) {
    }

    private static void recordRelaySearchContact(AbstractVehicle launcher, @Nullable Entity target) {
        if (target == null) {
            SEARCH_CONTACTS.remove(launcher.getId());
        } else {
            SEARCH_CONTACTS.put(launcher.getId(),
                    new SearchContact(target.getId(), launcher.level().getGameTime()));
        }
        if (FMLEnvironment.dist == Dist.CLIENT) {
            RVP_GunnerLockDebug.logRelaySearch(launcher, target);
        }
    }

    /**
     * 读取搜索中继的当前指示接触（供 gunner 仅瞄准/转炮口用，2026-09-16 搜索中继定版）：
     * 服务端按实体 id 解析，超过 {@link #SEARCH_CONTACT_FRESH_TICKS} 未刷新视为失效。
     */
    @Nullable
    public static Entity getRelaySearchContact(AbstractVehicle launcher) {
        SearchContact contact = SEARCH_CONTACTS.get(launcher.getId());
        if (contact == null
                || launcher.level().getGameTime() - contact.gameTick() > SEARCH_CONTACT_FRESH_TICKS) {
            return null;
        }
        // 调用统一目标查询，搜索中继指示也可以指向虚拟中段记录。
        Entity entity = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.resolve(launcher.level(), contact.targetEntityId());
        return entity != null && entity.isAlive() ? entity : null;
    }

    /** 行为计划退出时清除发射架关联的外置锁定与搜索中继接触。 */
    public static void clearForExit(AbstractVehicle launcher, WeaponUnit weaponUnit) {
        WeaponUnit root = weaponUnit.getRootParentWeaponUnit();
        AbstractVehicle relayVehicle = RVP_ExternalRadarLinkHelper.getLinkedChildRelay(launcher).orElse(null);
        clearExternalLock(root, relayVehicle);
        recordRelaySearchContact(launcher, null);
    }

    private static void turnOnRelayRadars(AbstractVehicle relayVehicle) {
        if (relayVehicle.isDestroyed()) {
            return;
        }
        // 保证中继车供电：本体 RadarUnit.tickScan（RADAR_SEARCH 告警）与
        // WeaponUnit.tick（RADAR_LOCK 告警）都需要 hasPower
        if (!relayVehicle.isEngineOn()) {
            relayVehicle.toggleEngine(true);
        }
        for (PartUnit<?> partUnit : relayVehicle.getPartUnits()) {
            if (partUnit instanceof RadarUnit radarUnit && !radarUnit.isOn()
                    // [RVP] 雷达骨骼部件：RADAR 模块被击毁的雷达不接受自动开机
                    // （中继链经 RVP_ExternalRadarSyncService.hasAnyRadarOn 自然断开）
                    && RVP_BoneModuleStateTable.isModuleActive(
                            relayVehicle.getUUID(), radarUnit.getId(), BoneModuleType.RADAR)) {
                radarUnit.toggle(true);
            }
        }
    }

    /**
     * 按中继雷达扫描范围（maxScanDistance，可达数千格）找最近敌对载具。
     * 绕开 gunner 默认 96 格索敌半径；锁定仅是雷达告警，不施加创造模式保护过滤。
     */
    @Nullable
    private static Entity findRelayScanTarget(AbstractVehicle launcher, AbstractVehicle relayVehicle,
                                              RadarUnit lockRadar, GunnerEntity gunner,
                                              RVP_GunnerObservationService observations) {
        double maxRange = lockRadar.getMaxScanDistance();
        if (maxRange <= 0) {
            return null;
        }
        Vec3 radarPos = lockRadar.worldRadarPosition();
        if (!(relayVehicle.level() instanceof net.minecraft.server.level.ServerLevel)) {
            return null;
        }
        // O(实体) 遍历已加载载具，替代 ±maxRange（可达数千格）立方体 getEntities（O(箱子截面)）
        // 目的：分角度 RCS（2026-09-16）——中继落锁距离同样吃目标隐身因子（正面隐身超出
        // maxRange × combined 的载具不落锁、不触发 RWR 锁定），与 AI 索敌门保持一致，
        // 消除"RWR 显示被锁定但 gunner 不开火"的两链不对称。
        Entity best = null;
        double bestDistSqr = Double.MAX_VALUE;
        for (Entity entity : observations.loadedEntities()) {
            if (!(entity instanceof AbstractVehicle vehicle) || !vehicle.isAlive() || vehicle.isDestroyed()) {
                continue;
            }
            if (entity == launcher || entity == relayVehicle) {
                continue;
            }
            if (!isHostileRelayTarget(launcher, entity, gunner, observations)) {
                continue;
            }
            double effectiveRange = maxRange * RVP_AspectRcs.detectionFactor(vehicle, radarPos);
            Vec3 center = entity.getBoundingBox().getCenter();
            // 外接雷达的目标范围与本机雷达一致。
            double distSqr = RVP_AspectRcs.radarDistanceSqr(entity, radarPos, center);
            if (distSqr > effectiveRange * effectiveRange) {
                continue;
            }
            if (distSqr < bestDistSqr) {
                bestDistSqr = distSqr;
                best = entity;
            }
        }
        return best;
    }

    /** 敌对判定：不同队且（ENEMY faction 无差别 / 非自己人载具）。 */
    private static boolean isHostileRelayTarget(AbstractVehicle launcher, Entity entity, GunnerEntity gunner,
                                                RVP_GunnerObservationService observations) {
        // 局内只接受权威敌方，禁止回查记分板。
        var relation = observations.managedRelation(entity);
        if (relation != null) return relation == RVP_EnumIffRelation.HOSTILE;
        Team launcherTeam = observations.team(launcher);
        Team targetTeam = observations.team(entity);
        if (launcherTeam != null && targetTeam != null && launcherTeam.isAlliedTo(targetTeam)) {
            return false;
        }
        if (gunner.getProfileFaction() != RVP_EnumGunnerFaction.ENEMY && gunner.isOwnedBy(entity)) {
            return false;
        }
        return true;
    }

    private static boolean isWithinRelayLockVolume(RadarUnit radarUnit, Entity target) {
        Vec3 radarPos = radarUnit.worldRadarPosition();
        Vec3 targetPos = target.getBoundingBox().getCenter();
        double maxRange = radarUnit.getMaxScanDistance();
        // 保持搜索与锁定阶段的距离判定一致。
        if (RVP_AspectRcs.radarDistanceSqr(target, radarPos, targetPos) > maxRange * maxRange) {
            return false;
        }
        if (!isWithinScanHeight(radarUnit, target, targetPos)) {
            return false;
        }
        Vec2 aimRot = radarUnit.aimRot(targetPos);
        float yMin = radarUnit.getYRotMin();
        float yMax = radarUnit.getYRotMax();
        float y = normalizeYawForLimits((float) aimRot.y, yMin, yMax);
        if (!isYawWithin(y, yMin, yMax)) {
            return false;
        }
        // MC 约定负俯仰=仰角（目标在上方）。SAM 中继雷达 x_rot_min 常为 0 只允许向下扫描，
        // 会把高空目标（aimRot.x<0）全拒掉；这里放开到 ±90 让中继雷达能锁定上方目标。
        return Math.abs(aimRot.x) <= 90;
    }

    /**
     * 搜索中继接触有效性（2026-09-16 搜索中继定版）：与
     * {@link #isWithinRelayLockVolume} 同构，但距离按**烧穿距离**判定——
     * maxScanDistance × 目标综合隐身因子（与 {@link #findRelayScanTarget} 的
     * effectiveRange 同源）：隐身目标飞出其因子距离后中继即"丢失"该接触，
     * gunner 不再据此转炮口（ acquire 门控 + retain 门控一致，无烧穿盲区）。
     */
    private static boolean isWithinRelaySearchVolume(RadarUnit radarUnit, Entity target) {
        Vec3 radarPos = radarUnit.worldRadarPosition();
        Vec3 targetPos = target.getBoundingBox().getCenter();
        double maxRange = radarUnit.getMaxScanDistance();
        double effectiveRange = maxRange * RVP_AspectRcs.detectionFactor(
                target instanceof AbstractVehicle targetVehicle ? targetVehicle : null, radarPos);
        // 保持搜索与锁定阶段的距离判定一致。
        if (RVP_AspectRcs.radarDistanceSqr(target, radarPos, targetPos) > effectiveRange * effectiveRange) {
            return false;
        }
        if (!isWithinScanHeight(radarUnit, target, targetPos)) {
            return false;
        }
        Vec2 aimRot = radarUnit.aimRot(targetPos);
        float yMin = radarUnit.getYRotMin();
        float yMax = radarUnit.getYRotMax();
        float y = normalizeYawForLimits((float) aimRot.y, yMin, yMax);
        if (!isYawWithin(y, yMin, yMax)) {
            return false;
        }
        return Math.abs(aimRot.x) <= 90;
    }

    private static float getScanMinHeight(RadarUnit radarUnit) {
        RadarUnitData data = radarUnit.getData();
        return data instanceof RadarUnitDataExt ext ? ext.ywzj_rvp$getScanMinHeight() : 25f;
    }

    private static float getScanMaxHeight(RadarUnit radarUnit) {
        RadarUnitData data = radarUnit.getData();
        return data instanceof RadarUnitDataExt ext ? ext.ywzj_rvp$getScanMaxHeight() : 10000f;
    }

    /** 委托公共实现（2026-10-03）：scan_sea 海面搜索旁路在 RVP_RadarScanHelper 统一维护，防多副本漂移。 */
    private static boolean isWithinScanHeight(RadarUnit radarUnit, Entity target, Vec3 targetPos) {
        return org.ywzj.rvp.radar.RVP_RadarScanHelper.isWithinScanHeight(radarUnit, target, targetPos);
    }

    private static boolean isYawWithin(float y, float yMin, float yMax) {
        if (yMax - yMin >= 360.0f) {
            return true;
        }
        return y >= yMin && y <= yMax;
    }

    private static float normalizeYawForLimits(float yaw, float yMin, float yMax) {
        if (yMax - yMin >= 360.0f) {
            return yaw;
        }
        boolean prefer360Space = yMin >= 0.0f && yMax > 180.0f;
        if (prefer360Space && yaw < 0.0f) {
            return yaw + 360.0f;
        }
        return yaw;
    }

    private static void clearExternalLock(WeaponUnit root,
                                          @Nullable AbstractVehicle relayVehicle) {
        int requestedId = RVP_WeaponLockStateTable.getExternalRadarRequestedEntityId(root);
        int lockedId = RVP_WeaponLockStateTable.getExternalRadarLockedEntityId(root);
        Entity localRadarLocked = RVP_RadarRoleHelper.getLockedRadarEntity(root);
        boolean localRadarKeepsLock = RVP_RadarRoleHelper.entityMatches(localRadarLocked, requestedId)
                || RVP_RadarRoleHelper.entityMatches(localRadarLocked, lockedId);
        if (!localRadarKeepsLock
                && (RVP_RadarRoleHelper.entityMatches(root.getLockedEntity(), requestedId)
                || RVP_RadarRoleHelper.entityMatches(root.getLockedEntity(), lockedId))) {
            root.setLockedEntity(null);
        }
        RVP_WeaponLockStateTable.clearExternalRadarRequestedEntityId(root);
        RVP_WeaponLockStateTable.clearExternalRadarLockedEntityId(root);
        if (relayVehicle == null) {
            return;
        }
        for (PartUnit<?> partUnit : relayVehicle.getPartUnits()) {
            if (partUnit instanceof RadarUnit radarUnit && radarUnit.getLockedEntity() != null) {
                radarUnit.setLockedEntity(null);
            }
        }
    }
}
