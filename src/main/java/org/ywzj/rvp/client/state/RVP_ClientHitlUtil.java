package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.client.compat.RVP_WorldMotion;
import org.ywzj.vehicle.util.VectorUtil;

public final class RVP_ClientHitlUtil {

    private static final double NOSE_OFFSET = 0.35;

    private RVP_ClientHitlUtil() {}

    public static Vec3 lensPosition(Entity missile, float bodyYaw, float bodyPitch) {
        if (RVP_ClientHitlCamera.hasPose()) {
            return RVP_ClientHitlCamera.getSmoothedLensPosition();
        }
        if (missile == null) {
            return Vec3.ZERO;
        }
        Vec3 noseOffset = VectorUtil.rotToVec(bodyPitch, bodyYaw).normalize().scale(NOSE_OFFSET);
        return missile.position().add(noseOffset);
    }

    public static HitResult raycastFromMissileView(Minecraft mc, Entity missile, float yaw, float pitch, double range) {
        return raycastFromMissileView(mc, missile, yaw, pitch, range, true);
    }

    /** Aim point on terrain/entity, or a virtual point along the line of sight (sky). */
    @Nullable
    public static Vec3 resolveAimPoint(
            Minecraft mc, Entity missile, float aimYaw, float aimPitch, double range, boolean includeEntities) {
        HitResult hit = raycastFromBodyAim(mc, missile, aimYaw, aimPitch, range, includeEntities);
        if (hit != null) {
            // 仅补画面准星与测距。按键仍读取原生 HitResult，MISS 仍提交完整射线由服务端重算。
            Vec3 start = bodyAimOrigin(missile);
            Vec3 terrain = RVP_WorldMotion.terrainHit(start, hit.getLocation());
            if (terrain != null && start.distanceToSqr(terrain) < start.distanceToSqr(hit.getLocation())) {
                return terrain;
            }
            if (hit.getType() == HitResult.Type.ENTITY && hit instanceof EntityHitResult entityHit
                    && entityHit.getEntity() != null) {
                // [RVP] §46：HITL 瞄准点与制导目标点同源（最大 OBB 中心，非载具回退 AABB 中心）
                return org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(entityHit.getEntity());
            }
            if (hit.getType() == HitResult.Type.BLOCK) {
                return hit.getLocation();
            }
        }
        return aimPointAlongRay(missile, aimYaw, aimPitch, range);
    }

    private static Vec3 bodyAimOrigin(Entity missile) {
        float bodyYaw = RVP_ClientHitlCamera.getBodyYaw();
        float bodyPitch = RVP_ClientHitlCamera.getBodyPitch();
        Vec3 start = lensPosition(missile, bodyYaw, bodyPitch);
        if (start.lengthSqr() <= 1.0E-4) {
            start = missile.position().add(VectorUtil.rotToVec(bodyPitch, bodyYaw).normalize().scale(1.2));
        }
        return start;
    }

    public static Vec3 aimPointAlongRay(Entity missile, float aimYaw, float aimPitch, double range) {
        return bodyAimOrigin(missile).add(VectorUtil.rotToVec(aimPitch, aimYaw).normalize().scale(range));
    }

    /** Ray from body-fixed lens along aim direction (body + offset). */
    public static HitResult raycastFromBodyAim(
            Minecraft mc, Entity missile, float aimYaw, float aimPitch, double range, boolean includeEntities) {
        if (mc.level == null || missile == null) {
            return null;
        }
        Vec3 start = bodyAimOrigin(missile);
        Vec3 end = start.add(VectorUtil.rotToVec(aimPitch, aimYaw).normalize().scale(range));
        BlockHitResult blockHit = mc.level.clip(new ClipContext(
                start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, missile));
        if (!includeEntities) {
            return blockHit;
        }
        EntityHitResult entityHit = findEntityHit(mc, missile, start, end);
        if (entityHit != null && (blockHit.getType() == HitResult.Type.MISS
                || entityHit.getLocation().distanceToSqr(start) < blockHit.getLocation().distanceToSqr(start))) {
            return entityHit;
        }
        return blockHit;
    }

