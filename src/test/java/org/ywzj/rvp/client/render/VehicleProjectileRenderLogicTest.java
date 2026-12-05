package org.ywzj.rvp.client.render;

import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VehicleProjectileRenderLogicTest {
    @Test
    void tracerPointsBackAlongFlightAcrossTheYawSeamAndAtSteepPitch() {
        // 接近偏航换符号的两个方向，以及近处向下射击的速度。
        List<Vec3> motions = List.of(new Vec3(5, -3, 5), new Vec3(-5, -3, 5),
                new Vec3(0.0004, -2, -8), new Vec3(-0.0004, -2, -8),
                new Vec3(0, -8, 0), new Vec3(0, 0, 8), new Vec3(0, 0, -8));
        for (Vec3 velocity : motions) {
            Vec3 back = velocity.normalize().scale(-1);
            Vector3f transformed = VehicleProjectileRenderLogic.tracerRotation(velocity, velocity.length())
                    .transform(new Vector3f(0, 0, 1));
            assertEquals(back.x, transformed.x, 0.00001, "X for " + velocity);
            assertEquals(back.y, transformed.y, 0.00001, "Y for " + velocity);
            assertEquals(back.z, transformed.z, 0.00001, "Z for " + velocity);
        }
    }

    @Test
    void eightPowerScopeKeepsTheNearEndOfTheEmbtTracerThin() {
        float width = 0.04f * 12.3825f / 7.62f;
        double nearestDepth = 4.0;
        double projectionScale = 8.0 / Math.tan(Math.toRadians(35.0));
        float limited = VehicleProjectileRenderLogic.limitScopeTracerWidth(width, nearestDepth, projectionScale);

        // 录像对应的 8 倍视场下，比较相同曳光在限宽前后的投影宽度比例。
        assertTrue(width * projectionScale / (2.0 * nearestDepth) > 0.09);
        assertEquals(0.01, limited * projectionScale / (2.0 * nearestDepth), 1.0e-8);
        assertEquals(width, VehicleProjectileRenderLogic.limitScopeTracerWidth(width, 265.0, projectionScale));
    }

    @Test
    void scopedTracerDoesNotDrawABoxAcrossTheCamera() {
        assertEquals(0.0f, VehicleProjectileRenderLogic.limitScopeTracerWidth(0.065f, -0.1, 8.0));
    }

    @Test
    void scopedTracerTailCannotStretchAcrossTheScreenAsTheTankClosesOnIt() {
        double aspect = 16.0 / 9.0;
        Vector4f head = new Vector4f(3, -4, 0, 14);
        Vector4f tail = new Vector4f(3, -4, 0, 3);

        double fraction = VehicleProjectileRenderLogic.limitScopeTracerTail(head, tail, aspect);
        double tailDepth = head.w + fraction * (tail.w - head.w);
        double projectedLength = Math.hypot(head.x * aspect, head.y) * (1.0 / tailDepth - 1.0 / head.w);

        assertTrue(fraction > 0.0 && fraction < 1.0);
        assertEquals(0.5, projectedLength, 1.0e-6);
        // 同一条曳光飞远后应使用原始长度。
        assertEquals(1.0, VehicleProjectileRenderLogic.limitScopeTracerTail(
                new Vector4f(3, -4, 0, 48), new Vector4f(3, -4, 0, 37), aspect));
    }

    @Test
    void scopedTracerClipsARearEndpointBehindTheCamera() {
        Vector4f head = new Vector4f(0, 0, 0, 3);
        Vector4f tail = new Vector4f(0, 0, 0, -2);

        double fraction = VehicleProjectileRenderLogic.limitScopeTracerTail(head, tail, 1.0);
        assertTrue(fraction > 0.0 && fraction < 1.0);
        assertEquals(0.05, head.w + fraction * (tail.w - head.w), 1.0e-6);
        assertEquals(0.0, VehicleProjectileRenderLogic.limitScopeTracerTail(tail, head, 1.0));
    }
}
