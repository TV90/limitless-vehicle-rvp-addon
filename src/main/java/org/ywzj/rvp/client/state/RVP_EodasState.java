package org.ywzj.rvp.client.state;

import org.jetbrains.annotations.Nullable;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;

/** 座舱 EODAS 与第三人称夜视、武器站热像各自独立。 */
public final class RVP_EodasState {
    private static FixedWingVehicle selected;

    private RVP_EodasState() {}

    public static boolean isCockpitMode(LocalVehiclePlayer player) {
        return player != null && player.viewType == LocalVehiclePlayer.ViewType.OPERATOR
                && player.vehicle instanceof FixedWingVehicle aircraft
                && RVP_ClientInfraredSearch.hasEodas(aircraft);
    }

    public static void toggle(LocalVehiclePlayer player) {
        if (isCockpitMode(player) && RVP_ClientInfraredSearch.hasActiveEodas(player.vehicle)
                && !RVP_ClientFcsState.isDestroyed(player.vehicle)) {
            selected = selected == player.vehicle ? null : (FixedWingVehicle) player.vehicle;
        }
    }

    @Nullable
    public static FixedWingVehicle activeAircraft() {
        LocalVehiclePlayer player = LocalVehiclePlayer.instance;
        return selected != null && player != null && selected == player.vehicle
                && isCockpitMode(player) && !RVP_ClientFcsState.isDestroyed(selected)
                && RVP_ClientInfraredSearch.hasActiveEodas(selected)
                && !RVP_ClientHitlState.isActive() ? selected : null;
    }

    public static void updateVehicle(@Nullable AbstractVehicle vehicle) {
        if (selected != null && (selected != vehicle || RVP_ClientFcsState.isDestroyed(vehicle)
                || !RVP_ClientInfraredSearch.hasActiveEodas(selected))) {
            reset();
        }
    }

    public static void reset() {
        selected = null;
    }
}
