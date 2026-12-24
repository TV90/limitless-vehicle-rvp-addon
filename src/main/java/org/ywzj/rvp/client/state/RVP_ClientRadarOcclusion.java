package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.network.S2CRadarOcclusion;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** 仅为当前客户端世界及本机操作的载具保存服务端下发的雷达遮挡目标名单。 */
public final class RVP_ClientRadarOcclusion {
    private static final int MAX_AGE_TICKS = S2CRadarOcclusion.INTERVAL_TICKS * 3;

    private record Snapshot(ClientLevel level, int observerId, long receivedAt,
                            Map<String, Set<Integer>> occludedByRadar) {}

    @Nullable
    private static Snapshot snapshot;

    private RVP_ClientRadarOcclusion() {}

    public static void receive(S2CRadarOcclusion message) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        Entity observer = client.player == null ? null : client.player.getVehicle();
        if (level != null && observer != null && observer.getId() == message.observerId()
                && level.dimension().location().equals(message.dimension())) {
            applySnapshot(level, observer.getId(), level.getGameTime(), message.occludedByRadar());
        }
    }

    public static void applySnapshot(ClientLevel level, int observerId, long receivedAt,
                                     Map<String, Set<Integer>> occludedByRadar) {
        Map<String, Set<Integer>> copy = new HashMap<>();
        occludedByRadar.forEach((radarId, ids) -> copy.put(radarId, Set.copyOf(ids)));
        snapshot = new Snapshot(level, observerId, receivedAt, Map.copyOf(copy));
    }

    public static boolean isOccluded(Level level, int observerId, String radarId, int targetId) {
        Snapshot current = snapshot;
        if (current == null || current.level() != level || current.observerId() != observerId
                || radarId == null) {
            return false;
        }
        long age = level.getGameTime() - current.receivedAt();
        if (age < 0 || age > MAX_AGE_TICKS) {
            return false;
        }
        Set<Integer> ids = current.occludedByRadar().get(radarId);
        return ids != null && ids.contains(targetId);
    }

    public static void clear() {
        snapshot = null;
    }
}
