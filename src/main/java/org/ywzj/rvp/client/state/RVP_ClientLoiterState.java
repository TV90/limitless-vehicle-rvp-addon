package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.network.S2CLoiterStateSync;
import org.ywzj.rvp.network.S2CLoiterStateSync.LoiterCircle;

import java.util.List;

/**
 * 客户端盘旋状态缓存，存储从服务端同步的盘旋圆信息供战术地图渲染。
 */
public final class RVP_ClientLoiterState {

    /** 当前身份下可读取的盘旋计划。 */
    private static List<LoiterCircle> circles = List.of();

    private RVP_ClientLoiterState() {}

    public static void applySnapshot(S2CLoiterStateSync msg) {
        // 盘旋圆和其余战术坐标一起执行世界与身份检查。
        if (RVP_ClientIff.accept(Minecraft.getInstance().level, msg.dimension, msg.scope)) circles = msg.circles;
    }

    static void clear() {
        circles = List.of();
    }

    public static List<LoiterCircle> getCircles(@Nullable ResourceLocation currentDimension) {
        if (currentDimension == null) {
            return List.of();
        }
        return circles.stream().filter(c -> currentDimension.equals(c.dimension())).toList();
    }

    /** 当前载具是否在盘旋 */
    public static boolean isVehicleLoitering(int vehicleEntityId) {
        return circles.stream().anyMatch(c -> c.active() && c.vehicleEntityId() == vehicleEntityId);
    }
}
