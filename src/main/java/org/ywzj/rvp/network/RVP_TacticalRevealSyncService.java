package org.ywzj.rvp.network;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.compat.RVP_BfmcIff;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.targeting.RVP_MarkedTargetManager;
import org.ywzj.vehicle.api.event.VehicleFireEvent;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_TacticalRevealSyncService {

    private static final int SYNC_INTERVAL_TICKS = 5;
    private static final int FIRE_REVEAL_DURATION_TICKS = 100;
    private static final double FIRE_REVEAL_RANGE = 1000.0;
    private static final double FIRE_REVEAL_RANGE_SQR = FIRE_REVEAL_RANGE * FIRE_REVEAL_RANGE;
    private static final Map<UUID, Long> FIRED_GROUND_VEHICLES = new LinkedHashMap<>();
    private static final Map<UUID, BlockSnapshot> SENT_BLOCK_SNAPSHOTS = new LinkedHashMap<>();

    private RVP_TacticalRevealSyncService() {}

    @SubscribeEvent
    public static void onVehicleFirePost(VehicleFireEvent.Post event) {
        if (event.isClientSide()) {
            return;
        }
        AbstractVehicle vehicle = event.getVehicle();
        if (!isGroundVehicle(vehicle)) {
            return;
        }
        FIRED_GROUND_VEHICLES.put(vehicle.getUUID(), vehicle.level().getGameTime() + FIRE_REVEAL_DURATION_TICKS);
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        long gameTime = event.getServer().overworld().getGameTime();
        pruneExpired(gameTime);
        for (ServerLevel level : event.getServer().getAllLevels()) {
            RVP_MarkedTargetManager.tick(level);
        }
        if (event.getServer().getTickCount() % SYNC_INTERVAL_TICKS != 0) {
            return;
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            if (level.players().isEmpty()) continue;
            // 同一维度只收集一次车辆，远距雷达航迹也能使用同一份友军 ID。
            List<AbstractVehicle> vehicles = new ArrayList<>();
            for (Entity entity : level.getEntities().getAll()) {
                if (entity instanceof AbstractVehicle vehicle && vehicle.isAlive() && !vehicle.isDestroyed()) {
                    vehicles.add(vehicle);
                }
            }
            for (ServerPlayer player : level.players()) {
                // 重算接收方权限，覆盖上线、换队、换维度和标记到期。
                syncMarkedBlock(player);
                RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), buildSnapshot(player, vehicles));
            }
        }
    }

    private static S2CTacticalRevealSnapshot buildSnapshot(ServerPlayer player, List<AbstractVehicle> vehicles) {
        S2CTacticalRevealSnapshot msg = new S2CTacticalRevealSnapshot();
        msg.dimension = player.serverLevel().dimension().location();
        if (player.isSpectator()) {
            return msg;
        }
        msg.markedEntries = RVP_MarkedTargetManager.getMarkedEntityEntries(player).stream()
                .map(e -> new S2CTacticalRevealSnapshot.MarkedEntry(e.entityId(), e.iffType(), e.pos()))
                .toList();
        AbstractVehicle viewerVehicle = player.getVehicle() instanceof AbstractVehicle vehicle ? vehicle : null;
        Entity origin = viewerVehicle != null ? viewerVehicle : player;
        List<Integer> fireRevealIds = new ArrayList<>();
        List<Integer> friendlyEntityIds = new ArrayList<>();
        // 调用 BFMC 兼容接口优先使用对局队伍，独立 RVP 存档使用记分板和乘员阵营。
        Predicate<Entity> bfmcAllies = RVP_BfmcIff.forViewer(player);
        for (ServerPlayer teammate : player.serverLevel().players()) {
            if (teammate != player && !teammate.isSpectator()
                    && (bfmcAllies != null ? bfmcAllies.test(teammate)
                    : RVP_EcmIff.areTeamsAllied(player.getTeam(), teammate.getTeam()))) {
                friendlyEntityIds.add(teammate.getId());
            }
        }
        for (AbstractVehicle vehicle : vehicles) {
            if (vehicle == viewerVehicle) continue;
            if (bfmcAllies != null ? bfmcAllies.test(vehicle) : RVP_EcmIff.isFriendlyVehicleFor(player, vehicle)) {
                friendlyEntityIds.add(vehicle.getId());
            }
            if (viewerVehicle == null || !isGroundVehicle(vehicle) || origin.distanceToSqr(vehicle) > FIRE_REVEAL_RANGE_SQR) continue;
            Long expireTick = FIRED_GROUND_VEHICLES.get(vehicle.getUUID());
            if (expireTick == null || expireTick <= player.serverLevel().getGameTime()) {
                continue;
            }
            fireRevealIds.add(vehicle.getId());
        }
        msg.fireRevealIds = fireRevealIds;
        msg.friendlyEntityIds = friendlyEntityIds;
        return msg;
    }

    private static void pruneExpired(long gameTime) {
        Iterator<Map.Entry<UUID, Long>> iterator = FIRED_GROUND_VEHICLES.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Long> entry = iterator.next();
            if (entry.getValue() == null || entry.getValue() <= gameTime) {
                iterator.remove();
            }
        }
    }

    private static boolean isGroundVehicle(Entity entity) {
        return entity instanceof WheeledVehicle || entity instanceof TrackedVehicle;
    }

    /** 吊舱创建方块标记时立即更新同维度内有权限的玩家。 */
    public static void syncMarkedBlocks(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            syncMarkedBlock(player);
        }
    }

    private static void syncMarkedBlock(ServerPlayer player) {
        var mark = RVP_MarkedTargetManager.getMarkedBlock(player);
        List<S2CMarkedBlockSync.MarkedBlockEntry> entries = mark == null ? List.of()
                : List.of(new S2CMarkedBlockSync.MarkedBlockEntry(
                        (float) mark.pos().x, (float) mark.pos().y, (float) mark.pos().z, mark.markerName()));
        BlockSnapshot snapshot = new BlockSnapshot(player.serverLevel().dimension().location(), entries);
        if (snapshot.equals(SENT_BLOCK_SNAPSHOTS.get(player.getUUID()))) {
            return;
        }
        S2CMarkedBlockSync msg = new S2CMarkedBlockSync();
        msg.dimension = snapshot.dimension();
        msg.blocks = snapshot.blocks();
        RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
        SENT_BLOCK_SNAPSHOTS.put(player.getUUID(), snapshot);
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        SENT_BLOCK_SNAPSHOTS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        SENT_BLOCK_SNAPSHOTS.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            RVP_MarkedTargetManager.clearLevel(level);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        RVP_MarkedTargetManager.clearAll();
        SENT_BLOCK_SNAPSHOTS.clear();
        FIRED_GROUND_VEHICLES.clear();
    }

    private record BlockSnapshot(ResourceLocation dimension, List<S2CMarkedBlockSync.MarkedBlockEntry> blocks) {}
}
