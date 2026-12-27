package org.ywzj.rvp.radar;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.countermeasure.RVP_ChaffJamState;
import org.ywzj.rvp.guidance.RVP_SeekerTargetFilter;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.radar.RVP_RemoteAirDefense.Context;
import org.ywzj.rvp.vehicle.RVP_FcsState;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 每名雷达车驾驶员只指示一个目标。关图不结束照射，实际硬锁保存在雷达和母车根站。 */
public final class RVP_RemoteRadarLock {
    /** 服务端只记录请求、首次确认与失败，不逐刻输出跟踪状态。 */
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    /** 与外置雷达快照共用的无目标编号。 */
    private static final int NONE = Integer.MIN_VALUE;
    /** 母车实际操作站，用于退出遥控时定向清理。 */
    private WeaponUnit root;
    /** 提供指示的子车雷达，全功能雷达同时负责硬锁。 */
    private RadarUnit relay;
    /** 母车火控雷达或子车外置锁定雷达。 */
    private RadarUnit source;
    /** 目标运行时编号，允许同一目标在虚拟和实际实体间交接。 */
    private int requested = NONE;
    /** 等待母车转向捕获的截止游戏刻。 */
    private long deadline;
    /** 仅首次收到指示时给雷达车一轮服务端探测同步时间，已有接触后立即归零。 */
    private long syncUntil;
    public int requested() { return requested; }
    public boolean syncing() { return syncUntil != 0; }

    public int locked() {
        // 只能回报来源雷达和母车同时确认的目标，武器站软跟踪不算硬锁。
        return source != null && RVP_RadarRoleHelper.entityMatches(source.getLockedEntity(), requested)
                && RVP_RadarRoleHelper.entityMatches(RVP_RadarRoleHelper.getConfirmedRFHardLockedEntity(root), requested)
                ? requested : NONE;
    }

    public boolean request(Context c, int entityId) {
        // 关联驾驶员、双车及目标编号，便于按同一局的服务端日志追踪。
        LOGGER.info("[RVP-UAV] 雷达指示 driver={} parent={} relay={} target={}",
                c.relay().getDriver() == null ? NONE : c.relay().getDriver().getId(), c.parent().getId(), c.relay().getId(), entityId);
        // 单击指示后紧接快捷发射时沿用同一目标的同步和捕获进度，不重置照射或超时。
        if (root == c.root() && requested == entityId) {
            tick(c);
            return requested != NONE;
        }
        // 先验证目标身份与中继能力，未同步的接触只允许进入等待，不能凭编号写入硬锁。
        Entity target = resolve(c, entityId);
        if (target == null) return reject(c, entityId, "target_invalid");
        RadarUnit sensor = RVP_ExternalRadarLinkHelper.getPreferredRelayLockRadar(c.relay());
        if (sensor == null) sensor = RVP_ExternalRadarLinkHelper.getPreferredRelaySearchRadar(c.relay());
        String unavailable = radarFailure(sensor);
        if (unavailable != null) return reject(c, entityId, unavailable);
        clear();
        root = c.root();
        relay = sensor;
        requested = entityId;
        long now = c.parent().level().getGameTime();
        syncUntil = now + 20;
        deadline = now + RVP_RadarRoleHelper.PENDING_RADAR_LOCK_GRACE_TICKS;
        // 切换来源时撤销旧本车锁及外置锁，避免本地优先级令另一目标取得发射许可。
        RVP_RadarRoleHelper.clearAllRadarLocks(root);
        RVP_WeaponLockStateTable.clearExternalRadarRequestedEntityId(root);
        RVP_WeaponLockStateTable.clearExternalRadarLockedEntityId(root);
        root.setFocusLockPos(null);
        root.setLockedEntity(null);
        tick(c);
        return requested != NONE;
    }

