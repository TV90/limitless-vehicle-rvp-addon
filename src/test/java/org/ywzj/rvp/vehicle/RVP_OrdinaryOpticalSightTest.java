package org.ywzj.rvp.vehicle;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RotatableUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;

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

    @Test void fixedWingStartsFromActualAnglesAndMatchesTheExistingLongRoute() throws Throwable {
        var aircraft = environment(FixedWingVehicle.class);
        write(Entity.class, aircraft, "level", environment(ClientLevel.class));
        var single = fixture(179, -179);
        var compatible = fixture(179, -179);
        for (var unit : new OrdinaryStation[]{single, compatible}) {
            unit.xRotMax = 180;
            unit.yRotMin = -179;
            unit.yRotMax = 179;
            unit.stabilized = false;
            unit.setXAimRot(-9);
            unit.setYAimRot(179);
        }
        write(PartUnit.class, single, "vehicle", aircraft);
        single.opticalSightType = WeaponUnitData.OpticalSightType.NONE;
        // 调用真实接管入口，无观瞄部件不得消费机械刻。
        assertFalse(RVP_OrdinaryOpticalSight.advanceAircraft(single, single.worldVec(), single.worldVec()));
        single.opticalSightType = WeaponUnitData.OpticalSightType.CRT;
        single.xRotO = -181; single.yRotO = 181;
        // 调用单写入口与兼容入口对照，有限轴必须从实际前态走长路，不能沿旧插值缓存跨止挡。
        assertTrue(RVP_OrdinaryOpticalSight.advanceAircraft(single, single.worldVec(), single.worldVec()));
        nativeMove(compatible);
        assertEquals(179, single.xRotO);
        assertEquals(-179, single.yRotO);
        assertEquals(172, single.getXRot());
        assertEquals(-172, single.getYRot());
        assertEquals(compatible.getXRot(), single.getXRot());
        assertEquals(compatible.getYRot(), single.getYRot());
    }

    @Test void reachableTargetTakesTheLegalBranchEvenWhenTheOtherBranchIsCloser() {
        var unit = fixture(100, 0);
        unit.setXAimRot(0); unit.setYAimRot(100);
        // 调用本体缓存写入，复现第三人称或焦点 aim 提交的合法规范角。
        unit.updateWorldAimVec();
        for (int tick = 0; tick < 20; tick++) {
            float beforePitch = unit.getXRot(), beforeYaw = unit.getYRot();
            // 调用生产转发并逐次保留本体缓存，不能只验证第一刻选出的目标。
            move(unit);
            assertEquals(0, unit.getXAimRot(), 0.0001);
            assertEquals(100, unit.getYAimRot(), 0.0001);
            assertTrue(Math.abs(unit.getXRot() - beforePitch) <= 7.0001);
            assertTrue(Math.abs(unit.getYRot() - beforeYaw) <= 7.0001);
        }
        assertEquals(0, unit.getXRot(), 0.0001);
        assertEquals(100, unit.getYRot(), 0.0001);
    }

    @Test void twoUnreachableBranchesKeepTheNearestStopAndOneTickBudget() {
        var unit = fixture(100, 0);
        unit.setXAimRot(30); unit.setYAimRot(180);
        // 30/180 超出偏航范围，等价 150/0 超出俯仰范围；仍应停在较近的 120/0。
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, unit.worldVec(30, 180), unit.worldVec());
        assertEquals(120, unit.getXAimRot(), 0.0001);
        assertEquals(0, unit.getYAimRot(), 0.0001);
        assertEquals(107, unit.getXRot(), 0.0001);
        assertEquals(0, unit.getYRot(), 0.0001);
    }

    @Test void barrelOffsetsKeepThePhysicalOpticalAxisAndDoNotDriftBackOnLaterTicks() {
        for (boolean stabilized : new boolean[]{false, true}) {
            for (float pitchOffset : new float[]{-2, 2}) {
                for (float yawOffset : new float[]{-5, 0, 5}) {
                    var unit = fixture(100, 0);
                    unit.xRotMin = unit.yRotMin = -180; unit.xRotMax = unit.yRotMax = 180;
                    unit.stabilized = stabilized;
                    unit.xBarrelSelfRot = pitchOffset; unit.yBarrelSelfRot = yawOffset;
                    var yawGroup = new VehicleCubeGroup(null, new Quaternionf(), Vec3.ZERO);
                    unit.xTurnGroup = new VehicleCubeGroup(yawGroup,
                            new Quaternionf().rotateY((float) Math.toRadians(-yawOffset))
                                    .rotateX((float) Math.toRadians(pitchOffset)), Vec3.ZERO);
                    write(PartUnit.class, unit, "structureGroup", yawGroup);
                    unit.setXAimRot(70 - pitchOffset); unit.setYAimRot(Mth.wrapDegrees(180 - yawOffset));
                    // 调用本体机械缓存，等价目标须为 110-pitchOffset / -yawOffset，不能变成 110+pitchOffset。
                    unit.updateWorldAimVec();
                    for (int tick = 0; tick < 20; tick++) {
                        move(unit);
                        assertEquals(110 - pitchOffset, unit.getXAimRot(), 0.0001);
                        assertEquals(-yawOffset, unit.getYAimRot(), 0.0001);
                    }
                    Vec3 expected = RVP_OrdinaryOpticalSight.worldDirection(unit, 70, 180);
                    Vec3 camera = RVP_OrdinaryOpticalSight.worldDirection(unit,
                            unit.getXRot() + pitchOffset, unit.getYRot() + yawOffset);
                    assertTrue(expected.distanceTo(camera) < 0.00001, "固定偏角换支后镜头光轴改变");
                    // 调用真实骨角更新，另核对两个轴的固定偏角下，模型光轴也和游戏镜头一致。
                    unit.updateRot();
                    Vec3 physical = RVP_OpticalSightMath.direction(new Quaterniond(unit.xTurnGroup.globalTransform().rotation()));
                    assertTrue(expected.distanceTo(physical) < 0.00001, "模型光轴与请求不符");
                }
            }
        }
    }

    @Test void stabilizedMechanicalCacheIsConvertedBeforeAddingBarrelOffsets() {
        for (boolean stabilized : new boolean[]{false, true}) {
            var unit = fixture(100, 0);
            unit.stabilized = stabilized; unit.xBarrelSelfRot = 2;
            Vec3 cached = unit.worldVec();
            // 机体俯仰 10° 后，开启稳定器应请求机械 90°；关闭时继续保持局部机械 100°。
            unit.base = new Quaternionf(RVP_OpticalSightMath.rotation(10, 0, 0));
            RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, cached, cached);
            assertEquals(stabilized ? 90 : 100, unit.getXAimRot(), 0.02);
            assertEquals(0, unit.getYAimRot(), 0.02);
        }
    }

    @Test void barrelOffsetsKeepBothFullRangeSeamsOnTheShortRoute() {
        for (int side : new int[]{-1, 1}) {
            var unit = fixture(side * 179.9F, side * 179.9F);
            unit.xRotMin = unit.yRotMin = -180; unit.xRotMax = unit.yRotMax = 180;
            unit.xBarrelSelfRot = side * 2; unit.yBarrelSelfRot = side * 5;
            unit.setXAimRot(-side * 179.9F); unit.setYAimRot(-side * 179.9F);
            // 调用本体请求缓存，再通过生产推进跨越两个轴的 ±180°接缝。
            unit.updateWorldAimVec();
            move(unit);
            assertEquals(-side * 179.9F, unit.getXRot(), 0.0001);
            assertEquals(-side * 179.9F, unit.getYRot(), 0.0001);
            assertTrue(Math.abs(unit.getXRot() - unit.xRotO) < 0.201);
            assertTrue(Math.abs(unit.getYRot() - unit.yRotO) < 0.201);
        }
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

    @Test void nativePitchTickRestoresTheLegalPreviousPeriodBeforeTakingTheLongRoute() throws Throwable {
        for (int side : new int[]{1, -1}) {
            for (float period : new float[]{0, -360, 360}) {
                for (float barrelOffset : new float[]{-2, 2}) {
                    float before = side * 179 + period;
                    var unit = fixture(before, 0);
                    unit.xSelfRot = side * 23;
                    unit.xRotMin = (side > 0 ? -10 : -180) + period + unit.xSelfRot;
                    unit.xRotMax = (side > 0 ? 180 : 10) + period + unit.xSelfRot;
                    unit.xBarrelSelfRot = barrelOffset; unit.yBarrelSelfRot = side * 5;
                    unit.setXAimRot(-side * 9 + period);
                    // 调用原生父类旋转后再进入生产辅助类，不能用手写前态遗漏本体对 O 的整圈改写。
                    nativeMove(unit);
                    assertEquals(before - side * 7, unit.getXRot(), 0.0001,
                            "有限俯仰跨止挡跳转：side=" + side + ", period=" + period + ", barrel=" + barrelOffset);
                    assertEquals(before, unit.xRotO, 0.0001, "插值前态未恢复到合法机械周期");
                    assertEquals(-side * 9 + period, unit.getXAimRot(), 0.0001);
                    assertEquals(0, unit.getYRot(), 0.0001);
                }
            }
        }
    }

    @Test void nativeYawTickRestoresBothFiniteStopsWithSelfAndBarrelOffsets() throws Throwable {
        for (int side : new int[]{1, -1}) {
            for (float period : new float[]{0, -360, 360}) {
                var unit = fixture(100, side * 179 + period);
                unit.ySelfRot = side * 37;
                unit.yRotMin = -179 + period + unit.ySelfRot;
                unit.yRotMax = 179 + period + unit.ySelfRot;
                unit.xBarrelSelfRot = side * 2; unit.yBarrelSelfRot = side * 5;
                unit.setYAimRot(-side * 179 + period);
                // 调用完整原生旋转前半链，有限偏航必须经过区间内部而不是跨越两个止挡。
                nativeMove(unit);
                assertEquals(side * 172 + period, unit.getYRot(), 0.0001);
                assertEquals(side * 179 + period, unit.yRotO, 0.0001);
                assertEquals(-side * 179 + period, unit.getYAimRot(), 0.0001);
                assertEquals(100, unit.getXRot(), 0.0001);
            }
        }
    }

    @Test void zeroAxisSpeedUndoesNativeWrapAndClampInsteadOfFreezingTheWrongActualAngle() throws Throwable {
        for (int side : new int[]{-1, 1}) {
            for (boolean zeroPitch : new boolean[]{false, true}) {
                float period = side * 360;
                var unit = fixture(side * 179 + period, side * 179 + period);
                unit.xRotMin = (side > 0 ? -10 : -180) + period;
                unit.xRotMax = (side > 0 ? 180 : 10) + period;
                unit.yRotMin = -179 + period; unit.yRotMax = 179 + period;
                unit.setXRotSpeed(zeroPitch ? 0 : 7); unit.setYRotSpeed(zeroPitch ? 7 : 0);
                unit.setXAimRot(-side * 9 + period); unit.setYAimRot(-side * 179 + period);
                // 原生即使转速为零也会 wrap/clamp 实际角；生产重算必须恢复静止轴，只推进另一轴。
                nativeMove(unit);
                assertEquals(side * (zeroPitch ? 179 : 172) + period, unit.getXRot(), 0.0001);
                assertEquals(side * (zeroPitch ? 172 : 179) + period, unit.getYRot(), 0.0001);
                assertEquals(side * 179 + period, unit.xRotO, 0.0001);
                assertEquals(side * 179 + period, unit.yRotO, 0.0001);
            }
        }
    }

    @Test void fastFiniteAxesKeepTheirLegalInterpolationOriginsEvenForStepsOverHalfATurn() throws Throwable {
        for (int side : new int[]{-1, 1}) {
            var unit = fixture(side * 179, side * 179);
            unit.xRotMin = side > 0 ? -10 : -180; unit.xRotMax = side > 0 ? 180 : 10;
            unit.yRotMin = -179; unit.yRotMax = 179;
            unit.setXRotSpeed(200); unit.setYRotSpeed(400);
            unit.setXAimRot(-side * 9); unit.setYAimRot(-side * 179);
            // 调用真实原生父链；大预算可一刻走完合法长路，但插值不得另取跨止挡的短路。
            nativeMove(unit);
            assertEquals(-side * 9, unit.getXRot(), 0.0001);
            assertEquals(-side * 179, unit.getYRot(), 0.0001);
            assertEquals(side * 179, unit.xRotO, 0.0001);
            assertEquals(side * 179, unit.yRotO, 0.0001);
        }
    }

    @Test void destroyedFiniteAxesRemainAtTheirLegalPreviousAnglesThroughTheNativeTick() throws Throwable {
        for (int side : new int[]{-1, 1}) {
            var unit = fixture(side * 179, side * 179);
            unit.xRotMin = side > 0 ? -10 : -180; unit.xRotMax = side > 0 ? 180 : 10;
            unit.yRotMin = -179; unit.yRotMax = 179;
            unit.destroyed = true;
            unit.setXAimRot(-side * 9); unit.setYAimRot(-side * 179);
            // 调用原生毁伤门及生产转发，不能因修复有限轴前态而重新推进损毁机构。
            nativeMove(unit);
            assertEquals(side * 179, unit.getXRot(), 0.0001);
            assertEquals(side * 179, unit.getYRot(), 0.0001);
            assertEquals(side * 179, unit.xRotO, 0.0001);
            assertEquals(side * 179, unit.yRotO, 0.0001);
        }
    }

    @Test void frozenUnlimitedAxesKeepTheirActualPeriodInsteadOfReusingTheLastTickSeamOrigin() throws Throwable {
        for (int side : new int[]{-1, 1}) {
            var unit = fixture(side * 179.9F, side * 179.9F);
            unit.xRotMin = unit.yRotMin = -180; unit.xRotMax = unit.yRotMax = 180;
            unit.destroyed = true;
            // 上一刻的接缝插值 O 可以在界外；原生本刻必须先以 actual 重置 O，再执行冻结门。
            unit.xRotO = unit.yRotO = -side * 180.1F;
            unit.setXAimRot(-side * 179.9F); unit.setYAimRot(-side * 179.9F);
            // 调用原生父链和生产转发，验证冻结写回不会把界外的旧插值原点当成本刻实际角。
            nativeMove(unit);
            assertEquals(side * 179.9F, unit.getXRot(), 0.0001);
            assertEquals(side * 179.9F, unit.getYRot(), 0.0001);
            assertEquals(side * 179.9F, unit.xRotO, 0.0001);
            assertEquals(side * 179.9F, unit.yRotO, 0.0001);
        }
    }

    @Test void nativeUnlimitedAxesKeepTheShortSeamRouteAndInterpolationPeriod() throws Throwable {
        for (int side : new int[]{-1, 1}) {
            var unit = fixture(side * 179.9F, side * 179.9F);
            unit.xRotMin = unit.yRotMin = -180; unit.xRotMax = unit.yRotMax = 180;
            unit.xBarrelSelfRot = side * 2; unit.yBarrelSelfRot = side * 5;
            unit.setXAimRot(-side * 179.9F); unit.setYAimRot(-side * 179.9F);
            // 调用原生父链，完整旋转轴仍须保留插值用的跨接缝周期，而非强制恢复有限区间。
            nativeMove(unit);
            assertEquals(-side * 179.9F, unit.getXRot(), 0.0001);
            assertEquals(-side * 179.9F, unit.getYRot(), 0.0001);
            assertEquals(-side * 180.1F, unit.xRotO, 0.0001);
            assertEquals(-side * 180.1F, unit.yRotO, 0.0001);
        }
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

    @Test void mouseAtPitchStopDoesNotJumpToTheDistantEquivalentBranch() {
        var unit = fixture(120, 0);
        unit.yRotMin = -180; unit.yRotMax = 180;
        // 调用普通鼠标入口，虽然另一分支在范围内，继续向下仍应停在当前俯仰止挡。
        Vec2 target = RVP_OrdinaryOpticalSight.turn(unit, RVP_OpticalSightMath.rotation(120, 0, 0), 0, 20);
        assertEquals(120, target.x, 0.0001);
        assertEquals(0, target.y, 0.0001);
    }

    /** 使用 invokespecial 精确执行 WeaponUnit 的原生父类旋转，再重放现有稳定器读取点。 */
    private static void nativeMove(OrdinaryStation unit) throws Throwable {
        // 调用本体请求缓存刷新与世界方向读取，固定生产辅助类收到的请求和上一刻视线。
        unit.updateWorldAimVec();
        Vec3 requested = (Vec3) read(WeaponUnit.class, unit, "worldAimVec");
        Vec3 before = unit.worldVec();
        // 调用原生 RotatableUnit.tickRot；反射 invoke 会虚派发到 WeaponUnit，不能用于此边界。
        MethodHandles.privateLookupIn(WeaponUnit.class, MethodHandles.lookup())
                .findSpecial(RotatableUnit.class, "tickRot", MethodType.methodType(void.class), WeaponUnit.class)
                .bindTo(unit).invokeWithArguments();
        // 调用生产转发，O 与 actual 均保留原生父链刚写入的值，不在测试中预先纠正。
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, requested, before);
    }

    /** 只重放普通解角边界的上一刻机械角与本体缓存；真实世界刻和 Mixin 由 L2 覆盖。 */
    private static void move(OrdinaryStation unit) {
        Vec3 before = unit.worldVec();
        unit.xRotO = unit.getXRot(); unit.yRotO = unit.getYRot();
        // 调用真实普通站转发，缓存从本体字段读取，捕捉换支后的下一刻回漂。
        RVP_OrdinaryOpticalSight.useBaseStabilizer(unit, (Vec3) read(WeaponUnit.class, unit, "worldAimVec"), before);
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
