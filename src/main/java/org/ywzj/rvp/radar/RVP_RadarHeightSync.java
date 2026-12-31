package org.ywzj.rvp.radar;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CRadarTargetHeights;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 雷达从现有服务器世界获知目标高度，与远距画面授权和目标乘员无关。 */
public final class RVP_RadarHeightSync {
    private RVP_RadarHeightSync() {}

    private record Observer(ServerPlayer player, AbstractVehicle vehicle, double rangeSquared) {}

    static void broadcast(ServerLevel level) {
        List<Observer> observers = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (!(player.getVehicle() instanceof AbstractVehicle vehicle)
                    || !vehicle.isAlive() || vehicle.isDestroyed() || !vehicle.hasPower()
                    || !(vehicle.getOwnOperatorUnit(player) instanceof WeaponUnit station)
                    || station.getOwner() != player) {
                continue;
            }
            double range = maxPhaseRadarRange(vehicle);
            if (range > 0) observers.add(new Observer(player, vehicle, range * range));
        }
        if (observers.isEmpty()) return;

        List<AbstractVehicle> candidates = new ArrayList<>();
        for (Entity entity : level.getEntities().getAll()) {
            if (entity instanceof AbstractVehicle vehicle && vehicle.isAlive() && !vehicle.isDestroyed()) {
                candidates.add(vehicle);
            }
        }
        Map<Integer, Float> samples = new HashMap<>();
        for (Observer observer : observers) {
            var message = snapshot(level, observer.vehicle(), observer.rangeSquared(), candidates, samples);
            RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(observer::player), message);
        }
    }

    private static double maxPhaseRadarRange(AbstractVehicle vehicle) {
        double range = 0;
        for (PartUnit<?> part : vehicle.getPartUnits()) {
            if (part instanceof RadarUnit radar && radar.isOn() && RVP_RadarSelfFilter.isPhaseRadar(radar)
                    && Float.isFinite(radar.getMaxScanDistance())) {
                range = Math.max(range, radar.getMaxScanDistance());
            }
        }
        return range;
    }

    /** 每轮每个实体至多读取一次地形，所有雷达观察者共用该测量。 */
    public static S2CRadarTargetHeights snapshot(ServerLevel level, AbstractVehicle observer, double rangeSquared,
                                                 Iterable<AbstractVehicle> candidates, Map<Integer, Float> samples) {
        Map<Integer, Float> heights = new HashMap<>();
        for (AbstractVehicle target : candidates) {
            // 高度样本须覆盖水平范围内的隐身机，仍以真实高度检查扫描上下限。
            if (target == observer || target.level() != level
                    || RVP_AspectRcs.radarDistanceSqr(target, observer.position(), target.position()) > rangeSquared
                    || !target.isAlive() || target.isDestroyed()) {
                continue;
            }
            float height = samples.computeIfAbsent(target.getId(),
                    id -> (float) RVP_RadarScanHelper.loadedHeightAboveGround(level, target.getBoundingBox().getCenter()));
            if (Float.isFinite(height)) heights.put(target.getId(), height);
        }
        return new S2CRadarTargetHeights(level.dimension().location(), observer.getId(), heights);
    }
}
