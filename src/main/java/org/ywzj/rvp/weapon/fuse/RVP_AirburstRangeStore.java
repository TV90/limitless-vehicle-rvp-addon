package org.ywzj.rvp.weapon.fuse;

import net.minecraft.world.level.Level;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 每载具炮塔、每武器槽位的可编程空爆测距结果（米，与 MCH {@code airburstDist} 一致）。
 */
public final class RVP_AirburstRangeStore {

    private record Range(int meters, WeakReference<Level> owner) {}
    private static final Map<Long, Range> RANGES = new ConcurrentHashMap<>();

    private RVP_AirburstRangeStore() {}

    public static long key(AbstractVehicle vehicle, WeaponUnit unit, int weaponIndex) {
        return ((long) vehicle.getId() << 32)
                | ((long) unit.getIndex() << 16)
                | (weaponIndex & 0xFFFF);
    }

    public static int get(AbstractVehicle vehicle, WeaponUnit unit, int weaponIndex) {
        var range = RANGES.get(key(vehicle, unit, weaponIndex));
        return range == null ? 0 : range.meters();
    }

    public static void set(AbstractVehicle vehicle, WeaponUnit unit, int weaponIndex, int distanceMeters) {
        long key = key(vehicle, unit, weaponIndex);
        if (distanceMeters <= 0) {
            RANGES.remove(key);
        } else {
            RANGES.put(key, new Range(distanceMeters, new WeakReference<>(vehicle.level())));
        }
    }

    public static void clearVehicle(int vehicleId) {
        RANGES.keySet().removeIf(k -> (int) (k >> 32) == vehicleId);
    }

    public static void clearLevel(Level level) {
        RANGES.values().removeIf(range -> range.owner().refersTo(level));
    }

    /** 停服时清空全部空爆测距，避免载具 id 复用后读到旧值。 */
    public static void clearAll() {
        RANGES.clear();
    }
}
