package org.ywzj.rvp.client.laser;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.client.compat.RVP_WorldMotion;
import org.ywzj.rvp.weapon.data.RVP_LaserVisualData;
import org.ywzj.rvp.weapon.laser.RVP_LaserRaycast;
import org.ywzj.rvp.weapon.laser.RVP_LaserBeam;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/**
 * Client entry for {@link RVP_LaserBeam} using weapon visual config.
 */
public final class RVP_LaserBeamGeometry {

    private RVP_LaserBeamGeometry() {}

    public static RVP_LaserBeam compute(Level level, AbstractVehicle vehicle, @Nullable LivingEntity shooter,
                                       Vec3 muzzle, Vec3 lookDirection, float maxRange,
                                       RVP_LaserVisualData visual) {
        double renderStart = visual == null ? 0.0 : visual.getRenderStartDistance();
        RVP_LaserBeam beam = RVP_LaserRaycast.computeBeam(level, vehicle, shooter, muzzle, lookDirection, maxRange, renderStart);
        if (!beam.isDrawable()) return beam;
        // 仅截短可见光束；没有真实方块命中，不能在后方生成撞击特效。
        Vec3 point = RVP_WorldMotion.terrainHit(muzzle, beam.impactPoint());
        if (point == null || muzzle.distanceToSqr(point) >= muzzle.distanceToSqr(beam.impactPoint())) return beam;
        double length = Math.max(0, muzzle.distanceTo(point) - 0.05);
        Vec3 end = muzzle.add(beam.beamDirection().scale(length));
        Vec3 start = length > muzzle.distanceTo(beam.renderStart()) ? beam.renderStart() : end;
        return new RVP_LaserBeam(muzzle, start, end, point, true, null, null, false, null);
    }
}
