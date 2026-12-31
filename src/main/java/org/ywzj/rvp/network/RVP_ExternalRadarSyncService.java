package org.ywzj.rvp.network;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.entity.gunner.ai.profile.RVP_EnumGunnerFaction;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.ext.RadarUnitDataExt;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import org.ywzj.rvp.radar.RVP_ExternalRadarLinkHelper;
import org.ywzj.rvp.radar.RVP_RadarOcclusion;
import org.ywzj.rvp.radar.RVP_RadarRoleHelper;
import org.ywzj.rvp.radar.RVP_RadarScanHelper;
import org.ywzj.rvp.util.RVP_RadarContactHelper;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.seeker.Radar;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_ExternalRadarSyncService {
    private static final int SYNC_INTERVAL_TICKS = 5;

    private RVP_ExternalRadarSyncService() {}

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (event.getServer().getTickCount() % SYNC_INTERVAL_TICKS != 0) {
            return;
        }
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            if (player.isSpectator() || player.serverLevel() == null) {
                continue;
            }
            RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), buildSnapshot(player));
        }
    }

    private static S2CExternalRadarSnapshot buildSnapshot(ServerPlayer player) {
        S2CExternalRadarSnapshot msg = new S2CExternalRadarSnapshot();
        msg.dimension = player.serverLevel().dimension().location();
        // 所有战术包共用接收者版本，清空包也要带版本。
        msg.scope = RVP_TacticalRevealSyncService.scope(player);
        if (!(player.getVehicle() instanceof AbstractVehicle launcher)) {
            return msg;
        }
        AbstractVehicle relayVehicle = RVP_ExternalRadarLinkHelper.getLinkedRelayVehicle(launcher).orElse(null);
        if (relayVehicle == null || relayVehicle.isRemoved() || !relayVehicle.isAlive() || relayVehicle.isDestroyed()) {
            return msg;
        }
        // 雷达车驾驶员接管期间，母车旁座不能用自己的空请求清除同一部中继雷达的照射。
        if (relayVehicle.getDriver() instanceof ServerPlayer pilot
                && "radar_relay".equals(org.ywzj.rvp.uav.RVP_LinkedUavStateTable.getDatalinkRole(relayVehicle))
                && org.ywzj.rvp.uav.RVP_DeployableUavService.activeParent(pilot) == launcher) return msg;
        // 对局内必须有本席位的访问权，不能通过遗留中继关系读取已被缴获的载具。
        var identity = RVP_IffApi.identityOf(player);
        if (identity != null && (!identity.canShareMarks() || resolveCurrentWeaponUnit(player, launcher) == null
                || !RVP_IffApi.relation(player, launcher).friendly()
                || !RVP_IffApi.relation(player, relayVehicle).friendly())) return msg;
        msg.launcherVehicleUuid = launcher.getUUID();
        msg.relayVehicleUuid = relayVehicle.getUUID();
        msg.relayRadarOn = hasAnyRadarOn(relayVehicle);
        // 航迹共享不传递操作权，只有允许远控的直属雷达车才处理接收方的改锁和清锁。
        boolean controlRelay = RVP_ExternalRadarLinkHelper.getLinkedChildRelay(launcher).orElse(null) == relayVehicle;
        if (!msg.relayRadarOn) {
            if (controlRelay) clearExternalLockStateForRelayOff(player, launcher, relayVehicle, msg);
            msg.entries = List.of();
            msg.sectors = List.of();
            return msg;
        }
        msg.entries = collectEntries(player, launcher, relayVehicle);
        if (controlRelay) syncExternalLockState(player, launcher, relayVehicle, msg);
        msg.sectors = collectSectors(relayVehicle);
        return msg;
    }

    private static void syncExternalLockState(ServerPlayer player,
                                              AbstractVehicle launcher,
                                              AbstractVehicle relayVehicle,
                                              S2CExternalRadarSnapshot msg) {
        WeaponUnit weaponUnit = resolveCurrentWeaponUnit(player, launcher);
        if (weaponUnit == null) {
            clearRelayLock(relayVehicle);
            return;
        }
        WeaponUnit root = weaponUnit.getRootParentWeaponUnit();
        if (root == null
                || root.getFireControlSensorType() != WeaponUnitData.FireControlSensorType.RF) {
            clearRelayLock(relayVehicle);
            return;
        }

        int requestedId = RVP_WeaponLockStateTable.getExternalRadarRequestedEntityId(root);
        msg.requestedEntityId = requestedId;
        if (requestedId == Integer.MIN_VALUE) {
            RVP_WeaponLockStateTable.clearExternalRadarLockedEntityId(root);
            clearRelayLock(relayVehicle);
            return;
        }

        // 与外置锁请求、在飞弹照射共用真实和虚拟目标查询。
        Entity target = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.resolve(launcher.level(), requestedId);
        if (target == null || !target.isAlive()) {
            RVP_WeaponLockStateTable.clearExternalRadarRequestedEntityId(root);
            RVP_WeaponLockStateTable.clearExternalRadarLockedEntityId(root);
            clearRelayLock(relayVehicle);
            if (RVP_RadarRoleHelper.entityMatches(root.getLockedEntity(), requestedId)) {
                root.setLockedEntity(null);
            }
            msg.requestedEntityId = Integer.MIN_VALUE;
            return;
        }

        if (!RVP_RadarRoleHelper.entityMatches(root.getLockedEntity(), requestedId)) {
            root.setLockedEntity(target);
        }

        RadarUnit relayLockRadar = RVP_ExternalRadarLinkHelper.getPreferredRelayLockRadar(relayVehicle);
        if (relayLockRadar == null) {
            RVP_WeaponLockStateTable.clearExternalRadarLockedEntityId(root);
            return;
        }
        if (RVP_RadarOcclusion.isOccluded(relayLockRadar, target)) {
            RVP_RadarOcclusion.breakLockForOccluded(relayLockRadar, target);
            RVP_WeaponLockStateTable.clearExternalRadarRequestedEntityId(root);
            RVP_WeaponLockStateTable.clearExternalRadarLockedEntityId(root);
            msg.requestedEntityId = Integer.MIN_VALUE;
            msg.lockedEntityId = Integer.MIN_VALUE;
            return;
        }

        // 复用同一确认入口，已确认的雷达锁供母车和子车操作界面共同读取。
        if (RVP_ExternalRadarLinkHelper.confirmRelayContact(root, relayLockRadar, target)) {
            msg.lockedEntityId = requestedId;
            return;
        }

        if (relayLockRadar.getLockedEntity() != null) {
            relayLockRadar.setLockedEntity(null);
        }
        RVP_WeaponLockStateTable.clearExternalRadarLockedEntityId(root);
    }

    @Nullable
    private static WeaponUnit resolveCurrentWeaponUnit(ServerPlayer player, AbstractVehicle launcher) {
        PartUnit<?> partUnit = launcher.getOwnOperatorUnit(player);
        if (!(partUnit instanceof WeaponUnit weaponUnit)) {
            return null;
        }
        return weaponUnit.getRootParentWeaponUnit();
    }

    private static void clearRelayLock(@Nullable AbstractVehicle relayVehicle) {
        RadarUnit relayLockRadar = RVP_ExternalRadarLinkHelper.getPreferredRelayLockRadar(relayVehicle);
        if (relayLockRadar != null && relayLockRadar.getLockedEntity() != null) {
            relayLockRadar.setLockedEntity(null);
        }
    }

    private static boolean hasAnyRadarOn(AbstractVehicle relayVehicle) {
        for (PartUnit<?> partUnit : relayVehicle.getPartUnits()) {
            if (partUnit instanceof RadarUnit radarUnit && radarUnit.isOn()) {
                return true;
            }
        }
        return false;
    }

    private static void clearExternalLockStateForRelayOff(ServerPlayer player,
                                                          AbstractVehicle launcher,
                                                          AbstractVehicle relayVehicle,
                                                          S2CExternalRadarSnapshot msg) {
        msg.requestedEntityId = Integer.MIN_VALUE;
        msg.lockedEntityId = Integer.MIN_VALUE;

        WeaponUnit weaponUnit = resolveCurrentWeaponUnit(player, launcher);
        if (weaponUnit != null) {
            WeaponUnit root = weaponUnit.getRootParentWeaponUnit();
            if (root != null) {
                int requestedId = RVP_WeaponLockStateTable.getExternalRadarRequestedEntityId(root);
                if (RVP_RadarRoleHelper.entityMatches(root.getLockedEntity(), requestedId)) {
                    root.setLockedEntity(null);
                }
                RVP_WeaponLockStateTable.clearExternalRadarRequestedEntityId(root);
                RVP_WeaponLockStateTable.clearExternalRadarLockedEntityId(root);
            }
        }

        for (PartUnit<?> partUnit : relayVehicle.getPartUnits()) {
            if (partUnit instanceof RadarUnit radarUnit && radarUnit.getLockedEntity() != null) {
                radarUnit.setLockedEntity(null);
            }
        }
    }

    private static List<S2CExternalRadarSnapshot.Entry> collectEntries(ServerPlayer player,
                                                                       AbstractVehicle launcher,
                                                                       AbstractVehicle relayVehicle) {
        // 同一批航迹按本局过滤，旧事件不能借中继重新出现。
        var match = RVP_IffApi.findMatch(player.serverLevel());
        Map<Integer, S2CExternalRadarSnapshot.Entry> byEntityId = new LinkedHashMap<>();
        for (PartUnit<?> partUnit : relayVehicle.getPartUnits()) {
            if (!(partUnit instanceof RadarUnit radarUnit) || !radarUnit.isOn()) {
                continue;
            }
            // 扫描只发生在来源车本机，HUD 与远距实体同步复用同一轮真实探测结果。
            List<Entity> detectedEntities = scanTargets(radarUnit, relayVehicle);
            detectedEntities.removeIf(entity -> !shouldIncludeTarget(launcher, relayVehicle, entity));
            RVP_RadarScanHelper.publishScanContacts(radarUnit, detectedEntities);
            for (Entity entity : detectedEntities) {
                if (!RVP_IffApi.allowsContact(match, entity)) {
                    continue;
                }
                S2CExternalRadarSnapshot.Entry entry = toEntry(player, radarUnit, entity);
                S2CExternalRadarSnapshot.Entry existing = byEntityId.get(entity.getId());
                if (existing == null || (existing.nctrLabel().isBlank() && !entry.nctrLabel().isBlank())) {
                    byEntityId.put(entity.getId(), entry);
                }
            }
        }
        return new ArrayList<>(byEntityId.values());
    }

    private static List<S2CExternalRadarSnapshot.RadarSector> collectSectors(AbstractVehicle relayVehicle) {
        List<S2CExternalRadarSnapshot.RadarSector> sectors = new ArrayList<>();
        for (PartUnit<?> partUnit : relayVehicle.getPartUnits()) {
            if (!(partUnit instanceof RadarUnit radarUnit) || !radarUnit.isOn() || radarUnit.isUiHide()) {
                continue;
            }
            Vec3 pos = radarUnit.worldRadarPosition();
            float yaw = radarUnit.worldRot(radarUnit.getXRot(), radarUnit.getYRot()).y;
            float yRotMin = radarUnit.getYRotMin();
            float yRotMax = radarUnit.getYRotMax();
            sectors.add(new S2CExternalRadarSnapshot.RadarSector(
                    radarUnit.getId(),
                    pos.x,
                    pos.y,
                    pos.z,
                    yaw,
                    yRotMin,
                    yRotMax,
                    radarUnit.getMaxScanDistance()
            ));
        }
        return sectors;
    }

    private static List<Entity> scanTargets(RadarUnit radarUnit, AbstractVehicle relayVehicle) {
        RadarUnitData data = radarUnit.getData();
        boolean phaseMode = data instanceof RadarUnitDataExt ext
                && "phase".equalsIgnoreCase(ext.ywzj_rvp$getScanAnimationMode());
        Iterable<Entity> allEntities = relayVehicle.level() instanceof net.minecraft.server.level.ServerLevel sl
                ? org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.allEntities(sl) : List.of();
        // phase 模式改 O(实体) 扫描（避免 ±maxScanDistance 大箱子）；非 phase 保留本体 detectTargets
        List<Entity> targets = phaseMode
                ? RVP_RadarScanHelper.scanRadarArea(allEntities, relayVehicle, radarUnit.worldRadarPosition(),
                radarUnit.getMaxScanDistance(), (entity, pos) -> isWithinRelayRadarVolume(radarUnit, entity, pos, true))
                : Radar.detectTargets(relayVehicle, radarUnit.worldRadarPosition(), radarUnit.getMaxScanDistance(), radarUnit.isAntiGround(),
                pos -> isWithinRelayRadarVolume(radarUnit, null, pos, false));
        targets.removeIf(entity -> entity instanceof RVP_BaseBullet bullet && !bullet.isRadarDetectableAmmo());
        if (RVP_RadarScanHelper.isVehicleOnly(radarUnit)) {
            targets.removeIf(entity -> !(entity instanceof AbstractVehicle));
        } else {
            // 调用主雷达共用的弹药扫描，真实与虚拟目标均保留相同信号、扫描线和高度限制。
            RVP_RadarScanHelper.appendRvpAmmoTargets(radarUnit, targets, allEntities, !phaseMode);
            // 干扰物雷达可扫描性：热焰弹不入表、箔条入表
            RVP_RadarScanHelper.filterRadarInvisibleDecoys(targets);
            RVP_RadarScanHelper.appendRadarVisibleChaffDecoys(radarUnit, targets, allEntities);
        }
        // 相控阵和常规外接雷达都按当前方位和开舱状态筛选新目标。
        Vec3 origin = radarUnit.worldRadarPosition();
        targets.removeIf(e -> !org.ywzj.rvp.radar.RVP_RadarRoleHelper.entityMatches(radarUnit.getLockedEntity(), e.getId())
                && org.ywzj.rvp.radar.RVP_AspectRcs.outsideDetectionRange(e, origin, radarUnit.getMaxScanDistance()));
        RVP_RadarOcclusion.filterOccluded(radarUnit, targets);
        return targets;
    }

    private static boolean isWithinRelayRadarVolume(RadarUnit radarUnit, Entity target, Vec3 targetPos, boolean phaseMode) {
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
        if (Math.abs(aimRot.x - radarUnit.getXRot()) > radarUnit.getScanSectorAngle() / 2.0f) {
            return false;
        }
        if (!phaseMode && radarUnit.getYRotSpeed() > 0f && Math.abs(y - radarUnit.getYRot()) > radarUnit.getYRotSpeed() / 2.0f) {
            return false;
        }
        return true;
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

    /** 委托公共实现（2026-10-03）：scan_sea 海面搜索旁路在 RVP_RadarScanHelper 统一维护，防多副本漂移。 */
    private static boolean isWithinScanHeight(RadarUnit radarUnit, Entity target, Vec3 targetPos) {
        return org.ywzj.rvp.radar.RVP_RadarScanHelper.isWithinScanHeight(radarUnit, target, targetPos);
    }

    private static boolean shouldIncludeTarget(AbstractVehicle launcher, AbstractVehicle relayVehicle, Entity entity) {
        if (entity == null || !entity.isAlive()) {
            return false;
        }
        if (entity == launcher || entity == relayVehicle) {
            return false;
        }
        // 被动电子战假目标：归属方与其友方不可见（§7.3 过滤）；敌对方可见
        if (entity instanceof org.ywzj.rvp.entity.ecm.RVP_EcmDecoyEntity decoy
                && !org.ywzj.rvp.ecm.RVP_EcmIff.isDecoyHostileTo(decoy, launcher)) {
            return false;
        }
        if (entity instanceof AbstractVehicle vehicle) {
            if (vehicle.getUUID().equals(launcher.getUUID()) || vehicle.getUUID().equals(relayVehicle.getUUID())) {
                return false;
            }
        }
        return true;
    }

    private static S2CExternalRadarSnapshot.Entry toEntry(ServerPlayer player, RadarUnit radarUnit, Entity entity) {
        Vec3 center = entity.getBoundingBox().getCenter();
        Vec3 velocity = entity.getDeltaMovement();
        return new S2CExternalRadarSnapshot.Entry(
                entity.getId(),
                resolveNctrLabel(radarUnit, entity),
                classify(player, entity),
                entity instanceof RVP_BaseBullet || RVP_RadarContactHelper.isHbmMissile(entity),
                center.x,
                center.y,
                center.z,
                velocity.x,
                velocity.y,
                velocity.z
        );
    }

    private static S2CExternalRadarSnapshot.Affiliation classify(ServerPlayer player, Entity entity) {
        // 对局身份包含历史归属，未知不能由原版队伍或本地来源覆盖。
        var relation = RVP_IffApi.managedRelation(player, entity);
        if (relation != null) return switch (relation) {
            case OWN -> S2CExternalRadarSnapshot.Affiliation.OWN;
            case FRIENDLY -> S2CExternalRadarSnapshot.Affiliation.FRIEND;
            case HOSTILE -> S2CExternalRadarSnapshot.Affiliation.HOSTILE;
            case UNKNOWN -> S2CExternalRadarSnapshot.Affiliation.UNKNOWN;
        };
        AbstractVehicle playerVehicle = player.getVehicle() instanceof AbstractVehicle vehicle ? vehicle : null;
        if (entity == player || entity == playerVehicle) {
            return S2CExternalRadarSnapshot.Affiliation.OWN;
        }
        if (entity instanceof RVP_BaseBullet bullet) {
            if (bullet.getOwner() == player || (playerVehicle != null && bullet.getShooterVehicle() == playerVehicle)) {
                return S2CExternalRadarSnapshot.Affiliation.OWN;
            }
        }
        if (RVP_RadarContactHelper.forceHostileIff(entity)) {
            return S2CExternalRadarSnapshot.Affiliation.HOSTILE;
        }
        if (isAllied(player, entity.getTeam())) {
            return S2CExternalRadarSnapshot.Affiliation.FRIEND;
        }
        // 检查载具驾驶员是否为 Gunner，并依据其 faction 判定敌我
        if (entity instanceof AbstractVehicle vehicle) {
            if (vehicle.getDriver() instanceof GunnerEntity gunner) {
                RVP_EnumGunnerFaction faction = gunner.getProfileFaction();
                if (faction == RVP_EnumGunnerFaction.ENEMY) {
                    return S2CExternalRadarSnapshot.Affiliation.HOSTILE;
                }
                if (faction == RVP_EnumGunnerFaction.FRIENDLY) {
                    return S2CExternalRadarSnapshot.Affiliation.FRIEND;
                }
                // TEAM faction：继续走 getTeam() 逻辑
            }
        }
        // 检查 Gunner 自身（非骑乘状态）
        if (entity instanceof GunnerEntity gunner) {
            RVP_EnumGunnerFaction faction = gunner.getProfileFaction();
            if (faction == RVP_EnumGunnerFaction.ENEMY) {
                return S2CExternalRadarSnapshot.Affiliation.HOSTILE;
            }
            if (faction == RVP_EnumGunnerFaction.FRIENDLY) {
                return S2CExternalRadarSnapshot.Affiliation.FRIEND;
            }
        }
        return entity.getTeam() == null ? S2CExternalRadarSnapshot.Affiliation.UNKNOWN : S2CExternalRadarSnapshot.Affiliation.HOSTILE;
    }

    private static boolean isAllied(Player player, @Nullable net.minecraft.world.scores.Team team) {
        return player.getTeam() != null && team != null && team.isAlliedTo(player.getTeam());
    }

    private static String resolveNctrLabel(RadarUnit radarUnit, Entity entity) {
        RadarUnitData data = radarUnit.getData();
        if (!(data instanceof RadarUnitDataExt ext)) {
            return "";
        }
        String mode = ext.ywzj_rvp$getNctrMode();
        if ("NONE".equalsIgnoreCase(mode)) {
            return "";
        }
        if ("EARLY".equalsIgnoreCase(mode)) {
            return resolveEarlyNctrLabel(entity);
        }
        return resolveModernNctrLabel(entity);
    }

    private static String resolveEarlyNctrLabel(Entity entity) {
        String special = RVP_RadarContactHelper.resolveShortNctr(entity);
        if (special != null && !special.isBlank()) {
            return special;
        }
        if (entity instanceof org.ywzj.vehicle.entity.vehicle.FixedWingVehicle) {
            return "JET";
        }
        if (entity instanceof org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle) {
            return "HELI";
        }
        if (entity instanceof RVP_BaseBullet bullet) {
            String label = RVP_RadarContactHelper.resolveBulletRadarLabel(bullet, Float.MAX_VALUE);
            if (label != null && !label.isBlank()) {
                return label;
            }
        }
        return "?";
    }

    private static String resolveModernNctrLabel(Entity entity) {
        String special = RVP_RadarContactHelper.resolveShortNctr(entity);
        if (special != null && !special.isBlank()) {
            return special;
        }
        if (entity instanceof AbstractVehicle vehicle) {
            return org.ywzj.rvp.config.VehicleUIPresetCache.getNctrName(vehicle.getVehicleId());
        }
        if (entity instanceof RVP_BaseBullet bullet && bullet.getWeaponId() != null) {
            String radarLabel = RVP_RadarContactHelper.resolveBulletRadarLabel(bullet, Float.MAX_VALUE);
            if (radarLabel != null && !radarLabel.isBlank()) {
                return radarLabel;
            }
            ResourceLocation weaponId = bullet.getWeaponId();
            return org.ywzj.vehicle.custom.CommonAssetsManager.vehicleWeaponManager().getIndex(weaponId)
                    .map(index -> index.data().getName())
                    .filter(name -> name != null && !name.isBlank())
                    .orElse(weaponId.getPath().toUpperCase(java.util.Locale.ROOT));
        }
        return resolveEarlyNctrLabel(entity);
    }
}
