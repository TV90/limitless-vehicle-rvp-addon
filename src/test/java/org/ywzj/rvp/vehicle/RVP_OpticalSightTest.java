package org.ywzj.rvp.vehicle;

import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Quaterniond;
import org.joml.Vector3f;
import org.joml.Vector3d;
import org.ywzj.rvp.client.state.RVP_FocusLockAim;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 回归普通吊舱共用的画面轴、连续解角和焦点视线数学。 */
class RVP_OpticalSightTest {
    @Test
    void verticalDirectionKeepsYawDespiteFloatingPointNoise() {
        for (float pitch : new float[]{-90.0F, 90.0F}) {
            for (float yaw : new float[]{-119.0F, -42.0F, 0.0F, 51.0F, 119.0F}) {
                for (double noise : new double[]{-1.0E-8D, 0.0D, 1.0E-8D}) {
                    // 调用生产解角，极点的浮点尾差不得把左右朝向随机翻转。
                    Vec2 angles = RVP_OpticalSightMath.localAngles(new Vec3(noise, pitch > 0 ? -1 : 1, -noise),
                            pitch, yaw, -120, 120, -120, 120);
                    assertEquals(pitch, angles.x, 1.0E-4F);
                    assertEquals(yaw, angles.y, 1.0E-4F);
                }
            }
        }
    }

    @Test
    void bothPitchBranchesRespectConfiguredMechanicalRange() {
        for (float pitch : new float[]{-115, -95, -89, 0, 89, 95, 115}) {
            for (float yaw : new float[]{-110, 0, 110}) {
                // 调用真实方向构造及生产解角，覆盖向上和向下跨极点，不依赖载具或武器 ID。
                Vec3 direction = new Vec3(rotation(pitch, yaw, 0).transform(new Vector3f(0, 0, 1)));
                Vec2 angles = RVP_OpticalSightMath.localAngles(direction, pitch, yaw,
                        -120, 120, -120, 120);
                assertEquals(pitch, angles.x, 1.0E-4F);
                assertEquals(yaw, angles.y, 1.0E-4F);
            }
        }
        // 等价的前向分支超出左右范围时，必须使用原配置允许的后下方俯仰分支。
        Vec2 reachable = RVP_OpticalSightMath.localAngles(
                new Vec3(rotation(120, 0, 0).transform(new Vector3f(0, 0, 1))), 60, 0, -40, 120, -120, 120);
        assertEquals(120.0F, reachable.x, 1.0E-4F);
        assertEquals(0.0F, reachable.y, 1.0E-4F);
    }

    @Test
    void cameraCrossesVerticalBothWaysWithoutHalfTurnOrInvalidAngles() {
        for (float yaw : new float[]{-179, -115, 0, 74, 179}) {
            for (float roll : new float[]{-45, 0, 38}) {
                RVP_OpticalSightMath.Angles previous = null;
                for (int step = 0; step <= 240; step++) {
                    float pitch = step <= 120 ? 60.0F + step * 0.5F : 120.0F - (step - 120) * 0.5F;
                    // 调用生产相机转换，逐帧穿过正下方并反向返回，包含精确九十度。
                    Quaternionf actual = rotation(pitch, yaw, roll);
                    RVP_OpticalSightMath.Angles angles = RVP_OpticalSightMath.cameraAngles(actual, previous);
                    assertPose(actual, rotation(angles.pitch(), angles.yaw(), angles.roll()));
                    if (previous != null) {
                        assertTrue(Math.abs(angles.pitch() - previous.pitch()) < 0.51F);
                        assertTrue(Math.abs(angles.yaw() - previous.yaw()) < 0.01F);
                        assertTrue(Math.abs(angles.roll() - previous.roll()) < 0.01F);
                    }
                    previous = angles;
                }
            }
        }
    }

    @Test
    void rolledAndTurningAircraftStillUsesCompleteInterpolatedPose() {
        for (float bodyPitch : new float[]{-35, 0, 25}) {
            for (float bodyRoll : new float[]{-70, 0, 60}) {
                RVP_OpticalSightMath.Angles previous = null;
                for (int step = 0; step <= 240; step++) {
                    // 调用完整姿态构造，飞机偏航/横滚与吊舱过正下方同时发生。
                    Quaternionf actual = rotation(bodyPitch, 170 + step * 0.1F, bodyRoll)
                            .mul(rotation(60 + step * 0.25F, 25, 0));
                    RVP_OpticalSightMath.Angles angles = RVP_OpticalSightMath.cameraAngles(actual, previous);
                    assertPose(actual, rotation(angles.pitch(), angles.yaw(), angles.roll()));
                    previous = angles;
                }
            }
        }
    }

