package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import org.ywzj.rvp.client.screen.RVP_AtvScreen;
import org.ywzj.rvp.guidance.RVP_AtvBindings;
import org.ywzj.rvp.guidance.RVP_AtvBindings.Key;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.network.RVP_AtvPacket;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponSensorHelper;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 只缓存当前操作席。切换车辆后按序号丢弃上一辆车的迟到回包。 */
public final class RVP_ClientAtv {
    private static WeaponUnit station;
    private static UUID lastLock;
    private static List<Key> keys = List.of();
    private static int capacity = RVP_AtvBindings.DEFAULT;
    private static int sequence, wait;
    private static boolean synced;
    private RVP_ClientAtv() {}

    public static boolean selected(WeaponUnit unit) {
        var weapon = unit == null ? null : RVP_WeaponResolveHelper.currentPrimaryRvp(unit);
        return weapon != null && weapon.getData().getGuidanceData().getGuidanceType() == RVP_EnumGuidanceType.ATV;
    }

    public static List<Key> keys() { return keys; }
    public static int capacity() { return capacity; }
    public static boolean synced() { return synced; }
    public static boolean pending() { return wait > 0; }

    private static void send(boolean edit) {
        wait = 60;
        RVP_Network.CHANNEL.sendToServer(new RVP_AtvPacket.Request(station.getVehicle().getUUID(),
                ++sequence, edit, edit ? keys : List.of()));
    }

    public static void receive(RVP_AtvPacket.Reply message) {
        if (station == null || sequence != message.sequence()
                || !station.getVehicle().getUUID().equals(message.vehicle())) return;
        keys = message.keys();
        capacity = message.limit();
        synced = true;
        wait = 0;
    }

    public static void update(List<Key> next) {
        if (!synced || station == null) return;
        var normalized = RVP_AtvBindings.normalize(next, capacity);
        if (normalized.equals(keys)) return;
        keys = normalized;
        send(true);
    }

    private static void switchTo(WeaponUnit unit) {
        if (unit == station) return;
        station = unit;
        lastLock = null;
        keys = List.of();
        synced = false;
        wait = 0;
        capacity = RVP_AtvBindings.DEFAULT;
        if (unit != null) send(false);
    }

    public static void tick(WeaponUnit unit) {
        var mc = Minecraft.getInstance();
        switchTo(unit);
        if (station == null) {
            if (mc.screen instanceof RVP_AtvScreen) mc.setScreen(null);
            return;
        }
        if (wait > 0 && --wait == 0) send(false);
        if (!synced || RVP_ClientHitlState.isActive()) return;
        var entity = RVP_WeaponSensorHelper.effectiveOrStatic(unit) == WeaponUnitData.FireControlSensorType.EO
                ? unit.getLockedEntity() : null;
        if (entity == null || !entity.isAlive()) {
            lastLock = null;
        } else if (!entity.getUUID().equals(lastLock)) {
            // 只处理光电锁定的上升沿，手动移除后不会每帧重新加入。
            lastLock = entity.getUUID();
            var key = RVP_AtvBindings.key(entity);
            if (key != null && key.available() && !keys.contains(key)) {
                var next = new ArrayList<>(keys);
                next.add(key);
                update(next);
            }
        }
    }

    public static boolean open() {
        var mc = Minecraft.getInstance();
        var local = LocalVehiclePlayer.instance;
        if (mc.screen != null || RVP_ClientHitlState.isActive() || local == null || !local.onVehicle()
                || !selected(local.getWeaponUnit())) return false;
        switchTo(local.getWeaponUnit());
        mc.setScreen(new RVP_AtvScreen());
        return true;
    }

    public static boolean readyOrOpen(AbstractVehicle vehicle) {
        if (Minecraft.getInstance().screen != null || RVP_ClientHitlState.isActive()) return false;
        if (station != null && station.getVehicle() == vehicle && synced && !keys.isEmpty()) return !pending();
        open();
        return false;
    }
}
