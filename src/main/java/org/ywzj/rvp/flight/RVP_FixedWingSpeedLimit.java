package org.ywzj.rvp.flight;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.api.event.VehicleMoveEvent;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;

import java.util.Map;

/** 固定翼可选限速。仅在服务端的载具物理结算完成后处理。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_FixedWingSpeedLimit {
    /** 按载具资源名索引的速度上限，单位为格/刻，随载具数据整体重载。 */
    private static volatile Map<ResourceLocation, Double> limits = Map.of();

    private RVP_FixedWingSpeedLimit() {}

    /** 仪表按每秒 20 刻、每格 1 米显示三维合速度。 */
    public static double blocksPerTick(double kmh) {
        return Double.isFinite(kmh) && kmh > 0 ? kmh / 72.0 : 0;
    }

    /** 发布本次载具扫描结果，避免保留已移除的配置。 */
    public static void replace(Map<ResourceLocation, Double> next) {
        limits = Map.copyOf(next);
    }

    /** 仅超限时分配新向量，三个方向等比缩放，保留爬升与俯冲方向。 */
    static Vec3 limit(Vec3 velocity, double maxSpeed) {
        double squared = velocity.lengthSqr();
        if (squared <= maxSpeed * maxSpeed || !Double.isFinite(squared)) return velocity;
        return velocity.scale(maxSpeed / Math.sqrt(squared));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMove(VehicleMoveEvent event) {
        // 本体在物理结算后发送此事件。只处理显式配置了速度上限的固定翼载具。
        if (!(event.getVehicle() instanceof FixedWingVehicle plane)) return;
        var id = plane.getVehicleId();
        if (id == null) return;
        Double maxSpeed = limits.get(id);
        if (maxSpeed == null) return;

        // 读取本体本刻的实际速度，超速时同步更新实体速度和物理引擎的速度参考值。
        Vec3 velocity = plane.getDeltaMovement();
        Vec3 limited = limit(velocity, maxSpeed);
        if (limited != velocity) plane.physicsEngine.commitVelocity(limited);
    }
}