    @Test
    void lockingBehindNadirAndFlyingOverGroundPointPreservesCompleteView() {
        // 调用生产相机转换，在一百一十度后下方锁点时保留原画面，不能立刻横滚半圈。
        Quaternionf initial = rotation(110, 15, 23);
        RVP_OpticalSightMath.Angles previous = RVP_OpticalSightMath.cameraAngles(initial,
                new RVP_OpticalSightMath.Angles(109, 15, 23));
        Vec3 initialDirection = new Vec3(initial.transform(new Vector3f(0, 0, 1)));
        RVP_OpticalSightMath.Angles locked = RVP_OpticalSightMath.pointCamera(initialDirection, previous);
        assertPose(initial, rotation(locked.pitch(), locked.yaw(), locked.roll()));

        for (float yaw : new float[]{-179, 0, 179, 240, 541}) {
            previous = new RVP_OpticalSightMath.Angles(60, yaw, 0);
            for (int step = 0; step <= 240; step++) {
                float pitch = 60.0F + step * 0.25F;
                // 调用真实世界方向到相机的转换，模拟飞过地面锁点，包含跨圈方位与正下方。
                Quaternionf expected = rotation(pitch, yaw, 0);
                Vec3 direction = new Vec3(expected.transform(new Vector3f(0, 0, 1)));
                RVP_OpticalSightMath.Angles next = RVP_OpticalSightMath.pointCamera(direction, previous);
                assertPose(expected, rotation(next.pitch(), next.yaw(), next.roll()));
                assertTrue(Math.abs(next.pitch() - previous.pitch()) < 0.26F);
                // 输入方向来自 float 姿态，极点附近会放大末位误差；仍须远小于可见跳转，更不能跳半圈。
                assertEquals(yaw, next.yaw(), 0.003F);
                assertTrue(Math.abs(next.yaw() - previous.yaw()) < 0.01F);
                assertEquals(0.0F, next.roll(), 1.0E-4F);
                previous = next;
            }
        }
    }

    @Test
    void screenRightAndDownKeepTheirMeaningAtAndBeyondBothPoles() {
        for (double pitch : new double[]{-110, -90, -89, 70, 89, 90, 91, 110}) {
            for (double yaw : new double[]{-175, 0, 99}) {
                for (double roll : new double[]{-170, -40, 0, 120}) {
                    // 调用生产画面轴输入，不能只检查相机静态姿态，必须核对鼠标的实际指向变化。
                    Quaterniond view = RVP_OpticalSightMath.rotation(pitch, yaw, roll);
                    Vec3 forward = RVP_OpticalSightMath.direction(view);
                    Vector3d rightAxis = view.transform(new Vector3d(-1, 0, 0));
                    Vector3d upAxis = view.transform(new Vector3d(0, 1, 0));
                    Vec3 right = new Vec3(rightAxis.x, rightAxis.y, rightAxis.z);
                    Vec3 up = new Vec3(upAxis.x, upAxis.y, upAxis.z);
                    Vec3 movedRight = RVP_OpticalSightMath.direction(RVP_OpticalSightMath.turnInView(view, forward, 0.2, 0));
                    Vec3 movedDown = RVP_OpticalSightMath.direction(RVP_OpticalSightMath.turnInView(view, forward, 0, 0.2));
                    assertTrue(movedRight.subtract(forward).dot(right) > 0.0034D);
                    assertEquals(0, movedRight.subtract(forward).dot(up), 1.0E-12D);
                    assertTrue(movedDown.subtract(forward).dot(up) < -0.0034D);
                    assertEquals(0, movedDown.subtract(forward).dot(right), 1.0E-12D);
                }
            }
        }
    }

    @Test
    void logDerivedFocusInputNoLongerSticksAtNinetyDegrees() {
        Vec3 origin = new Vec3(1300, 250, 100);
        // 使用日志卡点处的画面角与实际输入尺度；不是再次只验证一个静态的一百二十度姿态。
        Quaterniond view = RVP_OpticalSightMath.rotation(89.96, -130, 29.65);
        Vec3 start = RVP_OpticalSightMath.direction(view);
        RVP_FocusLockAim old = new RVP_FocusLockAim();
        RVP_FocusLockAim fixed = new RVP_FocusLockAim();
        old.acceptRay(origin, start, null);
        fixed.acceptRay(origin, start, null);
        double increment = 1.0000000894069698D * 0.33D;
        for (int input = 0; input < 12; input++) {
            old.turn(origin, 0, increment);
            // 调用正式输入及真实 MISS 接收，验证重新射线不会丢失完整画面姿态。
            fixed.turnInView(origin, view, 0, increment);
            fixed.acceptRay(origin, fixed.direction(origin), null);
        }
        assertTrue(old.direction(origin).distanceTo(new Vec3(0, -1, 0)) < 1.0E-8D,
                "旧世界角输入必须真实复现日志中的九十度卡点");
        Vec3 expected = RVP_OpticalSightMath.direction(new Quaterniond(view).rotateX(Math.toRadians(12 * increment)));
        assertEquals(0, fixed.direction(origin).distanceTo(expected), 1.0E-10D);
        assertTrue(fixed.direction(origin).distanceTo(new Vec3(0, -1, 0)) > 0.06D);
    }