    /** HUD aim: block clip only (no per-particle entity scan). Designate mode passes {@code includeEntities=true}. */
    public static HitResult raycastFromMissileView(
            Minecraft mc, Entity missile, float yaw, float pitch, double range, boolean includeEntities) {
        if (RVP_ClientHitlState.isDesignateMode()) {
            return raycastFromBodyAim(mc, missile, yaw, pitch, range, includeEntities);
        }
        if (mc.level == null || missile == null) {
            return null;
        }
        Vec3 start = lensPosition(missile, yaw, pitch);
        if (start.lengthSqr() <= 1.0E-4) {
            start = missile.position().add(VectorUtil.rotToVec(pitch, yaw).normalize().scale(1.2));
        }
        Vec3 end = start.add(VectorUtil.rotToVec(pitch, yaw).normalize().scale(range));
        BlockHitResult blockHit = mc.level.clip(new ClipContext(
                start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, missile));
        if (!includeEntities) {
            return blockHit;
        }
        EntityHitResult entityHit = findEntityHit(mc, missile, start, end);
        if (entityHit != null && (blockHit.getType() == HitResult.Type.MISS
                || entityHit.getLocation().distanceToSqr(start) < blockHit.getLocation().distanceToSqr(start))) {
            return entityHit;
        }
        return blockHit;
    }

    private static EntityHitResult findEntityHit(Minecraft mc, Entity missile, Vec3 start, Vec3 end) {
        EntityHitResult closest = null;
        double closestDist = Double.MAX_VALUE;
        Entity owner = missile instanceof RVP_BaseBullet bullet ? bullet.getOwner() : null;
        var searchBox = new net.minecraft.world.phys.AABB(start, end).inflate(1.0);
        // 调用统一候选入口，让电视导弹也能选择远距显示代理；保留原可选取与所有者排除。
        for (Entity entity : RVP_ClientWeaponTargets.entities(mc.level)) {
            // 电视导弹的粗筛和精判都使用当前干扰层，普通目标保留实体包围盒。
            var bounds = entity instanceof org.ywzj.rvp.countermeasure.RVP_SmokeEntity smoke
                    ? smoke.getInterferenceBounds() : entity.getBoundingBox();
            if (entity == missile || owner != null && entity.is(owner)
                    || !bounds.intersects(searchBox)
                    || !(entity.isPickable() || org.ywzj.rvp.countermeasure.RVP_CountermeasureState.isOpticalObstruction(entity))) {
                continue;
            }
            if (entity instanceof org.ywzj.vehicle.entity.vehicle.AbstractVehicle vehicle) {
                // 调用真实受击 OBB，AABB 仅作候选粗筛，空洞不会选到载具实体中心。
                var boxes = org.ywzj.rvp.util.RVP_NamedVehicleObbs.collect(vehicle);
                if (!boxes.isEmpty()) {
                    var selected = org.ywzj.rvp.util.RVP_NamedVehicleObbs.raycast(boxes, start, end);
                    if (selected != null && selected.distanceSquared() < closestDist) {
                        closestDist = selected.distanceSquared();
                        closest = new RVP_HitlVehicleHitResult(vehicle, selected);
                    }
                    continue;
                }
            }
            boolean obstruction = org.ywzj.rvp.countermeasure.RVP_CountermeasureState.isOpticalObstruction(entity);
            var box = bounds.inflate(obstruction ? 0.0 : 0.3);
            var hit = box.contains(start) ? java.util.Optional.of(start) : box.clip(start, end);
            if (hit.isPresent()) {
                double dist = start.distanceToSqr(hit.get());
                if (dist < closestDist) {
                    closestDist = dist;
                    closest = new EntityHitResult(entity, hit.get());
                }
            }
        }
        return closest;
    }
}
