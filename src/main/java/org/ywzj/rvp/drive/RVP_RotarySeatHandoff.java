package org.ywzj.rvp.drive;

import net.minecraft.world.entity.player.Player;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.vehicle.control.ControlUnit;

import java.util.WeakHashMap;

/** 同机换座不触发上下车事件。在本体 tickMove 前处理空驾驶位，不能等移动事件再纠偏。 */
public final class RVP_RotarySeatHandoff {
    /** 仅服务端主线程读写。弱键避免临时离座的直升机卸载后被保留，值为交接时的航向。 */
    private static final WeakHashMap<ControlUnit, Float> waiting = new WeakHashMap<>();

    private RVP_RotarySeatHandoff() {}

    public static void beforeMovement(RotaryWingVehicle aircraft) {
        // 只处理有人乘坐的多座旋翼机。调用本体驾驶控制器区分驾驶位和炮手位。
        if (aircraft.uav || aircraft.seats.size() < 2) return;
        var input = aircraft.getDriverControlUnit();
        var pilot = aircraft.getDriver();
        if (pilot != null && !waiting.containsKey(input)) return;
        // 交还给空机、AI、自动着舰或其它接管逻辑后，不再沿用旧航向。
        if (!aircraft.isVehicle() || (pilot != null && !(pilot instanceof Player))
                || aircraft.isDestroyed() || RVP_DriveServer.locked(aircraft)) {
            waiting.remove(input);
            return;
        }
        // 驾驶员离开和返回都会触发本体 reset，直到驾驶位首次有效输入前都需要保护。
        hold(input, aircraft.getYRot(), pilot == null);
    }

    static void hold(ControlUnit input, float yaw, boolean vacant) {
        Float heading = waiting.get(input);
        if (heading == null) {
            if (!vacant) return;
            heading = yaw;
            waiting.put(input, heading);
        }
        // 保留原有俯仰回平、总距和悬停。以原航向为目标，由本体消除转速，避免空座追向世界 0°。
        input.yRot = heading;
    }

    /** 以实际通过校验的输入作为交接完成信号。炮手包对应不同控制器，合法 0° 也立即放行。 */
    public static void accept(ControlUnit input) {
        waiting.remove(input);
    }
}
