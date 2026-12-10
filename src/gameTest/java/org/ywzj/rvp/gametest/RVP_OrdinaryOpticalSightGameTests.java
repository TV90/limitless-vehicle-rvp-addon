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
        // 使用独立双精度三角函数保存请求，不能再以本体查表误差作为实际光轴的预期。
        Vec3 expectedWorld = preciseDirection(70, 180);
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
            // 调用独立几何参考核对实际光轴，不因缓存已经量化就把该误差写进预期。
            helper.assertTrue(unit.getXRot() > 90 && preciseDirection(unit.getXRot(), unit.getYRot()).distanceTo(expectedWorld) < 0.000003
                            && Math.abs(unit.getXRot() - unit.getXAimRot()) < 0.0002,
                    "固定翼未到达请求光轴，实际俯仰=" + unit.getXRot() + " 目标俯仰=" + unit.getXAimRot());
        }).thenExecute(() -> {
            // 调用本体姿态入口只转机身，不重发请求；补偿需要上一刻实际方向缓存已经跟到当前光轴。
            unit.getVehicle().setYRot(6);
        }).thenIdle(1).thenExecute(() -> {
            // 纯机体偏航下叠加实际机械角，以双精度参考验证稳定器保轴，不能只看目标角。
            helper.assertTrue(Math.abs(unit.getYRot() + 6) < 0.03
                            && preciseDirection(unit.getXRot(), unit.getYRot() + unit.getVehicle().getYRot()).distanceTo(expectedWorld) < 0.000003,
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

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 90)
    public static void movingAircraftKeepsSubTableWorldRequestsAcrossNadir(GameTestHelper helper) {
        float[] pitches = {89.99131F, 89.99131F, 90.00231F, 90.00231F};
        var units = new ObservedWeaponUnit[pitches.length];
        var expected = new Vec3[pitches.length];
        for (int index = 0; index < units.length; index++) {
            // 调用真实固定翼夹具与独立预算检查，双轴范围与实测 J16D 相同。
            var unit = spawnAircraftSight(helper, WeaponUnitData.OpticalSightType.CRT);
            unit.xRotMin = unit.yRotMin = -180;
            unit.xRotMax = unit.yRotMax = 180;
            units[index] = unit;
            observeActualBudget(helper, unit);
            expected[index] = preciseDirection(pitches[index], 13.25);
        }
        var sequence = helper.startSequence().thenIdle(2).thenExecute(() -> {
            // 调用正式角度消息，在原基座下先提交精确请求，随后不再重发以暴露稳定器缓存精度。
            for (int index = 0; index < units.length; index++) request(units[index], pitches[index], 13.25F);
        }).thenIdle(4);
        for (int tick = 1; tick <= 20; tick++) {
            float bodyYaw = tick * 0.125F;
            sequence.thenExecute(() -> {
                for (int index = 0; index < units.length; index++) units[index].getVehicle().setYRot(index % 2 == 0 ? bodyYaw : -bodyYaw);
            }).thenIdle(1).thenExecute(() -> {
                for (int index = 0; index < units.length; index++) {
                    var unit = units[index];
                    // 纯机体偏航的世界方位可独立相加；不用本体查表 worldVec 自证精度。
                    Vec3 actual = preciseDirection(unit.getXRot(), unit.getYRot() + unit.getVehicle().getYRot());
                    helper.assertTrue(actual.distanceTo(expected[index]) < 0.000003,
                            "机体转向使过底小请求退回查表台阶：" + pitches[index] + " -> " + unit.getXRot());
                }
            });
        }
        sequence.thenExecute(() -> {
            for (var unit : units) unit.getVehicle().discard();
        }).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 2500)
    public static void fixedWingPositiveYawVisitsEveryDegreeForThreeLaps(GameTestHelper helper) {
        // 调用真实固定翼场景，逐度核对正向三圈，不以整圈终点代替中间实际角。
        aircraftDegreeCircuits(helper, 1, false);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 2500)
    public static void fixedWingNegativeYawVisitsEveryDegreeForThreeLaps(GameTestHelper helper) {
        // 调用同一场景反向跨接缝，逐刻骨骼刷新和转速门也必须成立。
        aircraftDegreeCircuits(helper, -1, false);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 5000)
    public static void fixedWingFiniteAxesVisitEveryDegreeForThreeReturnTrips(GameTestHelper helper) {
        // 调用有限轴矩形往返；保留 -10..120／-120..120，不把有限机构改成完整转圈。
        aircraftDegreeCircuits(helper, 1, true);
    }

    /** 正式角度消息驱动真实固定翼部件刻；逐点检查实际角、独立预算、骨骼刷新和覆盖完整性。 */
    private static void aircraftDegreeCircuits(GameTestHelper helper, int direction, boolean finite) {
        float openingPitch = finite ? -10 : 80, openingYaw = finite ? -120 : 0;
        var aircraft = new TestAircraft(helper.getLevel());
        // 调用已有夹具放置和普通站配置；只在整圈场景放开偏航，俯仰仍保留 120 度止挡。
        placeVehicle(helper, aircraft);
        var pojo = sightPojo(openingPitch, openingYaw, !finite, true);
        pojo.rotInfo.xRotMax = 120;
        var unit = new ObservedWeaponUnit(aircraft, new WeaponUnitData(pojo));
        installSight(helper, aircraft, unit, openingPitch, openingYaw);
        observeActualBudget(helper, unit);
        var pitchCovered = new boolean[finite ? 131 : 1];
        var yawCovered = new boolean[finite ? 241 : 360];
        // 跨刻闭包独立保存实际偏航与累计行程，不使用生产插值 O 自证转动圈数。
        double[] travel = {openingYaw, 0};
        int circuitSteps = finite ? 740 : 360;
        var sequence = helper.startSequence().thenIdle(2);
        for (int step = 1; step <= 3 * circuitSteps; step++) {
            int phase = step % circuitSteps;
            float pitch, yaw;
            if (!finite) {
                pitch = 80; yaw = Mth.wrapDegrees(direction * phase);
            } else if (phase <= 240) {
                pitch = -10; yaw = -120 + phase;
            } else if (phase <= 370) {
                pitch = -10 + phase - 240; yaw = 120;
            } else if (phase <= 610) {
                pitch = 120; yaw = 120 - (phase - 370);
            } else {
                pitch = 120 - (phase - 610); yaw = -120;
            }
            int lap = step / circuitSteps;
            boolean closes = phase == 0;
            String context = "逐角步数=" + step + " 请求=" + pitch + "/" + yaw;
            sequence.thenExecute(() -> {
                unit.rotationUpdates = 0;
                // 调用正式客户端角度消息处理，不写实际机械角，也不直接调用 RVP 推进辅助类。
                request(unit, pitch, yaw);
            }).thenIdle(1).thenExecute(() -> {
                helper.assertTrue(Math.abs(unit.getXRot() - pitch) < 0.0002
                                && Math.abs(unit.getYRot() - yaw) < 0.0002,
                        context + " 实际角=" + unit.getXRot() + "/" + unit.getYRot());
                // 调用本体骨方向和世界方向作交叉检查；静止基座下两者应一致，每刻只能刷新一次骨骼。
                Vec3 boneDirection = new Vec3(unit.getStructureGroup().rotation.transform(new org.joml.Vector3f(0, 0, 1)));
                helper.assertTrue(unit.rotationUpdates == 1 && boneDirection.distanceTo(unit.worldVec(pitch, yaw)) < 0.0002,
                        context + " 骨骼未逐刻跟随实际机构，或重复刷新");
                pitchCovered[finite ? Math.round(unit.getXRot()) + 10 : 0] = true;
                yawCovered[finite ? Math.round(unit.getYRot()) + 120 : Math.floorMod(Math.round(unit.getYRot()), 360)] = true;
                double delta = unit.getYRot() - travel[0];
                travel[1] += finite ? Math.abs(delta) : Mth.wrapDegrees(delta);
                travel[0] = unit.getYRot();
                if (closes) {
                    for (boolean reached : pitchCovered) helper.assertTrue(reached, "服务端有俯仰整数角未实际到达");
                    for (boolean reached : yawCovered) helper.assertTrue(reached, "服务端有偏航整数角未实际到达");
                    helper.assertTrue(Math.abs(travel[1] - (finite ? 480 : direction * 360) * lap) < 0.01,
                            "服务端实际行程没有完成预期圈数／往返次数：" + travel[1]);
                    helper.assertTrue(unit.xRotMin == -10 && unit.xRotMax == 120
                                    && unit.yRotMin == (finite ? -120 : -180) && unit.yRotMax == (finite ? 120 : 180)
                                    && unit.getXRotSpeed() == 7 && unit.getYRotSpeed() == 7,
                            "逐角转动改变了配置限位或转速");
                }
            });
        }
        sequence.thenExecute(aircraft::discard).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 2500)
    public static void fullAxesPositivePitchLaps(GameTestHelper helper) {
        // 调用双轴完整范围场景，单独正向驱动俯仰三圈。
        fullAxesCircuits(helper, 1, 0);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 2500)
    public static void fullAxesNegativePitchLaps(GameTestHelper helper) {
        // 调用双轴完整范围场景，单独反向驱动俯仰三圈。
        fullAxesCircuits(helper, -1, 0);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 2500)
    public static void fullAxesPositiveYawLaps(GameTestHelper helper) {
        // 调用双轴完整范围场景，单独正向驱动偏航三圈。
        fullAxesCircuits(helper, 0, 1);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 2500)
    public static void fullAxesNegativeYawLaps(GameTestHelper helper) {
        // 调用双轴完整范围场景，单独反向驱动偏航三圈。
        fullAxesCircuits(helper, 0, -1);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 2500)
    public static void fullAxesPositivePitchPositiveYawLaps(GameTestHelper helper) {
        // 调用双轴完整范围场景，同时正向转动两轴三圈。
        fullAxesCircuits(helper, 1, 1);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 2500)
    public static void fullAxesPositivePitchNegativeYawLaps(GameTestHelper helper) {
        // 调用双轴完整范围场景，俯仰正向、偏航反向联动三圈。
        fullAxesCircuits(helper, 1, -1);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 2500)
    public static void fullAxesNegativePitchPositiveYawLaps(GameTestHelper helper) {
        // 调用双轴完整范围场景，俯仰反向、偏航正向联动三圈。
        fullAxesCircuits(helper, -1, 1);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 2500)
    public static void fullAxesNegativePitchNegativeYawLaps(GameTestHelper helper) {
        // 调用双轴完整范围场景，同时反向转动两轴三圈。
        fullAxesCircuits(helper, -1, -1);
    }

    /** 双轴 ±180° 的连续逐度推进；极点补采样后再转偏航，完整经过两轴所有整数相位。 */
    private static void fullAxesCircuits(GameTestHelper helper, int pitchDirection, int yawDirection) {
        float openingPitch = pitchDirection == 0 ? 80 : 0;
        var aircraft = new TestAircraft(helper.getLevel());
        // 调用既有普通站配置和入世入口，仅修改测试 POJO 的俯仰下限为 -180°。
        placeVehicle(helper, aircraft);
        var pojo = sightPojo(openingPitch, 0, true, true);
        pojo.rotInfo.xRotMin = -180;
        var unit = new ObservedWeaponUnit(aircraft, new WeaponUnitData(pojo));
        installSight(helper, aircraft, unit, openingPitch, 0);
        observeActualBudget(helper, unit);
        var pitchCovered = new boolean[360];
        var yawCovered = new boolean[360];
        // 跨刻保存独立实际前态和累计行程，不用生产插值前态证明预算或圈数。
        double[] travel = {openingPitch, 0, 0, 0};
        var sequence = helper.startSequence().thenIdle(2);
        for (int step = 1; step <= 1080; step++) {
            int phase = step % 360;
            boolean coupledPole = pitchDirection != 0 && yawDirection != 0 && (phase == 90 || phase == 270);
            for (int sample = 0; sample < (coupledPole ? 2 : 1); sample++) {
                float pitch = pitchDirection == 0 ? openingPitch
                        : Mth.wrapDegrees(pitchDirection * phase) + (sample == 1 ? pitchDirection * 0.001F : 0);
                int yawPhase = coupledPole && sample == 0 ? phase - 1 : phase;
                float yaw = Mth.wrapDegrees(yawDirection * yawPhase);
                int lap = step / 360;
                boolean closes = phase == 0;
                String context = "双轴全范围步数=" + step + " 采样=" + sample + " 请求=" + pitch + "/" + yaw;
                sequence.thenExecute(() -> {
                    unit.rotationUpdates = 0;
                    // 调用正式消息，正向半圈显式提交 +180°，验证其与 -180° 的周期等价。
                    request(unit, phase == 180 && pitchDirection > 0 ? 180 : pitch,
                            phase == 180 && yawDirection > 0 ? 180 : yaw);
                }).thenIdle(1).thenExecute(() -> {
                    helper.assertTrue(Math.abs(unit.getXRot() - pitch) < 0.0002 && Math.abs(unit.getYRot() - yaw) < 0.0002,
                            context + " 实际角=" + unit.getXRot() + "/" + unit.getYRot());
                    // 调用本体骨方向与光轴交叉检查，两轴同时过接缝也只能刷新一次骨骼。
                    Vec3 boneDirection = new Vec3(unit.getStructureGroup().rotation.transform(new org.joml.Vector3f(0, 0, 1)));
                    helper.assertTrue(unit.rotationUpdates == 1 && boneDirection.distanceTo(unit.worldVec(pitch, yaw)) < 0.0002,
                            context + " 骨骼方向错误或重复刷新");
                    pitchCovered[Math.floorMod(Math.round(unit.getXRot()), 360)] = true;
                    yawCovered[Math.floorMod(Math.round(unit.getYRot()), 360)] = true;
                    travel[2] += Mth.wrapDegrees(unit.getXRot() - travel[0]);
                    travel[3] += Mth.wrapDegrees(unit.getYRot() - travel[1]);
                    travel[0] = unit.getXRot(); travel[1] = unit.getYRot();
                    if (closes) {
                        if (pitchDirection != 0) for (boolean reached : pitchCovered) helper.assertTrue(reached, "完整俯仰有整数相位未到达");
                        if (yawDirection != 0) for (boolean reached : yawCovered) helper.assertTrue(reached, "完整偏航有整数相位未到达");
                        helper.assertTrue(Math.abs(travel[2] - pitchDirection * 360 * lap) < 0.01
                                        && Math.abs(travel[3] - yawDirection * 360 * lap) < 0.01,
                                "双轴实际圈数错误：" + travel[2] + "/" + travel[3]);
                        helper.assertTrue(unit.xRotMin == -180 && unit.xRotMax == 180 && unit.yRotMin == -180 && unit.yRotMax == 180
                                        && unit.getXRotSpeed() == 7 && unit.getYRotSpeed() == 7,
                                "双轴完整范围或原转速被改写");
                        java.util.Arrays.fill(pitchCovered, false);
                        java.util.Arrays.fill(yawCovered, false);
                    }
                });
            }
        }
        sequence.thenExecute(aircraft::discard).thenSucceed();
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 7000)
    public static void fullAxesPositiveGridVisitsEveryIntegerPair(GameTestHelper helper) {
        // 调用真实服务端完整二维网格，正向逐度覆盖三圈。
        fullAxesIntegerGrid(helper, 1);
    }

    @GameTest(template = "empty", batch = "rvp_ordinary_optical", timeoutTicks = 7000)
    public static void fullAxesNegativeGridVisitsEveryIntegerPair(GameTestHelper helper) {
        // 调用同一完整二维网格反向扫描，不能只验单轴角度集合。
        fullAxesIntegerGrid(helper, -1);
    }

    /** 单台固定翼承载 360 个真实普通站，按俯仰分行并行扫描，避免用数十万串行世界刻遍历网格。 */
    private static void fullAxesIntegerGrid(GameTestHelper helper, int direction) {
        var aircraft = new TestAircraft(helper.getLevel());
        // 调用现有载具放置，普通站直接使用本体 WeaponUnit，不覆写推进方法。
        placeVehicle(helper, aircraft);
        var owner = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "rvp_optical_grid"));
        var units = new WeaponUnit[360];
        for (int index = 0; index < units.length; index++) {
            float pitch = index - 180;
            var pojo = sightPojo(pitch, -180, true, true);
            pojo.id = "sight_" + index;
            pojo.rotInfo.xRotMin = -180;
            var unit = new WeaponUnit(index, aircraft, new WeaponUnitData(pojo));
            unit.xRotO = pitch; unit.yRotO = -180;
            // 调用本体操作者与世界请求缓存入口，所有行均由真实的外层部件刻推进。
            unit.setOwner(owner);
            unit.updateWorldAimVec();
            units[index] = unit;
            aircraft.getPartUnits().add(unit);
            observeActualBudget(helper, unit);
        }
        helper.assertTrue(helper.getLevel().addFreshEntity(aircraft), "双轴网格固定翼未入世");
        var covered = new boolean[360][360];
        int[] count = {0};
        var sequence = helper.startSequence().thenIdle(2);
        for (int step = 1; step <= 1080; step++) {
            float previousYaw = Mth.wrapDegrees(-180 + direction * (step - 1));
            float yaw = Mth.wrapDegrees(-180 + direction * step);
            int lap = step / 360;
            boolean closes = step % 360 == 0;
            // 精确极点先离开 0.001°，在可观测方向上改变偏航，再回到极点；不直接写实际角。
            sequence.thenExecute(() -> {
                for (int index : new int[]{90, 270}) request(units[index], index - 180 - 0.001F, previousYaw);
            }).thenIdle(1).thenExecute(() -> {
                for (int index = 0; index < units.length; index++) {
                    float pitch = index - 180;
                    request(units[index], Math.abs(pitch) == 90 ? pitch - 0.001F : pitch, yaw);
                }
            }).thenIdle(1).thenExecute(() -> {
                for (int index : new int[]{90, 270}) request(units[index], index - 180, yaw);
            }).thenIdle(1).thenExecute(() -> {
                int column = Math.floorMod(Math.round(yaw), 360);
                for (int index = 0; index < units.length; index++) {
                    var unit = units[index];
                    helper.assertTrue(unit.getClass() == WeaponUnit.class
                                    && Math.abs(unit.getXRot() - (index - 180)) < 0.0002 && Math.abs(unit.getYRot() - yaw) < 0.0002,
                            "服务端双轴网格未实际到达：俯仰=" + (index - 180) + " 偏航=" + yaw
                                    + " 实际=" + unit.getXRot() + "/" + unit.getYRot());
                    if (!covered[index][column]) { covered[index][column] = true; count[0]++; }
                    helper.assertTrue(unit.xRotMin == -180 && unit.xRotMax == 180 && unit.yRotMin == -180 && unit.yRotMax == 180,
                            "双轴完整网格修改了机械限位");
                }
                if (closes) {
                    helper.assertTrue(count[0] == 360 * 360, "服务端第 " + lap + " 圈双轴整数网格覆盖不足：" + count[0]);
                    for (boolean[] row : covered) java.util.Arrays.fill(row, false);
                    count[0] = 0;
                }
            });
        }
        sequence.thenExecute(aircraft::discard).thenSucceed();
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
            // 有限轴必须比较区间内直差，只有完整旋转轴才允许环绕接缝；均不读取生产 O。
            float pitchDelta = unit.getXRot() - previous[0], yawDelta = unit.getYRot() - previous[1];
            if (unit.xRotMax - unit.xRotMin >= 360) pitchDelta = Mth.wrapDegrees(pitchDelta);
            if (unit.yRotMax - unit.yRotMin >= 360) yawDelta = Mth.wrapDegrees(yawDelta);
            helper.assertTrue(Math.abs(pitchDelta) <= unit.getXRotSpeed() + 0.0002,
                    "真实俯仰单刻超预算：" + previous[0] + " -> " + unit.getXRot());
            helper.assertTrue(Math.abs(yawDelta) <= unit.getYRotSpeed() + 0.0002,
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

    /** 独立双精度方向参考，参数为世界俯仰／偏航（度）；不调用本体查表或 RVP 推进算法。 */
    private static Vec3 preciseDirection(double pitchDegrees, double yawDegrees) {
        double pitch = Math.toRadians(pitchDegrees), yaw = Math.toRadians(yawDegrees);
        return new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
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
