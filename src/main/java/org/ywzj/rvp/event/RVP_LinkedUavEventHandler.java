package org.ywzj.rvp.event;

import com.mojang.logging.LogUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityMountEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.config.RVP_CommonConfig;
import org.ywzj.rvp.uav.RVP_DeployableSupplyService;
import org.ywzj.rvp.uav.RVP_DeployableUavService;
import org.ywzj.rvp.uav.RVP_DeployableUavStateSavedData;
import org.ywzj.rvp.uav.RVP_DeployableUavHoverService;
import org.ywzj.rvp.uav.RVP_LinkedUavStateTable;
import org.ywzj.rvp.uav.RVP_UavLoiterManager;
import org.ywzj.rvp.uav.RVP_DeployableUavLinkRegistry;
import org.ywzj.rvp.uav.RVP_UavTerminalEntitySavedData;
import org.ywzj.rvp.uav.RVP_DeployableUavCooldownRegistry;
import org.ywzj.rvp.debug.RVP_DebugFlags;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.util.EntityUtil;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 联动 UAV 运行时行为的事件驱动（替代被删 {@code AbstractVehicleLinkedUavMixin} 的注入）。
 *
 * <p>承接原 mixin 的：</p>
 * <ul>
 *   <li>{@code tick}：按 common 配置清除残骸、部署实例强载区块、母车位置快照同步、母车被毁联动判定；</li>
 *   <li>{@code onRemovedFromWorld}：清理座位锁/位置快照/联动注册，并传送操作员回母车；</li>
 *   <li>{@code onEnterVehicle}/{@code onLeaveVehicle}：非 UAV 模板部署实例的假操作员位置记录与
 *       离机回传 + 自动上车（经 {@link EntityMountEvent}）；</li>
 *   <li>座位锁强制（每 tick 轮询，替代 onEnterVehicle TAIL / changeSeat 注入）。</li>
 * </ul>
 *
 * <p>联动状态与父/子/角色等数据存于 {@link RVP_LinkedUavStateTable} 侧表（UUID → 状态）。</p>
 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class RVP_LinkedUavEventHandler {

    /** 无人驾驶子机仅在 96 区块内保护回收位置，真人遥控时另按有效母车关系续期。 */
    private static final int MAX_PARENT_CHUNK_DISTANCE = 96;

    /** 载具被击毁时间戳（key = 实体 UUID），替代本体私有字段 {@code destroyedTime}。 */
    private static final Map<UUID, Long> DESTROYED_SINCE = new HashMap<>();

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 本体/RVP 车辆爆炸伤害结算前，先同步完成部署子机毁伤引发的真玩家回传。 */
    @SubscribeEvent
    public static void beforeExplosionHurt(ExplosionEvent.Start event) {
        if (event.getLevel() instanceof ServerLevel serverLevel) {
            // 调用本项目服务：爆炸事件位于车辆爆炸 hurt 前，先同步返回本次终结事务的乘员。
            RVP_DeployableUavService.beforeNaturalVehicleExplosion(serverLevel,
                    event.getExplosion().getPosition());
        }
    }

    /** 自然毁伤爆心伤害仅豁免本tick刚回传且directEntity就是对应部署child的玩家。 */
    @SubscribeEvent
    public static void protectReturnedUavPlayer(LivingHurtEvent event) {
        if (event.getEntity() instanceof ServerPlayer player
                && RVP_DeployableUavService.shouldProtectReturnedPlayer(player, event.getSource())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        RVP_DeployableUavService.expireReturnProtection(server);
        for (ServerLevel level : server.getAllLevels()) {
            tickVehicles(level);
            RVP_DeployableUavService.enforceSeatLocks(level);
        }
        // 切回母车后由实际操作员续租子机，不依赖远距视觉授权或子机是否仍在视距内。
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            RVP_DeployableUavService.keepLinkedChildLoaded(player);
        }
        // 在全部维度的座位和信号状态确定后，每个操作者只推进一次火控。
        org.ywzj.rvp.artillery.RVP_RemoteArtillery.tick(server);
        // 关图后仍保持有效的手动照射，失联时清除待发。
        org.ywzj.rvp.radar.RVP_RemoteAirDefense.tick(server);
    }

    private static void tickVehicles(ServerLevel level) {
        // 先快照载具列表：遍历中会对残骸 discard()（变更活列表），若直接遍历
        // level.getEntities().getAll() 会漏项/破坏迭代
        java.util.List<AbstractVehicle> vehicles = new java.util.ArrayList<>();
        for (Entity entity : level.getEntities().getAll()) {
            if (entity instanceof AbstractVehicle vehicle) {
                vehicles.add(vehicle);
            }
        }
        // 复用既有载具快照，不强载远方母车，不额外扫描世界。
        var saved = RVP_DeployableUavStateSavedData.get(level);
        for (AbstractVehicle vehicle : vehicles) {
            if (!vehicle.isRemoved() && saved.consumeParentLoss(vehicle.getUUID()) && !vehicle.isDestroyed()) {
                // 最后一台子车已被毁且乘员回传结束，仅判毁并进入残骸流程，不额外产生范围伤害。
                vehicle.ejectPassengers();
                vehicle.setDestroyed();
            }
            expireWreckEarly(vehicle);
            if (vehicle.level() instanceof ServerLevel serverLevel) {
                // 终态清理只由已有载具tick快照驱动，不在每次Explosion.Start扫描全维度实体。
                RVP_DeployableUavService.finishDestroyedTerminationIfReady(serverLevel, vehicle);
            }
            if (RVP_LinkedUavStateTable.isDeployableUavInstance(vehicle)) {
                RVP_DeployableUavService.restoreActivePilotSeatLock(vehicle);
                Vec3 fakePos = RVP_LinkedUavStateTable.getFakeOperatorPosition(vehicle);
                if (fakePos != null) {
                    // 调用本体临时 Ticket，仅保护 UAV 假操作员位置；子机自身使用独立的操控保活。
                    EntityUtil.keepChunkLoaded(vehicle, fakePos);
                }
                refreshParentPosition(vehicle);
                checkParentDestroyed(vehicle);
                // 信号范围检查（2026-10-06）：超范围失联 → 持续超范围回收进冷却
                RVP_DeployableUavService.checkSignalRange(vehicle);
                // 读取完成本 tick 上下车后的真实驾驶关系，覆盖回传、离线和重载后的旋翼悬停。
                RVP_DeployableUavHoverService.tick(vehicle);
                // 部署子载具自动回满燃油并维持无限弹药（保留原装填节奏）
                RVP_DeployableSupplyService.tick(vehicle);
                org.ywzj.rvp.uav.RVP_DeployableCiws.tick(vehicle);
            }
        }
    }

    /** 残骸提前清除：被击毁超过 common 配置时间的载具直接移除。 */
    private static void expireWreckEarly(AbstractVehicle vehicle) {
        if (vehicle.isDestroyed()) {
            Long since = DESTROYED_SINCE.computeIfAbsent(vehicle.getUUID(), ignored -> System.currentTimeMillis());
            // 调用本项目 common 配置，读取服务端载具残骸保留时间并转换为毫秒参与时间戳比较。
            long expireAfterMs = RVP_CommonConfig.getWreckLifetimeSeconds() * 1000L;
            if (System.currentTimeMillis() - since > expireAfterMs) {
                DESTROYED_SINCE.remove(vehicle.getUUID());
                vehicle.discard();
            }
        } else {
            DESTROYED_SINCE.remove(vehicle.getUUID());
        }
    }

    /** 母车（父车）被击毁时，联动无人机也判定被击毁（自毁成残骸）。 */
    private static void checkParentDestroyed(AbstractVehicle uav) {
        if (uav.isDestroyed()) {
            return;
        }
        UUID parentUuid = RVP_LinkedUavStateTable.getLinkedParentVehicleUuid(uav);
        if (parentUuid == null || !(uav.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (RVP_UavTerminalEntitySavedData.get(serverLevel).isTerminal(parentUuid)) {
            destroyVehicle(uav);
            return;
        }
        for (ServerLevel level : serverLevel.getServer().getAllLevels()) {
            Entity parent = level.getEntity(parentUuid);
            if (parent instanceof AbstractVehicle parentVehicle && parentVehicle.isDestroyed()) {
                destroyVehicle(uav);
                return;
            }
        }
    }

    /** 仿照本体 hurt() 的击毁逻辑：踢出乘客、置 DESTROYED、回满血、记录残骸计时。 */
    private static void destroyVehicle(AbstractVehicle vehicle) {
        if (vehicle.level().isClientSide()) {
            return;
        }
        vehicle.getPassengers().forEach(Entity::stopRiding);
        vehicle.getEntityData().set(AbstractVehicle.DESTROYED, true);
        vehicle.setHealth(vehicle.getMaxHealth());
        DESTROYED_SINCE.put(vehicle.getUUID(), System.currentTimeMillis());
        if (RVP_LinkedUavStateTable.isDeployableUavInstance(vehicle)) {
            // 调用本项目服务：stopRiding 回调已返回且 DESTROYED 已写入，可在本次终结路径立即回传。
            RVP_DeployableUavService.flushDestroyedDeployableReturns(
                    vehicle.level() instanceof ServerLevel serverLevel ? serverLevel : null);
        }
    }

    /**
     * 每 tick 同步母车（父车）最新位置并（在距离上限内）强载母车区块。
     * 母车离开无人机视距后仍可能被服务端卸载，此时实时位置取不到；
     * 同步到静态注册表的位置用于被击毁传送回母车旁的兜底。
     */
    private static void refreshParentPosition(AbstractVehicle uav) {
        if (!(uav.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        UUID parentUuid = RVP_LinkedUavStateTable.getLinkedParentVehicleUuid(uav);
        if (parentUuid == null) {
            return;
        }
        Entity parent = serverLevel.getEntity(parentUuid);
        if (parent instanceof AbstractVehicle parentVehicle) {
            RVP_DeployableUavService.setLinkedParentLastPosition(uav.getUUID(), parentVehicle.position());
            // 记录同维度子机位置，供母车在读档后重新请求其区块。
            RVP_LinkedUavStateTable.rememberChildChunk(parentVehicle, uav);
            // 真人仍占用母车座位时，跨越回收距离后也让母车正常执行武器和库存 Tick。
            if (isWithinChunkDistance(uav, parentVehicle.position())
                    || uav.getDriver() instanceof ServerPlayer pilot
                    && RVP_DeployableUavService.activeParent(pilot) == parentVehicle) {
                // 调用本体临时 Ticket 保护母车回收位置；这不是 UAV 自身视觉路径租约。
                EntityUtil.keepChunkLoaded(uav, parentVehicle.position());
            }
            if (uav.tickCount % 100 == 0) {
                                if (RVP_DebugFlags.UAV.isEnabled()) {
                    LOGGER.info("[RVP-UAV] refreshParent: uav={} parent={} 母车实体存在，强载@{}",
                        uav.getVehicleId(), parentVehicle.getVehicleId(), parentVehicle.blockPosition());
                }
            }
            return;
        }
        // 母车实体已被服务端卸载（离开视距）：按最近同步到的位置强载区块，
        // 等待区块重新加载后母车实体恢复，switchBackToParent / tryAutoRideParent 才能成功。
        // 注意：addRegionTicket 每 tick 调用会让 DistanceManager 反复重排远处区块（开销大，
        // 曾导致"切换后一切冻结"），这里每 40 tick 刷新一次（POST_TELEPORT ticket 有效期 300 tick 足够）。
        Vec3 lastParentPos = RVP_DeployableUavService.getLinkedParentLastPosition(uav.getUUID());
        if (lastParentPos != null && isWithinChunkDistance(uav, lastParentPos) && (uav.tickCount & 39) == 0) {
            // 调用本体临时 Ticket 保护母车最后位置，等待母车实体重新加载以完成控制切回。
            EntityUtil.keepChunkLoaded(uav, lastParentPos);
        }
        if (uav.tickCount % 100 == 0) {
                        if (RVP_DebugFlags.UAV.isEnabled()) {
                LOGGER.info("[RVP-UAV] refreshParent: uav={} parentUuid={} 母车实体不可用！lastPos={} 距{}区块强载",
                    uav.getVehicleId(), parentUuid,
                    lastParentPos == null ? "null" : lastParentPos.toString(),
                    lastParentPos == null ? "-" :
                            Math.max(Math.abs(uav.blockPosition().getX() - (int) Math.floor(lastParentPos.x)) >> 4,
                                    Math.abs(uav.blockPosition().getZ() - (int) Math.floor(lastParentPos.z)) >> 4));
            }
        }
    }

    private static boolean isWithinChunkDistance(AbstractVehicle a, Vec3 pos) {
        int dx = Math.abs(a.blockPosition().getX() - (int) Math.floor(pos.x)) >> 4;
        int dz = Math.abs(a.blockPosition().getZ() - (int) Math.floor(pos.z)) >> 4;
        return dx <= MAX_PARENT_CHUNK_DISTANCE && dz <= MAX_PARENT_CHUNK_DISTANCE;
    }

    @SubscribeEvent
    public static void onEntityLeaveWorld(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof AbstractVehicle vehicle) || vehicle.level().isClientSide()) {
            return;
        }
                if (RVP_DebugFlags.UAV.isEnabled()) {
            LOGGER.info("[RVP-UAV-DIAG] onEntityLeaveWorld: vehicle={} isUav={} driver={} removed={}",
                vehicle.getVehicleId(), vehicle.uav,
                vehicle.getDriver() instanceof ServerPlayer sp ? sp.getName().getString() : "null",
                vehicle.isRemoved());
        }
        DESTROYED_SINCE.remove(vehicle.getUUID());
        RVP_LinkedUavStateTable.persist(vehicle);
        RVP_UavLoiterManager.persist(vehicle);
        Entity.RemovalReason reason = vehicle.getRemovalReason();
        boolean terminalRemoval = vehicle.isDestroyed() || reason == Entity.RemovalReason.KILLED
                || reason == Entity.RemovalReason.DISCARDED;
        boolean linkedEntity = RVP_LinkedUavStateTable.isDeployableUavInstance(vehicle)
                || RVP_LinkedUavStateTable.getLinkedChildVehicleUuid(vehicle) != null
                || RVP_LinkedUavStateTable.getLinkedParentVehicleUuid(vehicle) != null;
        boolean terminal = terminalRemoval && linkedEntity;
        if (terminal && vehicle.level() instanceof ServerLevel serverLevel) {
            RVP_UavTerminalEntitySavedData.get(serverLevel).markTerminal(vehicle.getUUID());
        }
        if (terminalRemoval) {
            RVP_UavLoiterManager.clearPersistent(vehicle);
            RVP_UavLoiterManager.remove(vehicle.getUUID());
        }
        if (terminal) {
            RVP_DeployableUavService.cleanupSeatLock(vehicle);
            vehicle.getPersistentData().remove("rvpUavSeatLock");
            RVP_DeployableUavService.clearLinkedParentLastPosition(vehicle.getUUID());
            if (RVP_LinkedUavStateTable.isDeployableUavInstance(vehicle)) {
                RVP_DeployableUavService.handleDeployableUavRemoved(vehicle);
            }
        } else {
            // 暂卸载/换维度对所有飞机都只移除运行缓存；计划已持久化到 entity persistentData。
            RVP_UavLoiterManager.remove(vehicle.getUUID());
        }
        RVP_LinkedUavStateTable.remove(vehicle);
        if (terminal) {
            RVP_DeployableUavLinkRegistry.clearByChild(vehicle.getUUID());
            RVP_DeployableUavLinkRegistry.clearByParent(vehicle.getUUID());
        }
    }

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof AbstractVehicle vehicle) || vehicle.level().isClientSide()
                || !(vehicle.level() instanceof ServerLevel level)) return;
        RVP_LinkedUavStateTable.restore(vehicle);
        UUID parentUuid = RVP_LinkedUavStateTable.getLinkedParentVehicleUuid(vehicle);
        UUID childUuid = RVP_LinkedUavStateTable.getLinkedChildVehicleUuid(vehicle);
        RVP_UavTerminalEntitySavedData terminal = RVP_UavTerminalEntitySavedData.get(level);
        if (terminal.isTerminal(vehicle.getUUID())) {
            // UUID 终态标记可跨越另一端未加载的时间窗；已回收的父/子不再恢复为可部署关系。
            RVP_UavLoiterManager.clearPersistent(vehicle);
            RVP_UavLoiterManager.remove(vehicle.getUUID());
            RVP_LinkedUavStateTable.clearLinks(vehicle);
            return;
        }
        // 母车 terminal 时保留 child 身份；后续服务端 tick 按终态墓碑执行联动自毁，避免形成孤儿 UAV。
        if (childUuid != null && terminal.isTerminal(childUuid)) {
            RVP_LinkedUavStateTable.setLinkedChildVehicleUuid(vehicle, null);
            childUuid = null;
        }
        if (parentUuid != null) RVP_DeployableUavLinkRegistry.link(parentUuid, vehicle.getUUID());
        if (childUuid != null) RVP_DeployableUavLinkRegistry.link(vehicle.getUUID(), childUuid);
        RVP_UavLoiterManager.restore(vehicle);
        // 此事件早于本体 initData/parts；座位、飞控和部件相关处理留给后续服务端 tick。
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            for (Entity entity : level.getEntities().getAll()) {
                if (entity instanceof AbstractVehicle vehicle) {
                    RVP_LinkedUavStateTable.persist(vehicle);
                    RVP_UavLoiterManager.persist(vehicle);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        RVP_LinkedUavStateTable.clearRuntime();
        RVP_DeployableUavLinkRegistry.clearRuntime();
        RVP_UavLoiterManager.clearRuntime();
        RVP_DeployableUavService.clearRuntime();
        org.ywzj.rvp.artillery.RVP_RemoteArtillery.clear();
        org.ywzj.rvp.radar.RVP_RemoteAirDefense.clear();
        RVP_DeployableUavCooldownRegistry.clearRuntime();
        DESTROYED_SINCE.clear();
    }

    @SubscribeEvent
    public static void onMount(EntityMountEvent event) {
        if (!(event.getEntityBeingMounted() instanceof AbstractVehicle vehicle)) {
            return;
        }
        if (vehicle.level().isClientSide()) {
            return;
        }
        if (!(event.getEntityMounting() instanceof LivingEntity passenger)) {
            return;
        }
        if (event.isMounting()) {
            // 母车座位锁：无人机在飞、锁未解除时，非持有者禁止登上母车任意座位（防止把母车开走）。
                        if (RVP_DebugFlags.UAV.isEnabled()) {
                LOGGER.info("[RVP-UAV-LOCK] mount尝试: {} -> {}",
                    passenger.getName().getString(), vehicle.getVehicleId());
            }
            if (RVP_DeployableUavService.shouldRejectMount(vehicle, passenger)) {
                event.setCanceled(true);
                if (passenger instanceof ServerPlayer serverPlayer) {
                    serverPlayer.displayClientMessage(
                            Component.translatable(RVP_LinkedUavStateTable.isDeployableUavInstance(vehicle)
                                    ? "message.ywzj_rvp.uav.child_locked"
                                    : "message.ywzj_rvp.uav.parent_locked"), true);
                }
                return;
            }
            handleMount(vehicle, passenger);
        } else if (event.isDismounting()) {
            handleDismount(vehicle, passenger);
        }
    }

    /**
     * 部署实例上车：非 UAV 模板部署实例（deployableUavInstance && !uav）记录操作员原位置并传送到部署实例处；
     * 无论哪种部署实例，玩家上车即锁定母车座位（防止他人占用/开走母车）。
     */
    private static void handleMount(AbstractVehicle vehicle, LivingEntity passenger) {
        if (!RVP_LinkedUavStateTable.isDeployableUavInstance(vehicle)) {
            return;
        }
        if (passenger instanceof ServerPlayer serverPlayer && vehicle.tickCount != 0) {
                        if (RVP_DebugFlags.UAV.isEnabled()) {
                LOGGER.info("[RVP-UAV-DIAG] handleMount: vehicle={} tickCount={} player={}",
                    vehicle.getVehicleId(), vehicle.tickCount, serverPlayer.getName().getString());
            }
            if (!vehicle.uav) {
                // 只保存玩家原位置，不生成假玩家实体（避免母车旁出现玩家模型）
                RVP_LinkedUavStateTable.setFakeOperatorPosition(vehicle, passenger.position());
                serverPlayer.teleportTo(vehicle.getX(), vehicle.getY(), vehicle.getZ());
            }
            // 玩家登上部署实例（M 键切换或右键直接上车）→ 锁定母车座位
            RVP_DeployableUavService.getLinkedParent(vehicle).ifPresent(parent ->
                    RVP_DeployableUavService.lockParentSeat(parent, serverPlayer, vehicle));
            // 盘旋中的无人机登机提示（2026-10-06 用户需求）：告知飞行输入由盘旋接管
            if (RVP_UavLoiterManager.isLoitering(vehicle.getUUID())) {
                serverPlayer.displayClientMessage(
                        net.minecraft.network.chat.Component.translatable(
                                "message.ywzj_rvp.uav.switch_to_child_loitering"), true);
            }
        }
    }

    /** 部署实例离机（被击毁踢下 / 主动下车 / 实体移除）：传送回母车旁并自动坐上母车。 */
    private static void handleDismount(AbstractVehicle vehicle, LivingEntity passenger) {
        if (!RVP_LinkedUavStateTable.isDeployableUavInstance(vehicle)) {
            return;
        }
        if (!(passenger instanceof ServerPlayer serverPlayer)) {
            return;
        }
        RVP_DeployableUavService.ReturnTarget target = RVP_DeployableUavService.resolveReturnTarget(vehicle);
                if (RVP_DebugFlags.UAV.isEnabled()) {
            LOGGER.info("[RVP-UAV] {} 离机: uav={} 回传位置={} parentUuid={}",
                serverPlayer.getName().getString(), vehicle.getVehicleId(), target == null ? null : target.position(),
                RVP_LinkedUavStateTable.getLinkedParentVehicleUuid(vehicle));
        }
        RVP_DeployableUavService.tryAutoRideParent(serverPlayer, vehicle,
                target == null ? null : target.level().dimension().location(),
                target == null ? null : target.position());
    }

}
