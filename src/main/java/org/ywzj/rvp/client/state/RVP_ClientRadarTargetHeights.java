package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.network.S2CRadarTargetHeights;

/** 仅为收到样本时所处的客户端世界和操作载具保留短期高度数据。 */
public final class RVP_ClientRadarTargetHeights {
    private static final int MAX_AGE_TICKS = S2CRadarTargetHeights.INTERVAL_TICKS * 3;

    private record Snapshot(ClientLevel level, int observerId, long receivedAt, S2CRadarTargetHeights data) {}

    @Nullable private static Snapshot snapshot;

    private RVP_ClientRadarTargetHeights() {}

    public static void receive(S2CRadarTargetHeights message) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        Entity observer = client.player == null ? null : client.player.getVehicle();
        if (level != null && observer != null && observer.getId() == message.observerId()
                && level.dimension().location().equals(message.dimension())) {
            snapshot = new Snapshot(level, observer.getId(), level.getGameTime(), message);
        }
    }

    public static double height(Entity target) {
        Snapshot current = snapshot;
        if (current == null || current.level() != target.level()) return Double.NaN;
        var player = Minecraft.getInstance().player;
        Entity observer = player == null ? null : player.getVehicle();
        long age = current.level().getGameTime() - current.receivedAt();
        if (observer == null || observer.getId() != current.observerId() || age < 0 || age > MAX_AGE_TICKS) {
            return Double.NaN;
        }
        return current.data().heights().getOrDefault(target.getId(), Float.NaN);
    }

    public static void clear() {
        snapshot = null;
    }
}
