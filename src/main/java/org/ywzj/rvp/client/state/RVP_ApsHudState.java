package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.network.S2CApsHudSync;

/** 只保留本地乘坐车辆的快照，换世界后实体 ID 重用不能继承旧对局的补给状态。 */
public final class RVP_ApsHudState {
    /** 快照所属的实际实体，避免持有旧世界。 */
    private static java.lang.ref.WeakReference<Entity> vehicle = new java.lang.ref.WeakReference<>(null);
    /** 服务端最近一次下发的本车快照。 */
    private static S2CApsHudSync snapshot;

    public static void update(S2CApsHudSync message) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        // 只接受已进入当前世界的载具快照。
        var entity = level.getEntity(message.vehicleEntityId());
        if (entity == null) return;
        if (vehicle.get() != entity) vehicle = new java.lang.ref.WeakReference<>(entity);
        snapshot = message;
    }

    public static @Nullable S2CApsHudSync get(int vehicleEntityId) {
        var level = Minecraft.getInstance().level;
        Entity current = vehicle.get();
        return current != null && current.level() == level && !current.isRemoved()
                && current.getId() == vehicleEntityId ? snapshot : null;
    }

    private RVP_ApsHudState() {}
}
