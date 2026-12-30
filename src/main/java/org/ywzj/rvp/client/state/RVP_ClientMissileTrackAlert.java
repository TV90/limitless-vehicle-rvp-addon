package org.ywzj.rvp.client.state;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.all.RVP_Sounds;
import org.ywzj.rvp.network.S2CMissileTrackAlert;
import org.ywzj.vehicle.audio.VehicleSound;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;

/** 只处理本车接收的跟踪告警。各枚导弹的方向仍由本体 RWR 独立维护。 */
public final class RVP_ClientMissileTrackAlert {
    /** 当前载具合并后的跟踪提示。 */
    private static RVP_ClientLockWarningState state;
    /** 红外、主动红外与电视导弹只维持一路相同的循环告警声。 */
    private static VehicleSound irTone;

    private RVP_ClientMissileTrackAlert() {}

    @Nullable
    public static RVP_ClientLockWarningState current(int vehicleId) {
        return state != null && state.vehicleId == vehicleId ? state : null;
    }

    public static void handle(int missileEntityId, int targetEntityId, byte guidanceType) {
        Minecraft mc = Minecraft.getInstance();
        LocalVehiclePlayer local = LocalVehiclePlayer.instance;
        if (mc.level == null || mc.player == null || local == null || local.vehicle == null) return;
        // TRACKING_ENTITY 还会把包发给附近的旁观者，只接受当前载具或本人的提示。
        Entity target = mc.level.getEntity(targetEntityId);
        if (target != local.vehicle && target != mc.player) return;
        int vehicleId = local.vehicle.getId();
        if (current(vehicleId) == null) {
            clear();
            state = new RVP_ClientLockWarningState(vehicleId);
        }
        long now = Util.getMillis();
        state.refresh(guidanceType, now);
        // 挂本车使 VehicleSound 在第三人称远镜头下也会钳制声源到相机附近。
        if (state.needsIrTone(now) && irTone == null) {
            irTone = new VehicleSound(RVP_Sounds.IR_ALERT.get(), 4f, 1f, 1f, true, 0, false, false, vehicleId);
            irTone.play();
        }
        if (guidanceType == S2CMissileTrackAlert.TYPE_LASER && state.startLaserTone(now)) {
            new VehicleSound(RVP_Sounds.LASER_ALERT.get(), 4f, 1f, 1f, false, 0, false, false, vehicleId).play();
        }
    }

    /** 即使隐藏 HUD，失去跟踪、换乘或下车后也必须停止告警。 */
    public static void tick() {
        if (state == null) return;
        LocalVehiclePlayer local = LocalVehiclePlayer.instance;
        if (local == null || local.vehicle == null || current(local.vehicle.getId()) == null) {
            clear();
        } else if (irTone != null && !state.needsIrTone(Util.getMillis())) {
            stopIrTone();
        }
    }

    public static void clear() {
        state = null;
        stopIrTone();
    }

    private static void stopIrTone() {
        if (irTone != null) {
            irTone.stop();
            irTone = null;
        }
    }
}
