package org.ywzj.rvp.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.api.event.VehicleFireEvent;
import org.ywzj.vehicle.custom.weapon.data.VehicleCannonWeaponData;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;

/** 本车机枪的观瞄开火声居中处理。 */
final class RVP_ClientMachineGunFireSound {

    /** 机枪口径上限，单位毫米。RVP 的 MACHINEGUN 类型也包括 20 毫米及以上的火炮。 */
    private static final float CANNON_CALIBER_MM = 20.0F;

    /** 本体 VehicleSound 在乘车时使用的相机相对听距，单位格。 */
    private static final double RELATIVE_RIDER_DISTANCE = 8.0D;

    private RVP_ClientMachineGunFireSound() {}

    /** 只有本地操作者的载具镜头可使用居中音轨，原版 F5 第三人称仍走定位声。 */
    static boolean canCenterScopeShot(VehicleFireEvent.Post event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || event.getOperator() != player || player.getVehicle() != event.getVehicle()
                || mc.getCameraEntity() != player || !mc.options.getCameraType().isFirstPerson()) {
            return false;
        }
        // 调用武器解包入口，读取同轴代理或多弹种槽实际选中的武器。
        var weapon = RVP_WeaponResolveHelper.unwrap(event.getWeapon());
        if (weapon == null) {
            return false;
        }
        // 用真实口径识别机枪。RVP 缺省口径也可能出现在炮弹数据里，不能用来判定。
        var data = weapon.getData();
        if (data instanceof RVP_WeaponData rvp && rvp.getWeaponKind() == RVP_EnumWeaponKind.MACHINEGUN) {
            var effects = rvp.getEffectsData();
            boolean hasCaliber = rvp.hasRootCaliberOverride() || effects.hasCaliberOverride();
            return hasCaliber
                    && (!rvp.hasRootCaliberOverride() || isMachineGunCaliber(rvp.getCaliber()))
                    && (!effects.hasCaliberOverride() || isMachineGunCaliber(effects.getCaliber()));
        }
        // 调用本体炮类的数据 getter，兼容以本体炮类型配置的机枪。
        return data instanceof VehicleCannonWeaponData cannon && isMachineGunCaliber(cannon.getCaliber());
    }

    private static boolean isMachineGunCaliber(Float caliber) {
        return caliber != null && caliber > 0.0F && caliber < CANNON_CALIBER_MM;
    }

    /** 将座舱到声源的水平偏移转到正前方，保留听距及声源高度。 */
    static Vec3 centeredAtCockpit(Vec3 source, boolean cameraRelative) {
        var seat = LocalVehiclePlayer.instance.seat;
        // 调用本体座位的座舱坐标入口，座位初始化期间使用乘员眼部位置。
        Vec3 cockpit = seat != null && seat.partUnit != null ? seat.partUnit.worldOwnerViewPosition(1.0F)
                : Minecraft.getInstance().player.getEyePosition();
        Vec3 offset = source.subtract(cockpit);
        Vec3 centered = new Vec3(0.0D, offset.y, -offset.horizontalDistance());
        return cameraRelative ? centered.normalize().scale(RELATIVE_RIDER_DISTANCE) : centered;
    }

    /** 将声源放在听者正前方，沿用原样本、音量、音调和对应的可听半径。 */
    static SimpleSoundInstance centered(ResourceLocation id, float volume, float pitch, Vec3 position) {
        return new SimpleSoundInstance(id, SoundSource.PLAYERS, volume, pitch, SoundInstance.createUnseededRandom(),
                false, 0, SoundInstance.Attenuation.LINEAR, position.x, position.y, position.z, true);
    }
}