    public void tick(Context c) {
        if (requested == NONE) return;
        // 雷达关机、目标失效和母子换车均结束本次指示，恢复后需重新手选。
        Entity target = resolve(c, requested);
        if (root != c.root() || relay.getVehicle() != c.relay() || target == null) {
            reject(c, requested, "target_invalid");
            return;
        }
        long now = c.parent().level().getGameTime();
        // 主动干扰或其他操作已解除实际硬锁时，不能凭仍在探测表里的航迹逐刻重新落锁。
        // 本体切弹只清武器站软锁，保持照射的雷达不受影响。
        if (source != null && !stillHeld(target)) {
            // 本体关机会同步清锁，日志优先记录实际原因。
            String unavailable = radarFailure(source);
            reject(c, requested, unavailable == null ? "lost" : unavailable);
            return;
        }
        boolean acquiring = source == null;
        String reason = trackingFailure(relay, target);
        // 本体按现实时间清理接触。雷达仍持锁时允许当刻重新探测，不能凭旧锁跳过包络或遮挡。
        if ((syncing() || source == relay) && "no_contact".equals(reason)) {
            RVP_RadarScanService.scanDesignatedTarget(relay, target);
            if (RVP_RadarRoleHelper.radarCurrentlyDetects(relay, target)) reason = null;
            else if (now < syncUntil) return;
        }
        if (reason != null) {
            reject(c, requested, reason);
            return;
        }
        syncUntil = 0;
        // 让可转向的母车操作站跟踪目标，发射架俯仰仍由原展开状态机负责。
        root.aim(target.getBoundingBox().getCenter());
        if (RVP_RadarRoleHelper.canLock(relay)) {
            // 直接沿用外置雷达确认和 SARH 照射状态；切回母车后原快照服务可以接续。
            RVP_WeaponLockStateTable.setExternalRadarRequestedEntityId(root, requested);
            if (RVP_ExternalRadarLinkHelper.confirmRelayContact(root, relay, target)) source = relay;
        } else {
            // 搜索车只指示方位。母车仍按真实转速调炮，并只补扫正在指示的目标。
            RadarUnit radar = RVP_RadarRoleHelper.resolveLockRadarForTarget(root, target);
            String unavailable = radarFailure(radar);
            if (unavailable != null) {
                reject(c, requested, unavailable);
                return;
            }
            if (!RVP_RadarRoleHelper.radarCurrentlyDetects(radar, target)) {
                RVP_RadarScanService.scanDesignatedTarget(radar, target);
            }
            reason = trackingFailure(radar, target);
            if (reason != null) {
                if (source != null) reject(c, requested, reason);
                else if (now >= deadline) reject(c, requested, "no_contact".equals(reason) ? "capture_timeout" : reason);
                return;
            }
            // 本体目标引用可能因虚实切换更换，更新实际承载照射的雷达。
            if (radar.getLockedEntity() != target) radar.setLockedEntity(target);
            source = radar;
        }
        if (root.getLockedEntity() != target) root.setLockedEntity(target);
        // 只在首次确认时输出实际照射源，区分搜索中继和全功能中继。
        if (acquiring && source != null) {
            LOGGER.info("[RVP-UAV] 雷达确认 parent={} relay={} source={} target={}",
                    c.parent().getId(), c.relay().getId(), source.getVehicle().getId(), requested);
        }
    }

    private boolean stillHeld(Entity target) {
        // 外置锁的雷达和母车确认表都必须仍指向本次目标。
        if (source == relay && RVP_WeaponLockStateTable.getExternalRadarLockedEntityId(root) != requested)
            return false;
        Entity held = source.getLockedEntity();
        if (held != null) return held.getUUID().equals(target.getUUID());
        // 本体 tickLock 会清掉已移除的旧对象，仅在同一枚弹虚实交接时续接。
        Entity previous = root.getLockedEntity();
        return previous != null && !previous.isAlive() && previous.getUUID().equals(target.getUUID());
    }

    @Nullable
    public Entity confirmed(Context c) {
        // 发射请求可能早于本刻遥控更新，再核对两端探测和对局授权，不用当前软锁兜底。
        if (c.root() != root || locked() == NONE || relay.getVehicle() != c.relay()) return null;
        Entity target = resolve(c, requested);
        return target != null && trackingFailure(relay, target) == null
                && (source == relay || trackingFailure(source, target) == null)
                ? target : null;
    }

