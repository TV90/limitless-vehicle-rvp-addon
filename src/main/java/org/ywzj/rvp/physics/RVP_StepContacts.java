package org.ywzj.rvp.physics;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.physics.CollisionQuery;
import org.ywzj.vehicle.vehicle.physics.PhysicsEngine;

import java.util.List;
import java.util.Map;

/** 保留台阶的悬挂和底盘支撑，避免同一台阶又产生水平撞墙冲量。 */
public final class RVP_StepContacts {
    private RVP_StepContacts() {}

    public static void filter(AbstractVehicle car, CollisionQuery query,
                              Map<Vec3, List<PhysicsEngine.WallContact>> walls) {
        // 尊重本体的限高和净空否决，只处理接地的轮式、履带式悬挂车。
        if (walls.isEmpty() || query.climbBlocked || !car.onGround()
                || !(car instanceof WheeledVehicle || car instanceof TrackedVehicle) || !car.hasSuspension()) return;
        walls.entrySet().removeIf(entry -> {
            Vec3 normal = entry.getKey();
            if (normal.y != 0) return false;
            Direction outside = Direction.getNearest(normal.x, 0, normal.z);
            // 同方向可能同时碰到低台阶和高墙，逐点筛选，保留其余撞击。
            entry.getValue().removeIf(hit -> isStep(car, outside, hit));
            return entry.getValue().isEmpty();
        });
    }

    private static boolean isStep(AbstractVehicle car, Direction outside, PhysicsEngine.WallContact hit) {
        // 车头两角也有左右侧采样点。只认位移射线命中的方块面，跳过本体推断的法线。
        if (hit.depth() <= 0) return false;
        var level = car.level();
        BlockPos pos = BlockPos.containing(hit.point());
        var state = level.getBlockState(pos);
        if (!state.isSolid() || level.getBlockState(pos.above()).isSolid()) return false;
        // 按本体整砖、半砖的高度口径，从受撞面外侧寻找来路地面。
        BlockPos approach = pos.relative(outside);
        if (!level.getBlockState(approach).isSolid()) approach = approach.below();
        var support = level.getBlockState(approach);
        if (!support.isSolid()) return false;
        // 只接受局部高差在单步能力内的上行台阶，悬空方块和高墙继续由本体处理。
        double rise = pos.getY() - approach.getY() + (PhysicsEngine.isHalfBlock(state) ? 0.5 : 1)
                - (PhysicsEngine.isHalfBlock(support) ? 0.5 : 1);
        return rise > 0 && rise <= car.maxUpStep();
    }
}
