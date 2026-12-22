package org.ywzj.rvp.physics;

import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.api.event.VehicleMoveEvent;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.DamageSystem;

/** LV 对移动后的盒面采样。高速下降时，机体可能在相邻两次采样之间越过整层地面。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID)
public final class RVP_FixedWingGroundContact {
    private RVP_FixedWingGroundContact() {}

    @SubscribeEvent
    public static void afterMovement(VehicleMoveEvent event) {
        // 仅在服务端、本体已处理碰撞后仍快速下降时检查一次。常规滑行、着陆和悬挂车沿用 LV。
        if (!(event.getVehicle() instanceof FixedWingVehicle plane) || plane.level().isClientSide()
                || !plane.collision || plane.noPhysics || plane.isRemoved() || plane.hasSuspension()
                || plane.deltaMovementO.y > -1.0 || plane.getDeltaMovement().y >= -0.4) return;
        Vec3 start = plane.getPosition(0f);
        Vec3 end = plane.position();
        // 忽略传送和本体已大幅修正的位置，禁止为检查碰撞加载额外区块。
        if (end.y > start.y - 1.0 || start.add(plane.deltaMovementO).distanceToSqr(end) > 0.25
                || !plane.level().hasChunksAt(Mth.floor(Math.min(start.x, end.x)), Mth.floor(Math.min(start.z, end.z)),
                        Mth.floor(Math.max(start.x, end.x)), Mth.floor(Math.max(start.z, end.z)))) return;
        // 方块射线会向内试探线段的千分之一。留出边界余量，避免恰落在方块顶面时下一刻误判为从内部出发。
        double skin = Math.min(0.05, 0.01 + (start.y - end.y) * 0.002);
        var hit = plane.level().clip(new ClipContext(start.add(0, skin, 0), end.add(0, -0.01, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, plane));
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside() || hit.getDirection() != Direction.UP) return;

        Vec3 incoming = plane.getDeltaMovement();
        Vec3 slide = new Vec3(incoming.x, 0, incoming.z);
        // 调用本体位置修正以同步碰撞盒和乘员，只消除继续穿地的分量。
        plane.physicsEngine.applyPositionCorrection(hit.getLocation().add(0, 0.01, 0).subtract(end));
        plane.setDeltaMovement(slide);
        double lost = incoming.length() - slide.length();
        // 沿用 LV 的碰撞伤害门槛，避免已明显减速的同一次撞击重复结算。
        if (lost > 0.5 && plane.deltaMovementO.length() - incoming.length() <= 0.5 && !plane.isDestroyed()) {
            DamageSystem.impactHurt(lost, plane);
        }
    }
}
