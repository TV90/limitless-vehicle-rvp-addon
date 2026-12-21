package org.ywzj.rvp.guidance;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.radar.RVP_AspectRcs;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 仅调整主动雷达导引头的距离，保留雷达站、反舰识别和红外的原判定。 */
public final class RVP_ArhRange {
    private RVP_ArhRange() {}

    static double scale(double factor) {
        return factor > 0 && factor < 1 ? Math.sqrt(factor) : factor;
    }

    public static double factor(Entity target, Vec3 observer) {
        if (target instanceof AbstractVehicle vehicle) {
            return scale(RVP_AspectRcs.detectionFactor(vehicle, observer));
        }
        if (target instanceof RVP_BaseBullet ammo) {
            return scale(ammo.getRadarSignatureTowards(observer));
        }
        return 1.0;
    }
}
