package org.ywzj.rvp.drive;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.structure.OBB;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** 服务端通行接口。玩法方持有授权，RVP 只过滤有效组员之间或指定车对之间的物理接触。 */
public final class RVP_VehiclePassage {
    /** 只在服务器主线程登记和查询，两个方向共用同一份许可。 */
    private static final Map<AbstractVehicle, Pair> ACTIVE = new IdentityHashMap<>();
    /** 本体推挤传入实体，支撑查询传入车体主盒。两个引用指向同一登记，无需枚举全组车辆。 */
    private static final Map<Object, Member> MEMBERS = new IdentityHashMap<>();

    private RVP_VehiclePassage() {}

    /** 玩法方为每局每阵营提供独立组对象。临时失权只暂停通行，调用返回动作退出组，冲突时返回 null。 */
    public static Runnable join(Entity car, Object group, BooleanSupplier valid) {
        if (!(car instanceof AbstractVehicle vehicle) || !(vehicle.level() instanceof ServerLevel level)
                || !level.getServer().isSameThread() || group == null || valid == null
                || ACTIVE.containsKey(vehicle) || MEMBERS.containsKey(vehicle)) return null;
        // 本体主盒随车更新位置，支撑列表直接引用该盒。
        OBB box = vehicle.getMainCubeOBB().obb();
        var member = new Member(vehicle, box, group, valid);
        MEMBERS.put(vehicle, member);
        MEMBERS.put(box, member);
        return member::close;
    }

    /** 由持有双方驾驶权的玩法端调用，valid 复核本局身份、座位和期限。返回撤销动作，冲突时返回 null。 */
    public static Runnable begin(Entity first, Entity second, BooleanSupplier valid) {
        if (!(first instanceof AbstractVehicle a) || !(second instanceof AbstractVehicle b) || a == b
                || !(a.level() instanceof ServerLevel level) || level != b.level() || !level.getServer().isSameThread()
                || ACTIVE.containsKey(a) || ACTIVE.containsKey(b) || MEMBERS.containsKey(a) || MEMBERS.containsKey(b)
                || !valid.getAsBoolean()) return null;
        var pair = new Pair(a, b, valid);
        ACTIVE.put(a, pair);
        ACTIVE.put(b, pair);
        return pair::close;
    }

    /** 仅检查车对成员，不影响其他车辆、地面接触和受击盒。 */
    private static AbstractVehicle partner(AbstractVehicle vehicle) {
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
        if (vehicle.level().isClientSide()) return false;
        Member member = MEMBERS.get(vehicle);
        return member != null ? member.passes(MEMBERS.get(other)) : partner(vehicle) == other;
    }

    /** 本体车体采样和悬挂探测共用此列表。只移除本次查询中可通行车辆的主盒引用。 */
    public static void filterSupports(AbstractVehicle vehicle, List<OBB> boxes) {
        if (boxes.isEmpty() || vehicle.level().isClientSide()) return;
        Member member = MEMBERS.get(vehicle);
        if (member != null) {
            boxes.removeIf(box -> member.passes(MEMBERS.get(box)));
            return;
        }
        AbstractVehicle other = partner(vehicle);
        if (other == null) return;
        OBB box = other.getMainCubeOBB().obb();
        boxes.removeIf(candidate -> candidate == box);
    }

    /** 车辆离开世界时同步撤销，不影响其他组员之间的通行。 */
    public static void leave(AbstractVehicle vehicle) {
        if (vehicle.level().isClientSide()) return;
        Member member = MEMBERS.get(vehicle);
        if (member != null) member.close();
        Pair pair = ACTIVE.get(vehicle);
        if (pair != null) pair.close();
    }

    /** 车辆及主盒共享组标识和即时权限。旧回执不能撤销重新入组的车辆。 */
    private record Member(AbstractVehicle car, OBB box, Object group, BooleanSupplier valid) {
        boolean passes(Member other) {
            return other != null && other != this && group == other.group && car.level() == other.car.level()
                    && valid.getAsBoolean() && other.valid.getAsBoolean();
        }

        void close() {
            if (MEMBERS.get(car) == this) {
                MEMBERS.remove(car);
                MEMBERS.remove(box);
            }
        }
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
