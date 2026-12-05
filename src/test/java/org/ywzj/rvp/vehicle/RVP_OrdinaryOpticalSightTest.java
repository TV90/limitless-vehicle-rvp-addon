package org.ywzj.rvp.vehicle;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.*;

/** L1 只隔离世界，验证普通站连续解角、单刻预算和画面轴请求；真实 Mixin 与世界 Tick 由 L2 覆盖。 */
class RVP_OrdinaryOpticalSightTest {
    @BeforeAll static void bootstrap() { initialize(); }

    @Test void alignedSightPastNadirKeepsItsMechanicalBranch() {
        var unit = fixture(100, 0);
        Vec3 direction = unit.worldVec();
        // 调用生产稳定器转发，100/0 不能折回 80/180 再撞到偏航止挡。
        assertFalse(RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, direction, direction));
        assertEquals(100, unit.getXRot(), 0.02);
        assertEquals(0, unit.getYRot(), 0.02);
        assertEquals(100, unit.getXAimRot(), 0.02);
    }

    @Test void distantCanonicalRequestCrossesNadirOnTheAllowedPitchBranch() {
        var unit = fixture(80, 0);
        Vec3 before = unit.worldVec();
        // 本体 aim 把后下方写为 70/180；普通站仍应沿 80→110 的俯仰长支追赶。
        unit.setXAimRot(70); unit.setYAimRot(180);
        Vec3 request = unit.worldVec(70, 180);
        // 模拟既有转发点之前本体已沿规范角走了一次，生产入口须从 xRotO/yRotO 重算。
        unit.setXRot(73); unit.setYRot(7);
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, request, before);
        assertEquals(87, unit.getXRot(), 0.02);
        assertEquals(0, unit.getYRot(), 0.02);
        assertEquals(110, unit.getXAimRot(), 0.02);
    }

    @Test void bodyCompensationAndTrackingShareOneAxisBudget() {
        var unit = fixture(100, 0);
        Vec3 fixedWorld = unit.worldVec();
        unit.base = new Quaternionf(RVP_OpticalSightMath.rotation(20, 20, 15));
        // 调用生产推进，不能在本体追赶之后另加一份稳定器转速。
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, fixedWorld, fixedWorld);
        assertTrue(Math.abs(unit.getXRot() - 100) <= 7.0001);
        assertTrue(Math.abs(unit.getYRot()) <= 7.0001);
        assertTrue(Math.abs(unit.getXRot() - 100) + Math.abs(unit.getYRot()) > 0.1);
    }

    @Test void finiteYawTakesTheLegalLongRouteAndKeepsBothStops() {
        var unit = fixture(0, -119);
        Vec3 before = unit.worldVec();
        unit.setYAimRot(119);
        // 调用普通转发，-119→119 必须穿过区间内部，不能跨 ±180 后卡在止挡。
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, unit.worldVec(0, 119), before);
        assertEquals(-112, unit.getYRot(), 0.02);
        assertEquals(119, unit.getYAimRot(), 0.02);
        unit.yRotO = 119; unit.setYRot(119); unit.setYAimRot(160);
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, unit.worldVec(0, 160), Vec3.ZERO);
        assertEquals(120, unit.getYRot(), 0.02);
        assertEquals(-120, unit.yRotMin);
        assertEquals(120, unit.yRotMax);
    }

    @Test void damagedStationDoesNotMoveAndDisabledStabilizerDoesNotCompensateBody() {
        var unit = fixture(100, 0);
        unit.destroyed = true;
        unit.setXAimRot(110);
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, unit.worldVec(110, 0), unit.worldVec());
        assertEquals(100, unit.getXRot());
        unit.destroyed = false; unit.stabilized = false;
        unit.setXAimRot(100);
        Vec3 fixedWorld = unit.worldVec();
        unit.base = new Quaternionf(RVP_OpticalSightMath.rotation(15, 0, 0));
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, fixedWorld, fixedWorld);
        assertEquals(100, unit.getXRot(), 0.02);
    }

    @Test void ordinaryStationsWithinNinetyDegreesKeepTheBasePath() {
        var unit = fixture(20, 0);
        unit.xRotMax = 90;
        assertFalse(RVP_OrdinaryOpticalSight.supports(unit));
        assertTrue(RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, unit.worldVec(), unit.worldVec()));
        assertFalse(RVP_OrdinaryOpticalSight.supports(environment(RVP_OpticalWeaponUnit.class)));
        assertEquals(20, unit.getXRot());
    }

    @Test void sameBaseStabilizerKeepsSubTableRequestsOnBothSidesOfNadir() {
        for (float pitch : new float[]{89.999F, 90, 90.001F, 90.01F}) {
            var unit = fixture(pitch, 0);
            Vec3 cached = unit.worldVec();
            // 调用真实稳定器转发；本体缓存已经查表，也不能把精确目标吸回九十度。
            RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, cached, cached);
            assertEquals(pitch, unit.getXRot(), 0.00002);
            assertEquals(pitch, unit.getXAimRot(), 0.00002);
        }
    }

    @Test void subTableMouseStepsAccumulateWithoutAWorldTick() {
        var unit = fixture(89.99F, 0);
        var view = RVP_OpticalSightMath.rotation(89.99, 0, 0);
        float previous = unit.getXAimRot();
        for (int input = 0; input < 16; input++) {
            Vec2 next = RVP_OrdinaryOpticalSight.turn(unit, view, 0, 0.02);
            assertTrue(next.x > previous + 0.001, "小输入被查表舍掉");
            unit.setXAimRot(next.x); unit.setYAimRot(next.y);
            previous = next.x;
        }
        assertEquals(90.011, unit.getXAimRot(), 0.0001);
    }

    @Test void horizontalInputKeepsItsScreenDirectionOnBothSidesOfNadir() {
        for (float pitch : new float[]{80, 100}) {
            var unit = fixture(pitch, 0);
            var view = RVP_OpticalSightMath.rotation(pitch, 0, 0);
            // 调用生产鼠标换算，正横移在两侧都应落在相同的画面半边。
            Vec2 target = RVP_OrdinaryOpticalSight.turn(unit, view, 2, 0);
            Vec3 next = unit.worldVec(target.x, target.y);
            Vector3d screen = new Quaterniond(view).conjugate().transform(new Vector3d(next.x, next.y, next.z));
            assertTrue(screen.x < -0.0001, "俯仰=" + pitch + " 横移反向：" + screen.x);
            assertEquals(pitch, unit.getXRot());
            assertEquals(0, unit.getYRot());
        }
    }

    @Test void inputAccumulatesWhileTheMechanismIsStillCatchingUp() {
        var unit = fixture(100, 0);
        var view = RVP_OpticalSightMath.rotation(100, 0, 0);
        Vec2 first = RVP_OrdinaryOpticalSight.turn(unit, view, 4, 0);
        unit.setXAimRot(first.x); unit.setYAimRot(first.y);
        Vec2 second = RVP_OrdinaryOpticalSight.turn(unit, view, 4, 0);
        assertTrue(Math.abs(second.y) > Math.abs(first.y) + 0.5);
        assertEquals(100, unit.getXRot());
        assertEquals(0, unit.getYRot());
    }

    @Test void inputUsesTheTiltedViewAndBarrelOffsetsWithoutChangingLimits() {
        var unit = fixture(100, 10);
        unit.base = new Quaternionf(RVP_OpticalSightMath.rotation(12, 35, 30));
        unit.xBarrelSelfRot = 2; unit.yBarrelSelfRot = -5;
        var view = new Quaterniond(unit.base).rotateY(Math.toRadians(-5)).rotateX(Math.toRadians(102));
        Vec2 target = RVP_OrdinaryOpticalSight.turn(unit, view, 3, 0);
        Vec3 next = unit.worldVec(target.x + 2, target.y - 5);
        Vector3d screen = new Quaterniond(view).conjugate().transform(new Vector3d(next.x, next.y, next.z));
        assertTrue(screen.x < -0.0001);
        assertTrue(target.x >= -10 && target.x <= 120 && target.y >= -120 && target.y <= 120);
    }

    /** 只构造外部环境，实际目标角、方向换算和机械字段沿用本体实现。 */
    private static OrdinaryStation fixture(float pitch, float yaw) {
        var unit = environment(OrdinaryStation.class);
        unit.base = new Quaternionf(); unit.owner = environment(Cow.class); unit.stabilized = true;
        unit.needPower = false;
        unit.xRotMin = -10; unit.xRotMax = 120; unit.yRotMin = -120; unit.yRotMax = 120;
        unit.setXRotSpeed(7); unit.setYRotSpeed(7);
        unit.xRotO = pitch; unit.yRotO = yaw;
        unit.setXRot(pitch); unit.setYRot(yaw); unit.setXAimRot(pitch); unit.setYAimRot(yaw);
        return unit;
    }

    private static class OrdinaryStation extends WeaponUnit {
        /** 隔离世界姿态，仍调用本体局部/世界方向换算。 */ private Quaternionf base;
        /** 稳定器需要的本地操作者。 */ private LivingEntity owner;
        /** 当前稳定器开关。 */ private boolean stabilized;
        /** 当前部件毁伤状态。 */ private boolean destroyed;
        private OrdinaryStation() { super(0, null, null); }
        @Override public Quaternionf baseRot() { return new Quaternionf(base); }
        @Override public LivingEntity getOwner() { return owner; }
        @Override public boolean withFocusLocker() { return true; }
        @Override public boolean withStabilizer() { return stabilized; }
        @Override public boolean isDestroyed() { return destroyed; }
    }
}
