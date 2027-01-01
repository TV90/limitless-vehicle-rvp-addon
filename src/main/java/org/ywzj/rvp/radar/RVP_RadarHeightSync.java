package org.ywzj.rvp.radar;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CRadarTargetHeights;
import org.ywzj.rvp.network.S2CRadarTargetHeights.Aspect;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponBayUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 雷达从现有服务器世界获知目标高度，与远距画面授权和目标乘员无关。 */
public final class RVP_RadarHeightSync {
    private RVP_RadarHeightSync() {}

    /** 全部工作雷达的覆盖半径平方，另记相控阵高度采样半径平方。 */
    private record Observer(ServerPlayer player, AbstractVehicle vehicle, double rangeSquared, double phaseSquared) {}

    static void broadcast(ServerLevel level) {
        List<Observer> observers = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (!(player.getVehicle() instanceof AbstractVehicle vehicle)
                    || !vehicle.isAlive() || vehicle.isDestroyed() || !vehicle.hasPower()
                    || !(vehicle.getOwnOperatorUnit(player) instanceof WeaponUnit station)
                    || station.getOwner() != player) {
                continue;
            }
            // 机械雷达和相控阵都按 RCS 筛选远距联系人，但机械雷达不采集额外的地形高度。
            double range = 0, phase = 0;
            for (PartUnit<?> part : vehicle.getPartUnits()) {
                if (!(part instanceof RadarUnit radar) || !radar.isOn()
                        || !Float.isFinite(radar.getMaxScanDistance()) || radar.getMaxScanDistance() <= 0) continue;
                // 采样以载具原点为中心，补上实际天线偏移，避免量程边缘漏发状态。
                double radius = radar.getMaxScanDistance() + radar.worldRadarPosition().distanceTo(vehicle.position());
                range = Math.max(range, radius);
                if (RVP_RadarSelfFilter.isPhaseRadar(radar)) phase = Math.max(phase, radius);
            }
            if (range > 0) observers.add(new Observer(player, vehicle, range * range, phase * phase));
        }
        if (observers.isEmpty()) return;

        List<AbstractVehicle> candidates = new ArrayList<>();
        for (Entity entity : level.getEntities().getAll()) {
            if (entity instanceof AbstractVehicle vehicle && vehicle.isAlive() && !vehicle.isDestroyed()) {
                candidates.add(vehicle);
            }
        }
        Map<Integer, Float> samples = new HashMap<>();
        // 同一轮每架飞机只遍历一次部件，朝向与舱门不依赖观察方。
        Map<Integer, Aspect> poses = new HashMap<>();
        for (Observer observer : observers) {
            var message = snapshot(level, observer.vehicle(), observer.rangeSquared(),
                    observer.phaseSquared(), candidates, samples, poses);
            if (observer.phaseSquared() == 0 && message.aspects().isEmpty()) continue;
            RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(observer::player), message);
        }
    }

    /** 读取当前实际开启的弹舱，包括多个同时开启和全部关闭。 */
    static Aspect capture(AbstractVehicle target) {
        List<Integer> open = new ArrayList<>();
        for (PartUnit<?> part : target.getPartUnits()) {
            if (part instanceof WeaponBayUnit bay && bay.isOn()) open.add(bay.getIndex());
        }
        return new Aspect(target.getVehicleId(), target.getYRot(), open);
    }

    /** 单个相控阵使用同一半径采集高度与姿态，调用方可以共用地形测量表。 */
    public static S2CRadarTargetHeights snapshot(ServerLevel level, AbstractVehicle observer, double rangeSquared,
                                                 Iterable<AbstractVehicle> candidates, Map<Integer, Float> samples) {
        return snapshot(level, observer, rangeSquared, rangeSquared, candidates, samples, new HashMap<>());
    }

    /** 先按标称范围取样，不能按关舱探测结果筛选，否则远距开舱永远不能触发首次发现。 */
    private static S2CRadarTargetHeights snapshot(ServerLevel level, AbstractVehicle observer,
                                                 double rangeSquared, double phaseSquared,
                                                 Iterable<AbstractVehicle> candidates, Map<Integer, Float> samples,
                                                 Map<Integer, Aspect> poses) {
        Map<Integer, Float> heights = new HashMap<>();
        Map<Integer, Aspect> aspects = new HashMap<>();
        for (AbstractVehicle target : candidates) {
            if (target == observer || target.level() != level || !target.isAlive() || target.isDestroyed()) continue;
            // 与搜索共用隐身机水平距离规则。高度样本仍来自真实包围盒。
            double distance = RVP_AspectRcs.radarDistanceSqr(target, observer.position(), target.position());
            if (distance > rangeSquared) continue;
            if (RVP_AspectRcs.needsRadarState(target) && Float.isFinite(target.getYRot())) {
                aspects.put(target.getId(), poses.computeIfAbsent(target.getId(), id -> capture(target)));
            }
            if (phaseSquared == 0 || distance > phaseSquared) continue;
            float height = samples.computeIfAbsent(target.getId(),
                    id -> (float) RVP_RadarScanHelper.loadedHeightAboveGround(level, target.getBoundingBox().getCenter()));
            if (Float.isFinite(height)) heights.put(target.getId(), height);
        }
        return new S2CRadarTargetHeights(level.dimension().location(), observer.getId(), heights, aspects);
    }
}
