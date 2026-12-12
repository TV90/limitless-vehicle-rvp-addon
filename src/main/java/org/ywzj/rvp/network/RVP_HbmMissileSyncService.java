package org.ywzj.rvp.network;

import net.minecraft.server.level.ServerPlayer;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.util.RVP_RadarContactHelper;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.ArrayList;
import java.util.List;

@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_HbmMissileSyncService {

    private static final String HBM_MOD_ID = "hbm_ntm_rebirth";
    private static final double SYNC_RANGE = 6144.0;
    private static final int SYNC_INTERVAL_TICKS = 5;

    private RVP_HbmMissileSyncService() {}

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !ModList.get().isLoaded(HBM_MOD_ID)) {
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

    private static S2CHbmMissileSnapshot buildSnapshot(ServerPlayer player) {
        S2CHbmMissileSnapshot msg = new S2CHbmMissileSnapshot();
        var serverLevel = player.serverLevel();
        msg.dimension = serverLevel.dimension().location();
        // 空包也必须携带身份版本，避免撤销后继续显示旧位置。
        msg.scope = RVP_TacticalRevealSyncService.scope(player);
        var access = org.ywzj.rvp.iff.RVP_TacticalVisibility.forViewer(player);
        if (access.viewer() != null && !access.viewer().canShareMarks()) return msg;
        List<S2CHbmMissileSnapshot.Entry> entries = new ArrayList<>();
        Vec3 playerPos = player.position();
        double rangeSqr = SYNC_RANGE * SYNC_RANGE;
        // O(实体) 遍历已加载实体，替代 ±SYNC_RANGE(6144) 立方体 getEntities（12288³，
        // 每玩家每 tick 的 section 索引遍历灾难级 TPS）
        for (Entity entity : serverLevel.getEntities().getAll()) {
            if (entity.isRemoved() || !entity.isAlive() || !RVP_RadarContactHelper.isHbmMissile(entity)) {
                continue;
            }
            if (entity.position().distanceToSqr(playerPos) > rangeSqr) {
                continue;
            }
            // 此代理同时承担客户端传感器输入；仅给有现成情报或有效岗位的观察者。
            if (access.canSee(entity) || RVP_IffApi.allowsContact(access.match(), entity) && hasSensorInput(player, entity)) entries.add(toEntry(player, entity));
        }
        msg.entries = entries;
        return msg;
    }

    private static boolean hasSensorInput(ServerPlayer player, Entity target) {
        if (!(player.getVehicle() instanceof AbstractVehicle car) || !car.hasPower()
                || !(car.getOwnOperatorUnit(player) instanceof org.ywzj.vehicle.vehicle.part.WeaponUnit station)) return false;
        // 复用现有代理输入范围，授权输入不等于地图可见。
        return station.getRootParentWeaponUnit().getRadarUnits().stream().anyMatch(radar ->
                radar != null && !radar.isUiHide() && org.ywzj.rvp.radar.RVP_RadarScanHelper.isWithinIlluminationEnvelope(radar, target));
    }

    private static S2CHbmMissileSnapshot.Entry toEntry(ServerPlayer player, Entity entity) {
        Vec3 velocity = entity.getDeltaMovement();
        return new S2CHbmMissileSnapshot.Entry(
                entity.getId(),
                classify(player, entity),
                entity.getX(),
                entity.getY(),
                entity.getZ(),
                velocity.x,
                velocity.y,
                velocity.z,
                entity.getYRot(),
                RVP_IffApi.identityOf(player) == null ? RVP_RadarContactHelper.resolveSpecialTargetPos(entity) : null
        );
    }

    private static S2CHbmMissileSnapshot.Affiliation classify(ServerPlayer player, Entity entity) {
        // 对局身份包含历史归属，未知不能由原版队伍或本地来源覆盖。
        var relation = RVP_IffApi.managedRelation(player, entity);
        if (relation != null) return switch (relation) {
            case OWN -> S2CHbmMissileSnapshot.Affiliation.OWN;
            case FRIENDLY -> S2CHbmMissileSnapshot.Affiliation.FRIEND;
            case HOSTILE -> S2CHbmMissileSnapshot.Affiliation.HOSTILE;
            case UNKNOWN -> S2CHbmMissileSnapshot.Affiliation.UNKNOWN;
        };
        AbstractVehicle playerVehicle = player.getVehicle() instanceof AbstractVehicle vehicle ? vehicle : null;
        if (entity == player || entity.getVehicle() == player || (playerVehicle != null && entity.getVehicle() == playerVehicle)) {
            return S2CHbmMissileSnapshot.Affiliation.OWN;
        }
        if (isAllied(player, entity.getTeam())) {
            return S2CHbmMissileSnapshot.Affiliation.FRIEND;
        }
        return S2CHbmMissileSnapshot.Affiliation.HOSTILE;
    }

    private static boolean isAllied(Player player, @Nullable net.minecraft.world.scores.Team team) {
        return player.getTeam() != null && team != null && team.isAlliedTo(player.getTeam());
    }
}
