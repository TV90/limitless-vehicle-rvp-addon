package org.ywzj.rvp.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

/** 仅处理装填完成音。开火音由本体及原有视角音效处理器播放。 */
public final class RVP_ClientVehicleSound {
    private RVP_ClientVehicleSound() {}

    /** 复用本体 display 的换弹音，创建时就设置世界坐标，原版声音引擎按实际距离衰减。 */
    public static void playReload(AbstractVehicleWeapon<?> weapon) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || weapon.getVehicle().level() != mc.level || weapon.getVehicle().isRemoved()) return;
        // 查询该武器配置的换弹音，缺少绑定时保持静默。
        SoundEvent event = weapon.getReloadSound();
        if (event != null) mc.getSoundManager().play(new ReloadSound(event, weapon));
    }

    /** 一次性装填音随武器站移动，音量与坐标不依赖相机位置。 */
    private static final class ReloadSound extends AbstractTickableSoundInstance {
        /** 播放完成前用于取得当前武器站坐标。 */
        private final AbstractVehicleWeapon<?> weapon;

        private ReloadSound(SoundEvent event, AbstractVehicleWeapon<?> weapon) {
            super(event, SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
            this.weapon = weapon;
            this.attenuation = SoundInstance.Attenuation.LINEAR;
            updatePosition();
        }

        @Override
        public void tick() {
            var vehicle = weapon.getVehicle();
            if (vehicle.isRemoved() || vehicle.level() != Minecraft.getInstance().level) {
                stop();
                return;
            }
            updatePosition();
        }

        private void updatePosition() {
            // 查询本体武器站当前枢轴的世界坐标。
            Vec3 position = weapon.getWeaponUnit().worldPivotPosition();
            x = position.x;
            y = position.y;
            z = position.z;
        }
    }
}
