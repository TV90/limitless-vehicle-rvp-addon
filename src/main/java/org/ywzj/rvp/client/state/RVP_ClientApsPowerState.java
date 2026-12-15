package org.ywzj.rvp.client.state;

import org.ywzj.rvp.network.S2CApsPowerSync;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.HashMap;
import java.util.Map;

/**
 * 客户端 APS 总开关镜像（按载具实体 ID）。
 *
 * <p>服务端权威状态经 {@link S2CApsPowerSync} 同步；玩家按本体雷达开关键时先本地翻转，
 * 让反辐射 HUD 当帧即可响应，再等服务器确认包覆盖。换世界/断线时由客户端清理入口清空，
 * 避免实体 ID 复用时继承上一局状态。</p>
 */
public final class RVP_ClientApsPowerState {

    /** 载具实体 ID → APS 总开关；缺省视为开启（与服务端新载具默认一致）。 */
    private static final Map<Integer, Boolean> POWER = new HashMap<>();

    private RVP_ClientApsPowerState() {
    }

    /** 收包入口（客户端主线程）：写入服务端权威状态。 */
    public static void apply(S2CApsPowerSync msg) {
        POWER.put(msg.vehicleId(), msg.on());
    }

    /** 查询该载具 APS 是否开启；未收到同步时默认开启。 */
    public static boolean isEnabled(AbstractVehicle vehicle) {
        return vehicle == null || POWER.getOrDefault(vehicle.getId(), true);
    }

    /** 按键时本地乐观写入并等待服务端确认。 */
    public static void setLocal(int vehicleId, boolean on) {
        POWER.put(vehicleId, on);
    }

    /** 换世界/断线清理世界内缓存。 */
    public static void clear() {
        POWER.clear();
    }
}
