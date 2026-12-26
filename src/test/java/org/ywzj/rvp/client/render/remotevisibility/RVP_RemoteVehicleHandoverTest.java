package org.ywzj.rvp.client.render.remotevisibility;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.client.shader.ThermalHandler;
import org.joml.Matrix4f;
import org.ywzj.rvp.client.compat.distanthorizons.RVP_DhVehicleFrameCoordinator;
import org.ywzj.rvp.client.compat.distanthorizons.RVP_DhVehicleFramePlan;
import org.ywzj.rvp.client.compat.distanthorizons.realvehicleprotect.RVP_DhTrackedVehicleFramePlan;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationLevel;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用同编号对象验证实体提交、代理保留和帧清理，无需图形上下文。 */
class RVP_RemoteVehicleHandoverTest {
    @Test
    void mainSubmissionClosesBeforeThermalReplay() throws ReflectiveOperationException {
        // 比较实际注册的两个监听器，Forge 按优先级枚举顺序调用，同级无法保证关闭时机。
        var world = RVP_RemoteVehicleVisualRenderer.class.getMethod("finishWorldEntities", RenderLevelStageEvent.class)
                .getAnnotation(SubscribeEvent.class);
        var thermal = ThermalHandler.class.getMethod("onRenderLevel", RenderLevelStageEvent.class)
                .getAnnotation(SubscribeEvent.class);
        assertTrue(world.priority().compareTo(thermal.priority()) < 0);
    }

    @Test
    void onlySuccessfulDhCompositeCancelsTheMatchingStandby() {
        // 使用无窗口实体构造真实车保护层，只验证帧协调器的交接，不执行 GPU 绘制。
        RVP_ProjectileSimulationBootstrap.initialize();
        var vehicle = RVP_ProjectileSimulationBootstrap.environment(FixedWingVehicle.class);
        var candidate = new RVP_DhTrackedVehicleFramePlan.Candidate(vehicle, null, null, null, null, 0, 0, 0);
        var tracked = new RVP_DhTrackedVehicleFramePlan(null, List.of(candidate), 1, null, null, new Matrix4f(), 0);
        var plan = RVP_DhVehicleFramePlan.of(null, tracked);
        try {
            // 保护层计划或失败回调均不能提前取消备用项。
            RVP_RemoteVehicleVisualRenderer.awaitNative(vehicle,
                    new RVP_RemoteVehicleVisualRenderer.Standby(null, null, null));
            RVP_DhVehicleFrameCoordinator.prepare(plan, null);
            RVP_DhVehicleFrameCoordinator.markDhCompositeFailure("test");
            assertTrue(RVP_RemoteVehicleVisualRenderer.awaitingNative(vehicle));
            // 只有当前帧成功写回时才撤销保护层已经显示的车辆。
            RVP_DhVehicleFrameCoordinator.markDhCompositeSuccess(plan);
            assertFalse(RVP_RemoteVehicleVisualRenderer.awaitingNative(vehicle));
        } finally {
            // 清理两个帧状态，避免影响后续用例。
            RVP_DhVehicleFrameCoordinator.clear();
            RVP_RemoteVehicleVisualRenderer.clearHandover();
        }
    }

    @Test
    void onlySubmissionOfTheMatchingObjectCancelsStandbyForThisFrame() {
        // 复用无窗口世界，仅需实体身份，不读取模型或纹理。
        RVP_ProjectileSimulationBootstrap.initialize();
        var level = RVP_ProjectileSimulationLevel.create(0, null);
        var vehicle = new Marker(EntityType.MARKER, level);
        var proxy = new Marker(EntityType.MARKER, level);
        proxy.setId(vehicle.getId());
        var context = new RVP_RemoteVehicleVisualRenderer.Standby(null, null, null);
        try {
            // 同编号代理不能冒充原生实体，未提交时仍在补画名单。
            RVP_RemoteVehicleVisualRenderer.awaitNative(vehicle, context);
            RVP_RemoteVehicleVisualRenderer.confirmNative(proxy);
            assertTrue(RVP_RemoteVehicleVisualRenderer.awaitingNative(vehicle));
            // 主体提交后立即撤销，下一帧仍能重新进入。
            RVP_RemoteVehicleVisualRenderer.confirmNative(vehicle);
            assertFalse(RVP_RemoteVehicleVisualRenderer.awaitingNative(vehicle));
            RVP_RemoteVehicleVisualRenderer.awaitNative(vehicle, context);
            assertTrue(RVP_RemoteVehicleVisualRenderer.awaitingNative(vehicle));
        } finally {
            // 帧结束清理未提交项，防止跨帧沿用。
            RVP_RemoteVehicleVisualRenderer.clearHandover();
        }
        assertFalse(RVP_RemoteVehicleVisualRenderer.awaitingNative(vehicle));
    }
}
