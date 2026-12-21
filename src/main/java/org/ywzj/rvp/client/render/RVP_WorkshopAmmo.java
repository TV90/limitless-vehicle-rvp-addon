package org.ywzj.rvp.client.render;

import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** 为工坊绘制期间读取弹量的挂架渲染器和骨骼脚本提供满挂载数据。 */
public final class RVP_WorkshopAmmo {
    /** 当前渲染线程正在绘制的工坊预览载具。 */
    private record Preview(AbstractVehicle vehicle, long elapsedMillis) {}
    private static final ThreadLocal<Preview> PREVIEW_VEHICLE = new ThreadLocal<>();

    private RVP_WorkshopAmmo() {
    }

    static boolean isRendering(AbstractVehicle vehicle) {
        var current = PREVIEW_VEHICLE.get();
        return current != null && current.vehicle() == vehicle;
    }

    public static long bayTime(AbstractVehicle vehicle) {
        var current = PREVIEW_VEHICLE.get();
        return current != null && current.vehicle() == vehicle ? current.elapsedMillis() : -1;
    }

    public static float baySampleSeconds(long elapsed, float duration, boolean inverted) {
        float time = Math.min(duration, (elapsed % 7000L) / 1000f);
        boolean opening = (elapsed / 7000L) % 2 == 0;
        return opening != inverted ? time : duration - time;
    }

    public static void renderFull(AbstractVehicle vehicle, long elapsedMillis, Runnable draw) {
        var previous = PREVIEW_VEHICLE.get();
        Map<AbstractVehicleWeapon<?>, Integer> originalAmmo = new IdentityHashMap<>();
        PREVIEW_VEHICLE.set(new Preview(vehicle, elapsedMillis));
        try {
            for (var part : vehicle.getPartUnits()) {
                if (part instanceof WeaponUnit unit) {
                    fill(unit.weapons, originalAmmo);
                    fill(unit.secondaryWeapons, originalAmmo);
                    fill(unit.independentWeapons, originalAmmo);
                }
            }
            draw.run();
        } finally {
            originalAmmo.forEach(AbstractVehicleWeapon::setRemainAmmo);
            if (previous == null) {
                PREVIEW_VEHICLE.remove();
            } else {
                PREVIEW_VEHICLE.set(previous);
            }
        }
    }

    private static void fill(List<AbstractVehicleWeapon<?>> weapons, Map<AbstractVehicleWeapon<?>, Integer> originalAmmo) {
        for (var weapon : weapons) {
            var leaf = RVP_WeaponResolveHelper.unwrap(weapon);
            if (leaf == null) continue;
            int ammo = leaf.getRemainAmmo();
            int capacity = leaf.getMaxCapacity();
            if (ammo < capacity) {
                originalAmmo.put(leaf, ammo);
                leaf.setRemainAmmo(capacity);
            }
        }
    }
}
