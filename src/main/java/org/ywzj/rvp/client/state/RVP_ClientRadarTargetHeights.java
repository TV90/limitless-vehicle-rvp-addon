package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.nbt.CompoundTag;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponBayUnit;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.network.S2CRadarTargetHeights;

/** 仅为收到样本时所处的客户端世界和操作载具保留短期高度、朝向与开舱状态。 */
public final class RVP_ClientRadarTargetHeights {
    private static final int MAX_AGE_TICKS = S2CRadarTargetHeights.INTERVAL_TICKS * 3;

    private record Snapshot(ClientLevel level, int observerId, long receivedAt, S2CRadarTargetHeights data) {}

    @Nullable private static Snapshot snapshot;

    private RVP_ClientRadarTargetHeights() {}

    public static void receive(S2CRadarTargetHeights message) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;
        ClientLevel level = client.level;
        Entity observer = client.player == null ? null : client.player.getVehicle();
        if (level != null && observer != null && observer.getId() == message.observerId()
                && level.dimension().location().equals(message.dimension())) {
            snapshot = new Snapshot(level, observer.getId(), level.getGameTime(), message);
            // 已存在的雷达副本立即更新，先于本体的下一次扫描。
            refreshBroadcasts();
        }
    }

    /** 换世界、换车或过期时不允许使用上一批姿态。 */
    @Nullable
    private static Snapshot current(ClientLevel level) {
        Snapshot current = snapshot;
        if (current == null || current.level() != level) return null;
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.level != level) return null;
        var player = client.player;
        Entity observer = player == null ? null : player.getVehicle();
        long age = current.level().getGameTime() - current.receivedAt();
        if (observer == null || observer.getId() != current.observerId() || age < 0 || age > MAX_AGE_TICKS) {
            return null;
        }
        return current;
    }

    public static double height(Entity target) {
        Snapshot state = target.level() instanceof ClientLevel level ? current(level) : null;
        return state == null ? Double.NaN : state.data().heights().getOrDefault(target.getId(), Float.NaN);
    }

    /** 本体广播与 RVP 样本到达次序不固定，补上晚到或重新创建的雷达副本。 */
    public static void refreshBroadcasts() {
        // 首次收包前、无世界和退服清理期间都没有可交接的目标。
        if (snapshot == null) return;
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.level == null) return;
        Snapshot state = current(client.level);
        var player = LocalVehiclePlayer.instance;
        if (state == null || player == null) return;
        for (var entry : state.data().aspects().entrySet()) {
            var copy = player.serverEntities.get(entry.getKey());
            if (copy != null && copy.entity instanceof AbstractVehicle target && target.remote
                    && target.level() == state.level() && target.getId() == entry.getKey()) {
                // 仅更新本体雷达副本，不改世界实体、渲染代理或玩家实际舱门。
                apply(target, entry.getValue());
            }
        }
    }

    /** 仅对有新鲜样本的远距目标放行，杜绝开机首帧采用默认朝向。 */
    public static boolean hasAspect(AbstractVehicle target) {
        Snapshot state = target.level() instanceof ClientLevel level ? current(level) : null;
        var pose = state == null ? null : state.data().aspects().get(target.getId());
        return pose != null && pose.vehicleId().equals(target.getVehicleId());
    }

    /** 读取服务端开关，不调用需要本机电源和驾驶员权限的交互式开舱方法。 */
    private static void apply(AbstractVehicle target, S2CRadarTargetHeights.Aspect pose) {
        if (!pose.vehicleId().equals(target.getVehicleId())) return;
        target.setYRot(pose.yaw());
        for (var part : target.getPartUnits()) {
            if (!(part instanceof WeaponBayUnit bay)) continue;
            boolean open = pose.openBays().contains(bay.getIndex());
            if (bay.isOn() == open) continue;
            // 用本体部件的局部存档接口只恢复 on，关舱同样显式写回，不触发操作消息。
            CompoundTag tag = new CompoundTag();
            tag.putBoolean("on", open);
            bay.deserializeNBT(tag);
        }
    }

    public static void clear() {
        snapshot = null;
    }
}
