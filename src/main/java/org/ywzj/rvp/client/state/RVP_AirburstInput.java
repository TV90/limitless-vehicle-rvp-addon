package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.ywzj.rvp.network.C2SSetAirburstRange;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.rvp.weapon.data.RVP_FuseData;
import org.ywzj.rvp.weapon.fuse.RVP_AirburstRangeStore;
import org.ywzj.rvp.weapon.util.RVP_WeaponLeafResolver;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

/** 使用已完成的激光测距结果给当前叶子弹种装订，AHEAD 仍由目标锁定解算。 */
public final class RVP_AirburstInput {
    private RVP_AirburstInput() {}

    public static void onLaserResult(WeaponUnit weaponUnit, double distance) {
        if (weaponUnit == null || weaponUnit.getCurrentWeapon().isEmpty()) {
            return;
        }
        // 分组/多弹种槽：解到当前选中的叶子武器（如 HE 组里的 3OF82），外层 multi 不是 RVP 武器
        AbstractVehicleWeapon<?> resolved = RVP_WeaponLeafResolver.resolveLeaf(weaponUnit).orElse(null);
        if (!(resolved instanceof RVP_WeaponBase weapon)) {
            return;
        }
        int leafIndex = weapon.getIndex();
        // ahead 武器的装订方式是锁定目标（R 键走 fireControlLock，由 programForShot 解算引信距离），
        // 不走测距装订；未锁定时弹丸照常直射（像普通机炮）
        if (weapon.getData().getFuseData().isAheadEnabled()) {
            return;
        }
        RVP_FuseData fuse = weapon.getData().getFuseData();
        if (!fuse.isProgrammableAirburst()) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        AbstractVehicle vehicle = LocalVehiclePlayer.instance.vehicle;
        if (vehicle == null) {
            return;
        }

        int dist = Double.isFinite(distance) ? (int) Math.round(distance) : 0;
        int min = fuse.getAirburstMeasureMin();
        int max = fuse.getAirburstMeasureMax();
        if (dist <= min || dist >= max) {
            RVP_AirburstRangeStore.set(vehicle, weaponUnit, leafIndex, 0);
            RVP_Network.CHANNEL.sendToServer(C2SSetAirburstRange.of(vehicle.getId(), weaponUnit.getIndex(), leafIndex, 0));
            mc.player.displayClientMessage(Component.translatable("message.ywzj_rvp.airburst.invalid"), true);
            return;
        }

        RVP_AirburstRangeStore.set(vehicle, weaponUnit, leafIndex, dist);
        RVP_Network.CHANNEL.sendToServer(C2SSetAirburstRange.of(
                vehicle.getId(), weaponUnit.getIndex(), leafIndex, dist));
        float offset = fuse.getAirburstOffset();
        mc.player.displayClientMessage(
                Component.translatable("message.ywzj_rvp.airburst.set", dist, String.format("%.0f", offset)),
                true);
    }
}