    private static Entity resolve(Context c, int id) {
        // 调用与弹体照射相同的火控失效检查，坏掉的母车不能利用完好的子车继续落锁。
        if (id == NONE || !(c.relay().getDriver() instanceof ServerPlayer pilot)
                || RVP_FcsState.isDestroyed(c.parent()) || RVP_FcsState.isDestroyed(c.relay())) return null;
        // 与在飞弹共用虚实目标查询、对局边界、友军过滤和箔条禁锁期。
        var level = pilot.serverLevel();
        Entity target = RVP_VirtualMissileTargets.resolve(level, id);
        if (target == null || target == c.parent() || target == c.relay() || !target.isAlive()
                || RVP_ChaffJamState.isInCooldown(target.getUUID(), level.getGameTime())
                || !RVP_SeekerTargetFilter.allows(pilot, c.parent(), target)) return null;
        var match = RVP_IffApi.findMatch(level);
        return RVP_IffApi.allowsContact(match, target)
                && authorized(match != null, RVP_IffApi.relation(pilot, target)) ? target : null;
    }

    /** 对局内必须确认敌方；独立存档保留无队伍目标。 */
    static boolean authorized(boolean managed, RVP_EnumIffRelation relation) {
        return relation == RVP_EnumIffRelation.HOSTILE || (!managed && relation == RVP_EnumIffRelation.UNKNOWN);
    }

    /** 区分雷达开关、部件损坏和整车失电，便于对照服务端实车状态。 */
    @Nullable
    private static String radarFailure(@Nullable RadarUnit radar) {
        if (radar == null || !radar.isOn()) return "radar_off";
        if (radar.isDestroyed()) return "radar_destroyed";
        return radar.getVehicle().hasPower() ? null : "no_power";
    }

    @Nullable
    private static String trackingFailure(RadarUnit radar, Entity target) {
        // 既要有真实接触，又要通过当前照射包络、扫描扇区和方块遮挡检查。
        String unavailable = radarFailure(radar);
        if (unavailable != null) return unavailable;
        if (RVP_RadarScanHelper.isVehicleOnly(radar)
                && !(target instanceof org.ywzj.vehicle.entity.vehicle.AbstractVehicle)) return "target_invalid";
        if (!RVP_RadarScanHelper.isWithinIlluminationEnvelope(radar, target)) return "outside";
        var aim = radar.aimRot(target.getBoundingBox().getCenter());
        if (Math.abs(aim.x - radar.getXRot()) > radar.getScanSectorAngle() / 2) return "outside";
        if (RVP_RadarOcclusion.isOccluded(radar, target)) return "occluded";
        return RVP_RadarRoleHelper.radarCurrentlyDetects(radar, target) ? null : "no_contact";
    }

    private boolean reject(Context c, int target, String reason) {
        // 失败后清空旧目标和照射，禁止残留航迹恢复后自行重锁。
        LOGGER.info("[RVP-UAV] 雷达锁定结束 parent={} relay={} target={} reason={}",
                c.parent().getId(), c.relay().getId(), target, reason);
        clear();
        return false;
    }

    public void clear() {
        if (root == null) return;
        // 只释放本次指示留下的目标，其他席位此后取得的锁保留。
        if (source != null && RVP_RadarRoleHelper.entityMatches(source.getLockedEntity(), requested))
            source.setLockedEntity(null);
        if (RVP_RadarRoleHelper.entityMatches(root.getLockedEntity(), requested)) root.setLockedEntity(null);
        if (RVP_WeaponLockStateTable.getExternalRadarRequestedEntityId(root) == requested)
            RVP_WeaponLockStateTable.clearExternalRadarRequestedEntityId(root);
        if (RVP_WeaponLockStateTable.getExternalRadarLockedEntityId(root) == requested)
            RVP_WeaponLockStateTable.clearExternalRadarLockedEntityId(root);
        requested = NONE;
        syncUntil = 0;
        root = null;
        relay = source = null;
    }
}
