package org.ywzj.rvp.gametest;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaternionf;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.all.AllEntities;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitPojo;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.network.message.ClientVehicleAction;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

/** L2 在真实服务端实体刻中执行本体普通站与既有 Mixin，隔离载具平移和客户端输入设备。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_OrdinaryOpticalSightGameTests {
    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 30)
    public static void alignedOrdinarySightStaysPastNadir(GameTestHelper helper) {
        var vehicle = spawn(helper, 100, 0);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        helper.assertTrue(unit.getClass() == WeaponUnit.class, "测试必须运行本体普通武器站");
        helper.startSequence().thenIdle(6).thenExecute(() -> {
            helper.assertTrue(Math.abs(unit.getXRot() - 100) < 0.03, "过正下方后俯仰被折回");
            helper.assertTrue(Math.abs(unit.getYRot()) < 0.03, "稳定器把偏航跳到止挡");
            vehicle.discard();
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 40)
    public static void canonicalFocusRequestCrossesNadirWithinOneTickBudget(GameTestHelper helper) {
        var vehicle = spawn(helper, 80, 0);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        // 逐刻检查真实机械状态，不能只检查最终朝向而漏掉中间跳变。
        helper.onEachTick(() -> assertLimits(helper, unit));
        helper.startSequence().thenIdle(2)
                .thenExecute(() -> request(unit, 70, 180))
                .thenWaitUntil(() -> helper.assertTrue(Math.abs(unit.getXRot() - 110) < 0.03, "未沿连续俯仰分支到达后下方"))
                .thenExecute(() -> {
                    helper.assertTrue(Math.abs(unit.getYRot()) < 0.03, "焦点请求错误地翻转机械偏航");
                    vehicle.discard();
                }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 70)
    public static void reachableRequestUsesTheLegalBranchInsteadOfAnUnreachableCloserBranch(GameTestHelper helper) {
        var vehicle = spawn(helper, 100, 0);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        // 调用现有逐刻检查，切换到可达分支也不能越过止挡或额外消耗转速。
        helper.onEachTick(() -> assertLimits(helper, unit));
        helper.startSequence().thenIdle(2).thenExecute(() -> {
            helper.assertTrue(Math.abs(unit.getXRot() - 100) < 0.03 && Math.abs(unit.getYRot()) < 0.03,
                    "收到请求前必须保持 100/0 的过底机械姿态");
            // 调用真实角度消息；0/100 合法，不能改选越界的 180/-80 再钳成 120/-80。
            request(unit, 0, 100);
        }).thenIdle(40).thenExecute(() -> {
            helper.assertTrue(Math.abs(unit.getXRot()) < 0.03 && Math.abs(unit.getYRot() - 100) < 0.03,
                    "合法目标没有到达：" + unit.getXRot() + "/" + unit.getYRot());
            helper.assertTrue(unit.xRotMin == -10 && unit.xRotMax == 120 && unit.yRotMin == -120 && unit.yRotMax == 120
                    && unit.getXRotSpeed() == 7 && unit.getYRotSpeed() == 7, "运动改变了配置范围或转速");
            vehicle.discard();
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 70)
    public static void branchChangePreservesTheWorldOpticalAxisWithBarrelPitchOffset(GameTestHelper helper) {
        // 调用完整偏航夹具并关闭稳定器，让 68/180 与另一机械分支都合法，隔离固定偏角换算。
        var vehicle = spawn(helper, 100, 0, true, false);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        unit.xBarrelSelfRot = 2;
        helper.assertTrue(unit.withFocusLocker() && !unit.withStabilizer(), "本例必须开启焦点能力并关闭稳定器");
        helper.assertTrue(unit.xRotMin <= 68 && unit.xRotMax >= 112 && unit.yRotMin <= 0 && unit.yRotMax >= 180,
                "偏角换算前后的机械分支都必须合法");
        // 调用本体世界方向换算，预期光轴是机械请求 68/180 加上固定俯仰偏角 2 度。
        Vec3 expected = unit.worldVec(70, 180);
        helper.onEachTick(() -> assertLimits(helper, unit));
        helper.startSequence().thenIdle(2).thenExecute(() -> request(unit, 68, 180)).thenIdle(40).thenExecute(() -> {
            // 调用本体实际机械角及炮口偏角计算世界光轴，不能只比较两组机械角的等价方向。
            Vec3 actual = unit.worldVec(unit.getXRot() + unit.xBarrelSelfRot, unit.getYRot() + unit.yBarrelSelfRot);
            double error = Math.toDegrees(VectorUtil.angleBetween(actual, expected));
            helper.assertTrue(error < 0.03, "换分支后光轴偏离请求 " + error + " 度，机械角="
                    + unit.getXRot() + "/" + unit.getYRot());
            helper.assertTrue(unit.xBarrelSelfRot == 2 && unit.xRotMin == -10 && unit.xRotMax == 180
                    && unit.yRotMin == -180 && unit.yRotMax == 180 && unit.getXRotSpeed() == 7 && unit.getYRotSpeed() == 7,
                    "运动改变了固定偏角、配置范围或转速");
            vehicle.discard();
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 60)
    public static void finiteYawUsesTheAllowedLongRouteAndStopsAtTheConfiguredLimit(GameTestHelper helper) {
        var vehicle = spawn(helper, 0, -119);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        helper.onEachTick(() -> assertLimits(helper, unit));
        helper.startSequence().thenIdle(2)
                .thenExecute(() -> request(unit, 0, 119))
                .thenWaitUntil(() -> helper.assertTrue(unit.getYRot() > 118.9, "有限偏航跨止挡取近路后卡住"))
                .thenExecute(() -> request(unit, 0, 160)).thenIdle(4)
                .thenExecute(() -> {
                    helper.assertTrue(Math.abs(unit.getYRot() - 120) < 0.03, "偏航超过现有 120 度止挡");
                    helper.assertTrue(unit.yRotMin == -120 && unit.yRotMax == 120, "测试改变了机械范围");
                    vehicle.discard();
                }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 90)
    public static void nativeFinitePitchSeamsUseBothLegalLongRoutes(GameTestHelper helper) {
        // 调用真实实体刻场景，独立记录实际前态，不能用可能已被本体改写的 O 自证转速合规。
        finiteSeamScenario(helper, true);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 90)
    public static void nativeFiniteYawSeamsUseBothLegalLongRoutes(GameTestHelper helper) {
        // 调用同一服务端场景覆盖偏航两侧，保留严格小于 360 度的真实机械范围。
        finiteSeamScenario(helper, false);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 30)
    public static void zeroSpeedFiniteAxesUndoNativeWrapAndClampInOffsetPeriods(GameTestHelper helper) {
        var vehicles = new TestVehicle[4];
        var units = new WeaponUnit[4];
        for (int index = 0; index < units.length; index++) {
            int side = index < 2 ? -1 : 1;
            float period = side * 360;
            boolean zeroPitch = index % 2 == 0;
            // 调用真实普通站构造入口；有效区间移一整圈，以暴露零速度下仍发生的原生 wrap/clamp。
            vehicles[index] = spawn(helper, side * 179 + period, side * 179 + period, true, false);
            var unit = (WeaponUnit) vehicles[index].getPartUnits().get(0);
            units[index] = unit;
            unit.xSelfRot = side * 23; unit.ySelfRot = side * 37;
            unit.xRotMin = (side > 0 ? -10 : -180) + period + unit.xSelfRot;
            unit.xRotMax = (side > 0 ? 180 : 10) + period + unit.xSelfRot;
            unit.yRotMin = -179 + period + unit.ySelfRot; unit.yRotMax = 179 + period + unit.ySelfRot;
            unit.xBarrelSelfRot = side * 2; unit.yBarrelSelfRot = side * 5;
            unit.setXRotSpeed(zeroPitch ? 0 : 7); unit.setYRotSpeed(zeroPitch ? 7 : 0);
            // 调用独立前态预算检查，静止轴的实际值也必须完全不变。
            observeActualBudget(helper, unit);
        }
        helper.startSequence().thenIdle(2).thenExecute(() -> {
            for (int index = 0; index < units.length; index++) {
                int side = index < 2 ? -1 : 1;
                request(units[index], -side * 9 + side * 360, -side * 179 + side * 360);
            }
        }).thenIdle(1).thenExecute(() -> {
            for (int index = 0; index < units.length; index++) {
                int side = index < 2 ? -1 : 1;
                boolean zeroPitch = index % 2 == 0;
                helper.assertTrue(Math.abs(units[index].getXRot() - (side * (zeroPitch ? 179 : 172) + side * 360)) < 0.0002
                        && Math.abs(units[index].getYRot() - (side * (zeroPitch ? 172 : 179) + side * 360)) < 0.0002,
                        "零速度轴没有恢复真实前态，或另一轴未沿合法长路推进：" + index);
                vehicles[index].discard();
            }
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 30)
    public static void finiteSeamRequestsStayFrozenUntilPowerAndHealthRecover(GameTestHelper helper) {
        var vehicles = new TestVehicle[4];
        var units = new WeaponUnit[4];
        for (int index = 0; index < units.length; index++) {
            int side = index < 2 ? -1 : 1;
            vehicles[index] = spawn(helper, side * 179, side * 179, true);
            var unit = (WeaponUnit) vehicles[index].getPartUnits().get(0);
            units[index] = unit;
            unit.xRotMin = side > 0 ? -10 : -180; unit.xRotMax = side > 0 ? 180 : 10;
            unit.yRotMin = -179; unit.yRotMax = 179;
            unit.needPower = true;
            if (index % 2 == 0) vehicles[index].powered = false;
            else unit.setHealth(0);
            // 调用真实请求入口，停止条件须在本体父链及生产转发中同时生效。
            request(unit, -side * 9, -side * 179);
            observeActualBudget(helper, unit);
        }
        helper.startSequence().thenIdle(3).thenExecute(() -> {
            for (int index = 0; index < units.length; index++) {
                int side = index < 2 ? -1 : 1;
                helper.assertTrue(Math.abs(units[index].getXRot() - side * 179) < 0.0002
                        && Math.abs(units[index].getYRot() - side * 179) < 0.0002, "失去动力或毁伤时机构仍跨止挡运动");
                vehicles[index].powered = true;
                units[index].setHealth(100);
            }
        }).thenIdle(1).thenExecute(() -> {
            for (int index = 0; index < units.length; index++) {
                int side = index < 2 ? -1 : 1;
                helper.assertTrue(Math.abs(units[index].getXRot() - side * 172) < 0.0002
                        && Math.abs(units[index].getYRot() - side * 172) < 0.0002, "恢复后首刻没有从真实前态按 7 度推进");
                vehicles[index].discard();
            }
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 40)
    public static void lossOfPowerAndDestroyedPartStillFreezeActualMotion(GameTestHelper helper) {
        var vehicle = spawn(helper, 100, 0);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        helper.startSequence().thenIdle(2).thenExecute(() -> {
            vehicle.powered = false;
            request(unit, 110, 0);
        }).thenIdle(3).thenExecute(() -> {
            helper.assertTrue(Math.abs(unit.getXRot() - 100) < 0.03, "失去动力后机构仍主动转动");
            vehicle.powered = true;
        }).thenWaitUntil(() -> helper.assertTrue(Math.abs(unit.getXRot() - 110) < 0.03, "恢复动力后未继续请求"))
                .thenExecute(() -> {
                    unit.setHealth(0);
                    request(unit, 80, 0);
                }).thenIdle(3).thenExecute(() -> {
                    helper.assertTrue(Math.abs(unit.getXRot() - 110) < 0.03, "部件损毁后机构仍主动转动");
                    vehicle.discard();
                }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 70)
    public static void preciseRequestsImmediatelyAroundNadirSurviveServerTicks(GameTestHelper helper) {
        var vehicle = spawn(helper, 89.99F, 0);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        helper.onEachTick(() -> assertLimits(helper, unit));
        var sequence = helper.startSequence().thenIdle(2);
        for (float pitch : new float[]{89.999F, 90, 90.001F, 90.01F, 89.999F}) {
            sequence.thenExecute(() -> request(unit, pitch, 0)).thenIdle(3).thenExecute(() ->
                    helper.assertTrue(Math.abs(unit.getXRot() - pitch) < 0.0001, "极点附近精确请求被查表吸回：" + pitch + " -> " + unit.getXRot()));
        }
        sequence.thenExecute(vehicle::discard).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 130)
    public static void subTableRequestsAccumulateAcrossServerTicks(GameTestHelper helper) {
        var vehicle = spawn(helper, 89.99F, 0);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        helper.onEachTick(() -> assertLimits(helper, unit));
        var sequence = helper.startSequence().thenIdle(2);
        for (int input = 1; input <= 24; input++) {
            float pitch = 89.99F + input * 0.0013125F;
            // 通过本体角度消息逐次提交小于三角查表间隔的增量，不能只测最终大角请求。
            sequence.thenExecute(() -> request(unit, pitch, 0)).thenIdle(2).thenExecute(() ->
                    helper.assertTrue(Math.abs(unit.getXRot() - pitch) < 0.0001, "连续小请求丢失：" + pitch + " -> " + unit.getXRot()));
        }
        sequence.thenExecute(() -> {
            helper.assertTrue(unit.getXRot() > 90.02, "连续小请求没有越过正下方");
            vehicle.discard();
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 40)
    public static void tiltedBodyKeepsPreciseNadirRequestAndExistingLimits(GameTestHelper helper) {
        var vehicle = spawn(helper, 89.99F, 0);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        helper.onEachTick(() -> assertLimits(helper, unit));
        helper.startSequence().thenIdle(2).thenExecute(() -> {
            // 调用真实机体姿态写入与世界请求更新，武器站仍是本体普通类型。
            vehicle.setXRot(12); vehicle.setYRot(35); vehicle.setZRot(30);
            vehicle.xRotO = 12; vehicle.yRotO = 35; vehicle.zRotO = 30;
            request(unit, 90.001F, 15);
        }).thenIdle(6).thenExecute(() -> {
            helper.assertTrue(Math.abs(unit.getXRot() - 90.001F) < 0.0002 && Math.abs(unit.getYRot() - 15) < 0.0002,
                    "倾斜机体的精确请求被折角或查表覆盖");
            helper.assertTrue(unit.getXRotSpeed() == 7 && unit.getYRotSpeed() == 7, "测试改变了现有转速");
            vehicle.discard();
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 500)
    public static void fullYawLoopsWrapAndReturnToTheSameMechanicalPose(GameTestHelper helper) {
        var vehicle = spawn(helper, 80, 0, true);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        helper.onEachTick(() -> assertLimits(helper, unit));
        var sequence = helper.startSequence().thenIdle(2);
        for (int lap = 0; lap < 3; lap++) {
            for (int step = 1; step <= 72; step++) {
                float yaw = Mth.wrapDegrees(-step * 5F);
                // 通过本体角度消息逐刻转圈，覆盖 ±180°接缝及真实服务端运动。
                sequence.thenExecute(() -> request(unit, 80, yaw)).thenIdle(1);
            }
            sequence.thenExecute(() -> helper.assertTrue(Math.abs(unit.getXRot() - 80) < 0.0001
                    && Math.abs(unit.getYRot()) < 0.0001, "整圈后机构没有回到同一姿态"));
        }
        sequence.thenExecute(vehicle::discard).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 160)
    public static void fullRangeNadirAndYawSeamCloseWithoutChangingConfiguredLimits(GameTestHelper helper) {
        var vehicle = spawn(helper, 80, 170, true);
        var unit = (WeaponUnit) vehicle.getPartUnits().get(0);
        helper.onEachTick(() -> assertLimits(helper, unit));
        helper.startSequence().thenIdle(2).thenExecute(() -> request(unit, 90.001F, 179.9F))
                .thenWaitUntil(() -> helper.assertTrue(Math.abs(unit.getXRot() - 90.001F) < 0.0002
                        && Math.abs(unit.getYRot() - 179.9F) < 0.0002, "未沿当前机械分支到达接缝前方"))
                .thenExecute(() -> request(unit, 90.001F, -179.9F)).thenIdle(2)
                .thenExecute(() -> helper.assertTrue(Math.abs(unit.getXRot() - 90.001F) < 0.0002
                        && Math.abs(unit.getYRot() + 179.9F) < 0.0002, "过底且跨接缝时角度跳变"))
                .thenExecute(() -> request(unit, 100, -170))
                .thenWaitUntil(() -> helper.assertTrue(Math.abs(unit.getXRot() - 100) < 0.0002
                        && Math.abs(unit.getYRot() + 170) < 0.0002, "未到接缝另一侧的后下方"))
                .thenExecute(() -> request(unit, 80, -170))
                .thenWaitUntil(() -> helper.assertTrue(Math.abs(unit.getXRot() - 80) < 0.0002, "闭环后俯仰没有回正"))
                .thenExecute(() -> request(unit, 80, 170))
                .thenWaitUntil(() -> helper.assertTrue(Math.abs(unit.getYRot() - 170) < 0.0002, "闭环后偏航没有回正"))
                .thenExecute(() -> {
                    helper.assertTrue(unit.xRotMax == 180 && unit.yRotMin == -180 && unit.yRotMax == 180
                            && unit.getXRotSpeed() == 7 && unit.getYRotSpeed() == 7, "运动改变了配置范围或转速");
                    vehicle.discard();
                }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 40)
    public static void fixedWingSightAdvancesBeforeNativeParentAndRefreshesWorldAndBones(GameTestHelper helper) {
        // 调用固定翼夹具和独立预算检查；不直接调用 RVP 运动辅助类。
        var unit = spawnAircraftSight(helper, WeaponUnitData.OpticalSightType.CRT);
        observeActualBudget(helper, unit);
        // 调用本体世界方向换算，保存越过正下方后的请求光轴。
        Vec3 expectedWorld = unit.worldVec(70, 180);
        var bone = unit.getStructureGroup();
        var forward = new Vec3(0, 0, 1);
        helper.startSequence().thenIdle(2).thenExecute(() -> {
            // 调用真实角度消息；本体父类会先向 70 度退到 73 度，连续解应从 80 度出发前进到 87 度。
            request(unit, 70, 180);
            unit.observeNextTick = true;
            unit.rotationUpdates = 0;
        }).thenIdle(1).thenExecute(() -> {
            helper.assertTrue(Math.abs(unit.observedPitch - 80) < 0.0002 && Math.abs(unit.observedYaw) < 0.0002,
                    "稳定器判定前本体父类已改写实际角：" + unit.observedPitch + "/" + unit.observedYaw);
            helper.assertTrue(Math.abs(unit.getXRot() - 87) < 0.0002 && Math.abs(unit.getYRot()) < 0.0002,
                    "固定翼首刻未沿连续俯仰分支推进 7 度");
            // 调用本体方向换算比对测试骨；夹具的基座未转动，因此局部骨方向等于世界方向。
            helper.assertTrue(unit.rotationUpdates == 1
                            && new Vec3(bone.rotationO.transform(forward.toVector3f())).distanceTo(unit.worldVec(80, 0)) < 0.0002
                            && new Vec3(bone.rotation.transform(forward.toVector3f())).distanceTo(unit.worldVec(87, 0)) < 0.0002,
                    "固定翼角度提交后没有由外层恰好刷新一次骨骼及其插值前态");
        }).thenWaitUntil(() -> {
            // 本体角度消息先经过三角查表；用独立保存的原始世界请求验证实际视线，而不是钳到理论整数 110°。
            helper.assertTrue(unit.getXRot() > 90 && unit.worldVec().distanceTo(expectedWorld) < 0.00005
                            && Math.abs(unit.getXRot() - unit.getXAimRot()) < 0.0002,
                    "固定翼未到达请求光轴，实际俯仰=" + unit.getXRot() + " 目标俯仰=" + unit.getXAimRot());
        }).thenExecute(() -> {
            // 调用本体姿态入口只转机身，不重发请求；补偿需要上一刻实际方向缓存已经跟到当前光轴。
            unit.getVehicle().setYRot(6);
        }).thenIdle(1).thenExecute(() -> {
            // 调用本体实际世界方向，不能只用目标角判断稳定器是否保轴。
            helper.assertTrue(Math.abs(unit.getYRot() + 6) < 0.03 && unit.worldVec().distanceTo(expectedWorld) < 0.0005,
                    "机身转动后未按上一刻世界方向补偿");
            unit.getVehicle().discard();
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 30)
    public static void fixedWingStationWithoutOpticalSightStillRunsNativeParent(GameTestHelper helper) {
        // 调用同一个固定翼过极点夹具，仅关闭光学类型；原有稳定器转发仍可看到本体父类步进。
        var unit = spawnAircraftSight(helper, WeaponUnitData.OpticalSightType.NONE);
        helper.startSequence().thenIdle(2).thenExecute(() -> {
            // 调用与光学站相同的角度消息，验证接管资格不会误纳入 NONE 站。
            request(unit, 70, 180);
            unit.observeNextTick = true;
        }).thenIdle(1).thenExecute(() -> {
            helper.assertTrue(Math.abs(unit.observedPitch - 73) < 0.0002,
                    "光学类型 NONE 的站没有先执行本体父类步进：" + unit.observedPitch);
            unit.getVehicle().discard();
        }).thenSucceed();
    }

    /** 在真实实体 Tick 中同时覆盖有限轴正负止挡，并等待合法长路完整到达。 */
    private static void finiteSeamScenario(GameTestHelper helper, boolean pitchAxis) {
        var vehicles = new TestVehicle[2];
        var units = new WeaponUnit[2];
        for (int index = 0; index < units.length; index++) {
            int side = index == 0 ? -1 : 1;
            // 调用普通站构造器，关闭稳定器只隔离世界保持，不绕过原生旋转和既有转发点。
            vehicles[index] = spawn(helper, pitchAxis ? side * 179 : 0, pitchAxis ? 0 : side * 179, true, false);
            var unit = (WeaponUnit) vehicles[index].getPartUnits().get(0);
            units[index] = unit;
            unit.xSelfRot = side * 23; unit.ySelfRot = side * 37;
            unit.xRotMin = (pitchAxis && side < 0 ? -180 : -10) + unit.xSelfRot;
            unit.xRotMax = (pitchAxis ? side > 0 ? 180 : 10 : 120) + unit.xSelfRot;
            unit.yRotMin = (pitchAxis ? -120 : -179) + unit.ySelfRot;
            unit.yRotMax = (pitchAxis ? 120 : 179) + unit.ySelfRot;
            unit.xBarrelSelfRot = side * 2; unit.yBarrelSelfRot = side * 5;
            observeActualBudget(helper, unit);
        }
        helper.startSequence().thenIdle(2).thenExecute(() -> {
            for (int index = 0; index < units.length; index++) {
                int side = index == 0 ? -1 : 1;
                // 调用正式角度消息，使父类先走跨接缝近路，辅助类随后必须还原真实前态。
                request(units[index], pitchAxis ? -side * 9 : 0, pitchAxis ? 0 : -side * 179);
            }
        }).thenIdle(1).thenExecute(() -> {
            for (int index = 0; index < units.length; index++) {
                int side = index == 0 ? -1 : 1;
                float actual = pitchAxis ? units[index].getXRot() : units[index].getYRot();
                float previous = pitchAxis ? units[index].xRotO : units[index].yRotO;
                helper.assertTrue(Math.abs(actual - side * 172) < 0.0002
                        && Math.abs(previous - side * 179) < 0.0002, "有限轴首刻未恢复前态并沿合法长路推进：" + previous + " -> " + actual);
            }
        }).thenIdle(60).thenExecute(() -> {
            for (int index = 0; index < units.length; index++) {
                int side = index == 0 ? -1 : 1;
                helper.assertTrue(Math.abs(units[index].getXRot() - (pitchAxis ? -side * 9 : 0)) < 0.0002
                        && Math.abs(units[index].getYRot() - (pitchAxis ? 0 : -side * 179)) < 0.0002, "有限轴合法长路没有完整到达请求");
                vehicles[index].discard();
            }
        }).thenSucceed();
    }

    /** 独立保存上一服务端刻的实际角，避免生产 O 被错误改写后预算断言也跟着失真。 */
    private static void observeActualBudget(GameTestHelper helper, WeaponUnit unit) {
        float[] previous = {unit.getXRot(), unit.getYRot()};
        helper.onEachTick(() -> {
            helper.assertTrue(Math.abs(unit.getXRot() - previous[0]) <= unit.getXRotSpeed() + 0.0002,
                    "真实俯仰单刻超预算：" + previous[0] + " -> " + unit.getXRot());
            helper.assertTrue(Math.abs(unit.getYRot() - previous[1]) <= unit.getYRotSpeed() + 0.0002,
                    "真实偏航单刻超预算：" + previous[1] + " -> " + unit.getYRot());
            helper.assertTrue(unit.getXRot() >= unit.xRotMin - unit.xSelfRot && unit.getXRot() <= unit.xRotMax - unit.xSelfRot
                    && unit.getYRot() >= unit.yRotMin - unit.ySelfRot && unit.getYRot() <= unit.yRotMax - unit.ySelfRot,
                    "真实实体刻机械角越过有限轴止挡");
            previous[0] = unit.getXRot(); previous[1] = unit.getYRot();
        });
    }

    /** 使用本体 POJO/构造器，机械参数与当前过极点普通站相同，不加载或修改结构模型。 */
    private static TestVehicle spawn(GameTestHelper helper, float pitch, float yaw) {
        // 调用普通有限站的原有默认场景，完整转圈场景单独选择 ±180°。
        return spawn(helper, pitch, yaw, false);
    }

    private static TestVehicle spawn(GameTestHelper helper, float pitch, float yaw, boolean fullYaw) {
        // 调用共用构造入口，既有场景继续开启本体稳定器。
        return spawn(helper, pitch, yaw, fullYaw, true);
    }

    private static TestVehicle spawn(GameTestHelper helper, float pitch, float yaw, boolean fullYaw, boolean withStabilizer) {
        var vehicle = new TestVehicle(helper.getLevel());
        // 调用共用放置和武器站配置，地面场景仍使用未经覆写的本体普通站。
        placeVehicle(helper, vehicle);
        var pojo = sightPojo(pitch, yaw, fullYaw, withStabilizer);
        var unit = new WeaponUnit(0, vehicle, new WeaponUnitData(pojo));
        // 调用共用入世入口，初始化操作者和世界请求。
        installSight(helper, vehicle, unit, pitch, yaw);
        return vehicle;
    }

    private static ObservedWeaponUnit spawnAircraftSight(GameTestHelper helper, WeaponUnitData.OpticalSightType type) {
        var aircraft = new TestAircraft(helper.getLevel());
        // 调用与地面站相同的放置和有限轴配置，只切换宿主及测试指定的光学类型。
        placeVehicle(helper, aircraft);
        var pojo = sightPojo(80, 0, false, true);
        pojo.opticalSightType = type;
        var unit = new ObservedWeaponUnit(aircraft, new WeaponUnitData(pojo));
        // 调用本体读档初始化上一刻世界方向；若推进后漏刷缓存，它会停在 80 度而不是零向量。
        unit.deserializeNBT(unit.serializeNBT());
        // 调用共用入世入口，让服务端执行实际的部件刻。
        installSight(helper, aircraft, unit, 80, 0);
        return unit;
    }

    private static void placeVehicle(GameTestHelper helper, AbstractVehicle vehicle) {
        // 调用本体载具及 OBB 接口，把碰撞中心放到场景中的实体位置。
        vehicle.setVehicleId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "ordinary_optical_test"));
        vehicle.setPos(helper.absoluteVec(new Vec3(1, 8, 1)));
        vehicle.getMainCubeOBB().obb().setCenter(vehicle.position().toVector3f());
    }

    private static WeaponUnitPojo sightPojo(float pitch, float yaw, boolean fullYaw, boolean withStabilizer) {
        var pojo = new WeaponUnitPojo();
        pojo.id = "sight"; pojo.maxHealth = 100;
        pojo.withFocusLocker = true; pojo.withStabilizer = withStabilizer;
        pojo.opticalSightType = WeaponUnitData.OpticalSightType.CRT;
        pojo.rotInfo.xRot = pitch; pojo.rotInfo.yRot = yaw;
        pojo.rotInfo.xRotMin = -10; pojo.rotInfo.xRotMax = fullYaw ? 180 : 120;
        pojo.rotInfo.yRotMin = fullYaw ? -180 : -120; pojo.rotInfo.yRotMax = fullYaw ? 180 : 120;
        pojo.rotInfo.xRotSpeed = 7; pojo.rotInfo.yRotSpeed = 7;
        return pojo;
    }

    private static void installSight(GameTestHelper helper, AbstractVehicle vehicle, WeaponUnit unit, float pitch, float yaw) {
        // 场景模拟已经转到此处的机构，首个实体刻之前两帧初态也必须一致。
        unit.xRotO = pitch; unit.yRotO = yaw;
        // 调用本体操作者与方向缓存入口，并将普通站挂到实体的部件刻链。
        unit.setOwner(new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "rvp_optical")));
        unit.updateWorldAimVec();
        vehicle.getPartUnits().add(unit);
        helper.assertTrue(helper.getLevel().addFreshEntity(vehicle), "普通观瞄测试载具未入世");
    }

    /** 通过本体正式角度消息处理更新世界请求缓存，不直接调用修复辅助类。 */
    private static void request(WeaponUnit unit, float pitch, float yaw) {
        var message = new ClientVehicleAction();
        message.partUnitIndex = unit.getIndex();
        message.xAimRot = pitch; message.yAimRot = yaw;
        unit.onClientMessageReceived(message, (FakePlayer) unit.getOwner());
    }

    private static void assertLimits(GameTestHelper helper, WeaponUnit unit) {
        helper.assertTrue(Math.abs(unit.getXRot() - unit.xRotO) <= 7.001, "俯仰单刻超过 7 度：" + unit.xRotO + " -> " + unit.getXRot());
        helper.assertTrue(Math.abs(unit.getYRot() - unit.yRotO) <= 7.001, "偏航单刻超过 7 度：" + unit.yRotO + " -> " + unit.getYRot());
        helper.assertTrue(unit.getXRot() >= unit.xRotMin - unit.xSelfRot && unit.getXRot() <= unit.xRotMax - unit.xSelfRot
                && unit.getYRot() >= unit.yRotMin - unit.ySelfRot && unit.getYRot() <= unit.yRotMax - unit.ySelfRot, "机械角超过配置限位");
    }

    /** 只隔离飞行物理与供电，固定翼的武器站仍由真实服务端的部件刻驱动。 */
    private static final class TestAircraft extends FixedWingVehicle {
        private TestAircraft(ServerLevel level) {
            // 调用本体固定翼构造器和默认碰撞体，不加载载具包。
            super(AllEntities.FIXED_WING_VEHICLE.get(), level);
            centerOffset = Vec3.ZERO;
            mainCubeOBB = VehicleCubeOBB.defaultCube();
            dataInitialized = true;
        }

        @Override public boolean hasPower() { return true; }

        @Override public void tick() {
            // 调用原版基础刻和本体部件刻，不手动推进武器站旋转。
            baseTick();
            tickParts();
        }
    }

    /** 只读取普通武器站的中间角和记录骨骼刷新，不覆写实际旋转路径。 */
    private static final class ObservedWeaponUnit extends WeaponUnit {
        /** 是否记录发出请求后的第一次稳定器判定。 */
        private boolean observeNextTick;
        /** 稳定器判定时的实际俯仰（度），NaN 表示未观测。 */
        private float observedPitch = Float.NaN;
        /** 稳定器判定时的实际偏航（度），NaN 表示未观测。 */
        private float observedYaw = Float.NaN;
        /** 从观测窗口开始累计的本体骨骼刷新次数。 */
        private int rotationUpdates;

        private ObservedWeaponUnit(TestAircraft aircraft, WeaponUnitData data) {
            // 调用本体普通站构造器；单个内存骨同时承担俯仰和偏航，不改动模型文件。
            super(0, aircraft, data);
            structureGroup = new VehicleCubeGroup(null, new Quaternionf(), Vec3.ZERO);
            xTurnGroup = structureGroup;
        }

        @Override public boolean withStabilizer() {
            if (observeNextTick) {
                // 调用本体实际角入口，区分父类步进后的读值与 HEAD 接管时的真实前态。
                observedPitch = getXRot();
                observedYaw = getYRot();
                observeNextTick = false;
            }
            // 调用本体原有稳定器判定，不改变开关或毁伤结果。
            return super.withStabilizer();
        }

        @Override public void updateRot() {
            // 调用本体骨骼更新，计数不代替实际的骨旋转。
            super.updateRot();
            rotationUpdates++;
        }
    }

    /** 只隔离底盘运动与动力来源，真实服务端仍逐刻调用全部本体部件生命周期。 */
    private static class TestVehicle extends WheeledVehicle {
        /** 测试中可控的动力状态，不替换武器站动力门。 */ private boolean powered = true;
        private TestVehicle(ServerLevel level) {
            super(AllEntities.WHEELED_VEHICLE.get(), level);
            centerOffset = Vec3.ZERO;
            mainCubeOBB = VehicleCubeOBB.defaultCube();
            dataInitialized = true;
        }
        @Override public boolean hasPower() { return powered; }
        @Override public void tick() {
            // 调用原版实体基础刻及本体部件刻，让 Mixin 在真实服务端运行。
            baseTick();
            tickParts();
        }
    }
}
