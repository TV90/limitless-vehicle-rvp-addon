package org.ywzj.rvp.drive;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.structure.OBB;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** 服务端临时通行接口。玩法方持有授权，RVP 只过滤指定两辆车之间的物理接触。 */
public final class RVP_VehiclePassage {
    /** 只在服务器主线程登记和查询，两个方向共用同一份许可。 */
    private static final Map<AbstractVehicle, Pair> ACTIVE = new IdentityHashMap<>();

    private RVP_VehiclePassage() {}

    /** 由持有双方驾驶权的玩法端调用，valid 复核本局身份、座位和期限。返回撤销动作，冲突时返回 null。 */
    public static Runnable begin(Entity first, Entity second, BooleanSupplier valid) {
        if (!(first instanceof AbstractVehicle a) || !(second instanceof AbstractVehicle b) || a == b
                || !(a.level() instanceof ServerLevel level) || level != b.level() || !level.getServer().isSameThread()
                || ACTIVE.containsKey(a) || ACTIVE.containsKey(b) || !valid.getAsBoolean()) return null;
        var pair = new Pair(a, b, valid);
        ACTIVE.put(a, pair);
        ACTIVE.put(b, pair);
        return pair::close;
    }

    /** 仅检查车对成员，不影响其他车辆、地面接触和受击盒。 */
    private static AbstractVehicle partner(AbstractVehicle vehicle) {
        if (vehicle.level().isClientSide()) return null;
        Pair pair = ACTIVE.get(vehicle);
        if (pair == null) return null;
        if (!pair.valid.getAsBoolean()) {
            pair.close();
            return null;
        }
        return vehicle == pair.a ? pair.b : pair.a;
    }

    /** 在本体执行撞击与分离速度计算前查询。 */
    public static boolean skipsPush(AbstractVehicle vehicle, AbstractVehicle other) {
        return partner(vehicle) == other;
    }

    /** 本体车体采样和悬挂探测共用此列表。只移除本次查询中的对车主盒引用。 */
    public static void filterSupports(AbstractVehicle vehicle, List<OBB> boxes) {
        if (boxes.isEmpty()) return;
        AbstractVehicle other = partner(vehicle);
        if (other == null) return;
        OBB box = other.getMainCubeOBB().obb();
        boxes.removeIf(candidate -> candidate == box);
    }

    /** 车辆离开世界时同步撤销，另一辆车立即恢复本体行为。 */
    public static void leave(AbstractVehicle vehicle) {
        if (vehicle.level().isClientSide()) return;
        Pair pair = ACTIVE.get(vehicle);
        if (pair != null) pair.close();
    }

    /** 旧的释放回执不能撤销后来登记的车对。 */
    private record Pair(AbstractVehicle a, AbstractVehicle b, BooleanSupplier valid) {
        void close() {
            if (ACTIVE.get(a) == this) {
                ACTIVE.remove(a);
                ACTIVE.remove(b);
            }
        }
    }
}
