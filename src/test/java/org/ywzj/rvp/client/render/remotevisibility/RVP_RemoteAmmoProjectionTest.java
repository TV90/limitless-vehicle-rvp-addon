package org.ywzj.rvp.client.render.remotevisibility;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.client.renderer.culling.Frustum;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteAmmoVisualRenderer.AmmoRenderEntry;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 普通弹体模型与远粒子共用需求的纯计算回归，不启动客户端。 */
class RVP_RemoteAmmoProjectionTest {
    /** 没有虚拟弹或额外大 far 时，普通弹的实际三维显示位置仍须被覆盖。 */
    @Test
    void ordinaryHighAltitudeAmmoUsesActualDisplayDistance() {
        double distance = Math.hypot(4000, 1200);
        // 调用生产入口，旧的固定 4096 距离会遗漏此目标及包围余量。
        double demand = RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(distance, 0, 4096, false);
        var plan = RVP_RemoteVehicleProjection.plan(world(), List.of(
                new RVP_RemoteVehicleProjection.FarPlaneDemand(demand, 32))).orElseThrow();
        assertEquals(distance + 32 + RVP_RemoteVehicleProjection.SAFETY_MARGIN, plan.requiredFarPlane(), .001);
        assertTrue(plan.offscreenFarPlane() >= distance + 32 + RVP_RemoteVehicleProjection.SAFETY_MARGIN);
    }

    /** 模型退出后仍保留旧烟所需距离，消散结束才允许缩回当前显示需求。 */
    @Test
    void retainedTrailsKeepTheirFarPlaneUntilTheyExpire() {
        // 调用实际保持规则，普通来源和虚拟来源都不能缩短仍在消散的尾迹。
        assertEquals(6000, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(0, 0, 6000, true));
        assertEquals(0, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(0, 0, 6000, false));
        assertEquals(8192, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(4200, 2000, 0, false));
        assertEquals(9000, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(4200, 9000, 0, false));
        assertEquals(12000, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(4200, 2000, 12000, false));
    }

    /** 已加载接管和已授权克隆都读取实际提交位置，不能回退到快照原点或水平距离。 */
    @Test
    void loadedAndCloneDemandsShareTheFrozenRenderPositions() {
        Vec3 camera = new Vec3(20, 80, -40);
        Vec3 displayed = camera.add(4000, 1200, 0);
        Matrix4f view = new Matrix4f().lookAt(0, 0, 0, 4000, 1200, 0, 0, 1, 0);
        for (boolean loaded : List.of(true, false)) {
            // 调用生产冻结条目和需求生成入口；此测试只需位置，不创建或运行游戏实体。
            var entries = List.of(new AmmoRenderEntry(null, displayed, loaded));
            double distance = RVP_RemoteAmmoVisualRenderer.ordinaryProjectionDistance(camera, entries);
            var demands = RVP_RemoteAmmoVisualRenderer.ordinaryProjectionDemands(camera, view, entries);
            assertEquals(Math.hypot(4000, 1200), distance, .000001);
            assertEquals(distance, demands.get(0).cameraDistance(), .000001);
            assertEquals(distance - 32, demands.get(0).minimumViewDepth(), .001);
            var model = RVP_RemoteVehicleProjection.plan(world(), demands).orElseThrow();
            var particles = RVP_RemoteVehicleProjection.planDistantParticles(world(), demands).orElseThrow();
            assertEquals(model.requiredFarPlane(), particles.requiredFarPlane(), .001);
            assertTrue(model.offscreenFarPlane() >= distance + 48);
            assertTrue(particles.offscreenFarPlane() >= distance + 48);
            Frustum finalModelFrustum = new Frustum(view, model.offscreenProjection());
            finalModelFrustum.prepare(camera.x, camera.y, camera.z);
            assertTrue(finalModelFrustum.isVisible(AABB.ofSize(displayed, 4, 4, 4)));
        }
    }

    /** 无效距离不能污染投影保持；普通需求仍由生产规划器执行既有硬上限。 */
    @Test
    void invalidDistancesAndHardLimitStaySafe() {
        // 调用生产需求保持和投影入口，覆盖非有限输入及硬上限。
        assertEquals(0, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(Double.NaN, Double.NaN, Double.NaN, true));
        assertEquals(100, RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(100, Double.POSITIVE_INFINITY, 10, false));
        double distance = RVP_RemoteAmmoVisualRenderer.resolveProjectionDistance(100000, 0, 0, false);
        var plan = RVP_RemoteVehicleProjection.plan(world(), List.of(
                new RVP_RemoteVehicleProjection.FarPlaneDemand(distance, 32, distance - 32))).orElseThrow();
        assertEquals(RVP_RemoteVehicleProjection.MAX_FAR_PLANE, plan.requiredFarPlane());
    }

    /** 创建受控原生投影，不能借用其他模型阶段留下的大 far。 */
    private static Matrix4f world() {
        return new Matrix4f().perspective((float) Math.toRadians(70), 16F / 9F, .05F, 512);
    }
}
