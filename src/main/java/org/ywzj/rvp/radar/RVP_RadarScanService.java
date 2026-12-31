package org.ywzj.rvp.radar;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.network.S2CRadarOcclusion;
import org.ywzj.rvp.network.S2CRadarTargetHeights;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.weapon.seeker.Radar;

import java.util.List;

/**
 * B7 雷达行为近似（替代被删 {@code RadarUnitMixin} 中"炮手服务端扫描"部分）。
 *
 * <p>本体 {@link RadarUnit} 服务端扫描（{@code tickScan}，每 20 tick）只负责
 * RADAR_SEARCH 告警；玩家雷达的目标探测由客户端 {@code tickDetect} 完成并通过
 * DETECT 网络包回写服务端。但没有客户端驾驶的"炮手（{@link GunnerEntity}）"载具
 * 没有来源填充服务端雷达探测表，导致服务端雷达目标（导弹制导校验/武器锁定校验依赖
 * {@link RadarUnit#getDetectedEntities()}）为空。本服务在服务端低频（每 4 tick）扫描
 * 炮手驾驶载具的雷达，把目标写入本体雷达探测表。</p>
 *
 * <p>RVP 弹体：本体 {@link Radar#scanTargets} 的 {@code getBoundingBox().getSize() < 1}
 * 过滤会排除小体积弹体，且 {@code Entity.getBoundingBox()} 为 final 无法用虚拟箱
 * 覆写（原 {@code RadarSignatureMixin} 是 mixin @Redirect，不可复用）——因此 RVP 弹体
 * 一律由 {@link RVP_RadarScanHelper#appendRvpAmmoTargets} 按"最大探测距离 × 信号尺寸"
 * 缩放直接补入雷达探测表，等效实现原 mixin 的 RVP 弹体探测/锁定能力。</p>
 *
 * <p>新目标仍每 4 tick 扫描；已有接触每 tick 在本体清理之前检查并续期，不依赖现实耗时。</p>
 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_RadarScanService {

    /** 服务端发现新目标的扫描间隔，单位游戏刻；保活不消耗扫描轮次。 */
    private static final int SCAN_INTERVAL_TICK = 4;

    private RVP_RadarScanService() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        int tick = server.getTickCount();
        if (event.phase == TickEvent.Phase.END && tick % RVP_RadarOcclusion.pruneIntervalTicks() == 0) {
            RVP_RadarOcclusion.prune(tick);
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (event.phase == TickEvent.Phase.START) {
                // 调用既有接触检查，在本体 tickTargets 之前续期；END 每两刻执行会被 100ms 寿命抢先清表。
                tickAllContactHold(level);
                continue;
            }
            if (tick % SCAN_INTERVAL_TICK == 0) {
                // 调用既有低频扫描，仅发现新目标，避免保活修复把全量扫描改为每刻执行。
                scanLevel(level);
            }
            if (tick % S2CRadarTargetHeights.INTERVAL_TICKS == 0) {
                RVP_RadarHeightSync.broadcast(level);
            }
            if (tick % S2CRadarOcclusion.INTERVAL_TICKS == 0) {
                RVP_RadarOcclusion.syncToClients(level);
            }
        }
    }

    /**
     * 服务端接触保活：对所有载具开启的雷达，刷新仍在扫描体积内目标的接触时间戳
     * （复刻客户端 {@link RVP_ClientRadarTickHandler#tickContactHold} 语义），
     * 移除出高度/方位限位/扇区或死亡的目标——服务端探测表在低频扫描间隙不再瞬间清空。
     * 只遍历各雷达已探测条目（每雷达条目数远小于全实体数），不触发新扫描，开销可忽略。
     */
    private static void tickAllContactHold(ServerLevel level) {
        for (Entity entity : level.getEntities().getAll()) {
            if (!(entity instanceof AbstractVehicle vehicle)) {
                continue;
            }
            // 调用统一清理：关机或失去动力也不能保留旧版本写入的自身硬锁。
            RVP_RadarSelfFilter.purgeVehicle(vehicle);
            if (vehicle.isDestroyed() || !vehicle.hasPower()) {
                continue;
            }
            for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
                if (!(partUnit instanceof RadarUnit radar) || !radar.isOn()) {
                    continue;
                }
                tickRadarContactHold(radar);
            }
        }
    }

    /** 单颗雷达接触保活：保活扫描体积内目标、移除出体积/死亡目标（迭代器语义与客户端
     *  {@link RVP_ClientRadarTickHandler#tickContactHold} 一致）。 */
    private static void tickRadarContactHold(RadarUnit radar) {
        float yMin = radar.getYRotMin();
        float yMax = radar.getYRotMax();
        float xRot = radar.getXRot();
        float sectorHalf = radar.getScanSectorAngle() / 2.0f;
        Vec3 radarPos = radar.worldRadarPosition();
        double maxDistSq = radar.getMaxScanDistance() * radar.getMaxScanDistance();
        java.util.Iterator<java.util.Map.Entry<Integer, RadarUnit.DetectedObject>> it =
                radar.getDetectedEntities().entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<Integer, RadarUnit.DetectedObject> entry = it.next();
            RadarUnit.DetectedObject detectedObject = entry.getValue();
            Entity targetEntity = detectedObject.entity;
            if (targetEntity == null || !targetEntity.isAlive()) {
                it.remove();
                continue;
            }
            // scan_vehicle_only：非载具目标（弹药/干扰物等）不保活，立即移除
            if (RVP_RadarScanHelper.isVehicleOnly(radar) && !(targetEntity instanceof AbstractVehicle)) {
                it.remove();
                continue;
            }
            // 未锁定的旧接触在关舱或转向后也必须经过分向探测距离校验。
            if (!RVP_RadarRoleHelper.entityMatches(radar.getLockedEntity(), targetEntity.getId())
                    && RVP_AspectRcs.outsideDetectionRange(targetEntity, radarPos, radar.getMaxScanDistance())) {
                it.remove();
                continue;
            }
            detectedObject.detectedPosition = targetEntity.getBoundingBox().getCenter();
            if (!RVP_RadarScanHelper.isWithinScanHeight(radar, targetEntity, detectedObject.detectedPosition)) {
                it.remove();
                continue;
            }
            // 超出最大扫描距离：移除（防飞出雷达范围的敌机持续显示/保持锁定）
            // 保活的标称量程与首次发现按同一种距离判断，避免高空目标反复消失。
            if (RVP_AspectRcs.radarDistanceSqr(targetEntity, radarPos, detectedObject.detectedPosition) > maxDistSq) {
                it.remove();
                continue;
            }
            Vec2 aimRot = radar.aimRot(detectedObject.detectedPosition);
            float y = RVP_RadarScanHelper.normalizeYawForLimits((float) aimRot.y, yMin, yMax);
            if (!RVP_RadarScanHelper.isYawWithin(y, yMin, yMax)
                    || Math.abs(aimRot.x - xRot) > sectorHalf) {
                it.remove();
                continue;
            }
            if (RVP_RadarOcclusion.isOccluded(radar, targetEntity)) {
                RVP_RadarOcclusion.breakLockForOccluded(radar, targetEntity);
                it.remove();
                continue;
            }
            // 仍在扫描体积内：刷新接触时间戳保活（防本体 100ms 寿命清空）
            radar.detect(targetEntity);
        }
        Entity locked = radar.getLockedEntity();
        if (locked != null && locked.isAlive() && RVP_RadarOcclusion.isOccluded(radar, locked)) {
            RVP_RadarOcclusion.breakLockForOccluded(radar, locked);
        }
    }

    /** 玩家驾驶载具的服务端补扫间隔（tick）：1 秒一次，仅用于喂饱服务端探测表
     * （远程可见性同步/制导校验等服务端链路读服务端表），显示仍由客户端自扫。
     * 表内条目由 {@link #tickAllContactHold} 高频保活，补扫只负责发现新目标。 */
    private static final int PLAYER_SCAN_INTERVAL_TICK = 20;

    static boolean isPlayerScanDue(int serverTick, int vehicleId) {
        int rounds = PLAYER_SCAN_INTERVAL_TICK / SCAN_INTERVAL_TICK;
        return Math.floorMod(serverTick / SCAN_INTERVAL_TICK + vehicleId, rounds) == 0;
    }

    private static void scanLevel(ServerLevel level) {
        int serverTick = level.getServer().getTickCount();
        for (Entity entity : level.getEntities().getAll()) {
            if (!(entity instanceof AbstractVehicle vehicle)) {
                continue;
            }
            if (vehicle.isDestroyed() || !vehicle.hasPower()) {
                continue;
            }
            if (vehicle.getDriver() instanceof GunnerEntity) {
                // 炮手驾驶：无客户端回写来源，服务端低频全量扫描（既有行为）
                scanGunnerRadars(vehicle);
            } else if (vehicle.getDriver() instanceof net.minecraft.server.level.ServerPlayer) {
                // 玩家驾驶：客户端 DETECT 回写会把所有探测写进 getMainRadarUnit() 一颗雷达的表，
                // 多雷达载具（如 ps1sm 搜索+跟踪双雷达）的搜索雷达服务端表恒空 →
                // 远程可见性同步（读服务端表）在 >1024 格外漏掉搜索雷达独占的目标。
                // 此处按载具错相节流补扫，把目标写回各自雷达的服务端探测表。
                if (!isPlayerScanDue(serverTick, vehicle.getId())) {
                    continue;
                }
                scanGunnerRadars(vehicle);
            }
        }
    }

    private static void scanGunnerRadars(AbstractVehicle vehicle) {
        if (!(vehicle.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            return;
        }
        // 调用统一目标源，将虚拟中段记录与真实弹体交给同一套扫描过滤。
        Iterable<Entity> allEntities = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.allEntities(serverLevel);
        for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
            if (partUnit instanceof RadarUnit radar && radar.isOn()) {
                // 整轮扫描才清理未入选的箔条。
                RVP_RadarScanHelper.publishScanContacts(radar, scanContacts(radar, allEntities));
            }
        }
    }

    /** 仅核验中继指示的单个目标。已持锁的雷达缺失接触时当刻复核，首次搜索仍按原节奏。 */
    static void scanDesignatedTarget(RadarUnit radar, Entity target) {
        if (radar.getVehicle().tickCount % SCAN_INTERVAL_TICK != 0
                && !RVP_RadarRoleHelper.entityMatches(radar.getLockedEntity(), target.getId())) return;
        // 与完整补扫共用扇区、高度、弹体信号和遮挡条件。
        if (RVP_RadarScanHelper.hasRoomForContact(radar, target)
                && scanContacts(radar, List.of(target)).contains(target)) radar.detect(target);
    }

    private static List<Entity> scanContacts(RadarUnit radar, Iterable<Entity> allEntities) {
        AbstractVehicle vehicle = radar.getVehicle();
        Vec3 radarPos = radar.worldRadarPosition();
        float yRotSpeed = radar.getYRotSpeed();
        float sectorHalf = radar.getScanSectorAngle() / 2.0f;
        float yMin = radar.getYRotMin();
        float yMax = radar.getYRotMax();
        List<Entity> targets = RVP_RadarScanHelper.scanRadarArea(allEntities, vehicle, radarPos, radar.getMaxScanDistance(), (entity, entityPos) -> {
            // 补扫不可绕过隐身发现距离。已锁定的目标仍由原有失锁计时控制。
            if (!RVP_RadarRoleHelper.entityMatches(radar.getLockedEntity(), entity.getId())
                    && RVP_AspectRcs.outsideDetectionRange(entity, radarPos, radar.getMaxScanDistance())) return false;
            if (!RVP_RadarScanHelper.isWithinScanHeight(radar, entity, entityPos)) {
                return false;
            }
            Vec2 aimRot = radar.aimRot(entityPos);
            float y = RVP_RadarScanHelper.normalizeYawForLimits((float) aimRot.y, yMin, yMax);
            if (!RVP_RadarScanHelper.isYawWithin(y, yMin, yMax)) {
                return false;
            }
            if (yRotSpeed > 0f && Math.abs(y - radar.getYRot()) > yRotSpeed / 2.0f) {
                return false;
            }
            if (Math.abs(aimRot.x - radar.getXRot()) > sectorHalf) {
                return false;
            }
            return !RVP_RadarOcclusion.isOccluded(radar, entity);
        });
        RVP_RadarScanHelper.filterUndetectableRvpAmmo(targets);
        // scan_vehicle_only：仅保留载具目标，跳过弹药/干扰物补入（它们都不是载具）
        if (RVP_RadarScanHelper.isVehicleOnly(radar)) {
            targets.removeIf(target -> !(target instanceof AbstractVehicle));
        } else {
            RVP_RadarScanHelper.appendRvpAmmoTargets(radar, targets, allEntities, yRotSpeed > 0f);
            // 干扰物雷达可扫描性：热焰弹不入表、箔条入表（可被扫描显示）
            RVP_RadarScanHelper.filterRadarInvisibleDecoys(targets);
            RVP_RadarScanHelper.appendRadarVisibleChaffDecoys(radar, targets, allEntities);
        }
        RVP_RadarOcclusion.filterOccluded(radar, targets);
        return targets;
    }
}
