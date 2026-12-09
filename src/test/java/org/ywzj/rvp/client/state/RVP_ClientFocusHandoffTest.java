package org.ywzj.rvp.client.state;

import java.lang.reflect.Method;
import net.minecraftforge.client.event.ViewportEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.vehicle.RVP_OpticalSightMath;
import org.ywzj.vehicle.client.handler.FirstPersonHandler;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.*;

/** 直接执行生产焦点解除回交，核对等价姿态与真实角差；不接管仍锁定时的独立相机。 */
class RVP_ClientFocusHandoffTest {
    /** 每例恢复客户端相机横滚，防止污染其他观瞄测试。 */ private float previousRoll;
    /** 本例所属的普通过极点站。 */ private WeaponUnit unit;

    @BeforeAll static void bootstrap() { initialize(); }
    @BeforeEach void prepare() {
        previousRoll = FirstPersonHandler.zRot;
        RVP_ClientFocusLock.clear();
        unit = environment(OrdinaryStation.class);
        unit.xRotMin = -10; unit.xRotMax = 120;
        write(RVP_ClientFocusLock.class, null, "station", unit);
    }
    @AfterEach void restore() {
        RVP_ClientFocusLock.clear();
        FirstPersonHandler.zRot = previousRoll;
    }

    @Test void equivalentPosesPastNadirDoNotCreateAnUnlockDetour() throws Exception {
        focus(100, 0, 0);
        var event = camera(80, 180, 180);
        // 调用真实解除回交，两组等价角之间不应产生任何额外转动。
        apply(event);
        assertPose(RVP_OpticalSightMath.rotation(100, 0, 0), event);
    }

    @Test void realUnlockDifferenceDecaysToTheActualPose() throws Exception {
        focus(100, 0, 0);
        var actual = RVP_OpticalSightMath.rotation(75, 25, 10);
        for (int i = 0; i < 9; i++) {
            var event = camera(75, 25, 10);
            // 调用同一生产回交，每帧从本体实际姿态开始，现有时间衰减应最终回到它。
            apply(event);
            if (i == 8) assertPose(actual, event);
        }
    }

    @Test void yawWrapStillReturnsAlongTheShortSide() throws Exception {
        focus(20, 179, 0);
        var event = camera(20, -179, 0);
        apply(event);
        assertTrue(Math.abs(RVP_FocusLockAim.wrapDegrees(event.getYaw() + 179)) < 2);
        assertEquals(20, event.getPitch(), 0.001);
    }

    /** 只提供前一帧显示值，焦点目标和独立观瞄输入不在本测试中改写。 */
    private void focus(float pitch, float yaw, float roll) {
        write(RVP_ClientFocusLock.class, null, "renderedFocus", true);
        write(RVP_ClientFocusLock.class, null, "renderedPitch", pitch);
        write(RVP_ClientFocusLock.class, null, "renderedYaw", yaw);
        write(RVP_ClientFocusLock.class, null, "renderedRoll", roll);
    }

    /** 调用既有私有入口，避免在测试中复制三轴差值和衰减算法。 */
    private void apply(ViewportEvent.ComputeCameraAngles event) throws Exception {
        write(RVP_ClientFocusLock.class, null, "lastCameraNanos", System.nanoTime() - 100_000_000L);
        Method method = RVP_ClientFocusLock.class.getDeclaredMethod("applyHandoff", ViewportEvent.ComputeCameraAngles.class, WeaponUnit.class);
        method.setAccessible(true);
        method.invoke(null, event, unit);
    }

    private static ViewportEvent.ComputeCameraAngles camera(float pitch, float yaw, float roll) {
        return new ViewportEvent.ComputeCameraAngles(null, null, 0, yaw, pitch, roll);
    }

    /** 比较完整三轴姿态，不能只看相同的前向而漏掉横滚绕路。 */
    private static void assertPose(org.joml.Quaterniondc expected, ViewportEvent.ComputeCameraAngles event) {
        var actual = RVP_OpticalSightMath.rotation(event.getPitch(), event.getYaw(), event.getRoll());
        for (var axis : new org.joml.Vector3d[]{new org.joml.Vector3d(1, 0, 0), new org.joml.Vector3d(0, 1, 0), new org.joml.Vector3d(0, 0, 1)}) {
            assertTrue(new org.joml.Quaterniond(expected).transform(new org.joml.Vector3d(axis))
                    .distance(actual.transform(new org.joml.Vector3d(axis))) < 0.0001);
        }
    }

    private static class OrdinaryStation extends WeaponUnit {
        private OrdinaryStation() { super(0, null, null); }
        @Override public boolean withFocusLocker() { return true; }
    }
}