    @Test
    void continuousFocusAccumulatesAtAllFrameRatesAndKeepsRealWorldPoint() {
        for (int frames : new int[]{30, 60, 144, 240}) {
            RVP_FocusLockAim aim = new RVP_FocusLockAim();
            Quaterniond view = RVP_OpticalSightMath.rotation(89, 37, -55);
            Vec3 initial = RVP_OpticalSightMath.direction(view);
            aim.acceptRay(Vec3.ZERO, initial, null);
            for (int frame = 0; frame < frames; frame++) {
                aim.turnInView(Vec3.ZERO, view, 0, 6.0D / frames);
                aim.acceptRay(Vec3.ZERO, aim.direction(Vec3.ZERO), null);
            }
            Vec3 expected = RVP_OpticalSightMath.direction(new Quaterniond(view).rotateX(Math.toRadians(6)));
            assertEquals(0, aim.direction(Vec3.ZERO).distanceTo(expected), 1.0E-10D);
            // 调用真实地面点接收，再移动观察点；新输入方式不能破坏原有世界点视差补偿。
            Vec3 ground = expected.scale(200);
            aim.acceptTarget(Vec3.ZERO, ground);
            Vec3 moved = new Vec3(4, 5, -3);
            Quaterniond followed = aim.viewRotation(moved, view);
            assertEquals(ground, aim.target());
            assertEquals(0, RVP_OpticalSightMath.direction(followed).distanceTo(ground.subtract(moved).normalize()), 1.0E-10D);
        }
    }

    @Test
    void mechanicalYawAtNadirDoesNotRollStabilizedImage() {
        Quaterniond view = RVP_OpticalSightMath.rotation(90, 0, 0);
        for (int yaw = -120; yaw <= 120; yaw++) {
            Quaterniond mechanical = RVP_OpticalSightMath.rotation(90, yaw, 0);
            // 调用正式画面随动：机械在竖直处转动偏航，视线未变就不应把画面也转动同样角度。
            view = RVP_OpticalSightMath.followDirection(view, RVP_OpticalSightMath.direction(mechanical));
            Vector3d right = view.transform(new Vector3d(-1, 0, 0));
            assertTrue(right.distance(new Vector3d(-1, 0, 0)) < 1.0E-10D);
        }
    }

    @Test
    void localAnglesPreserveCurrentBranchEvenIfAnotherBranchFitsTheLimits() {
        for (float side : new float[]{-1, 1}) {
            Vec3 direction = RVP_OpticalSightMath.direction(RVP_OpticalSightMath.rotation(1.02, side * 120.04, 0));
            // 调用正式解角：先保持连续机械路径，再由调用方钳制；不能先换成可达的远端等价角。
            Vec2 local = RVP_OpticalSightMath.localAngles(direction, 0.95F, side * 120,
                    -40, 179, -120, 120);
            assertEquals(1.02, local.x, 0.001);
            assertEquals(side * 120.04, local.y, 0.001);
        }
    }

    /** 以本体相同的 Y-X-Z 顺序构造姿态，参数均为度。 */
    private static Quaternionf rotation(float pitch, float yaw, float roll) {
        // 用双精度三角函数构造参考姿态，不能让 float 半角余弦的舍入误差掩盖解角问题。
        return new Quaternionf(new Quaterniond().rotateY(Math.toRadians(-yaw))
                .rotateX(Math.toRadians(pitch)).rotateZ(Math.toRadians(roll)));
    }

    /** 同时核对前、右、上三个方向，不能只验视线而漏掉画面翻滚。 */
    private static void assertPose(Quaternionf expected, Quaternionf actual) {
        for (Vector3f axis : new Vector3f[]{new Vector3f(1, 0, 0), new Vector3f(0, 1, 0), new Vector3f(0, 0, 1)}) {
            float error = expected.transform(new Vector3f(axis)).distance(actual.transform(new Vector3f(axis)));
            assertTrue(error < 2.0E-4F, () -> "axis=" + axis + ", error=" + error
                    + ", expected=" + expected + ", actual=" + actual);
        }
    }
}
