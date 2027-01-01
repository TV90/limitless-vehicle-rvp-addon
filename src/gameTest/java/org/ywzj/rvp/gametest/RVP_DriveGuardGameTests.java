package org.ywzj.rvp.gametest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.drive.RVP_DriveGuard;
import org.ywzj.vehicle.all.AllEntities;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;

/** 在服务端构造本体控制器及同步字段，按同一时钟验证三种载具的回中边界。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_DriveGuardGameTests {
    @GameTest(template = "empty")
    public static void neutralizeOnlyStaleManualInput(GameTestHelper helper) {
        var level = helper.getLevel();
        var plane = new FixedWingVehicle(AllEntities.FIXED_WING_VEHICLE.get(), level);
        var rotor = new RotaryWingVehicle(AllEntities.ROTARY_WING_VEHICLE.get(), level);
        var car = new WheeledVehicle(AllEntities.WHEELED_VEHICLE.get(), level);
        // 设置不同于默认值的飞行输入和发动机出力，检查回中时哪些状态应保留。
        plane.setThrottleLevel(85);
        plane.setPitchInput(1);
        plane.setYawInput(-1);
        plane.setRollInput(1);
        rotor.setCollectivePitch(72);
        car.setPower(75);
        var motion = new Vec3(1, 0, 2);
        for (var vehicle : new AbstractVehicle[]{plane, rotor, car}) {
            vehicle.setXRot(12);
            vehicle.setYRot(137);
            vehicle.setDeltaMovement(motion);
            var input = RVP_TestDriver.seat(vehicle).controlUnit;
            input.left = input.up = input.rightYaw = input.functionalDown = true;
            var guard = new RVP_DriveGuard();
            // 先确认阈值内的正常驾驶不受影响，再模拟超时及控制权交接。
            guard.accepted(0);
            helper.assertTrue(!guard.tick(vehicle, 349_000_000L) && input.left, "超时前释放了方向键");
            helper.assertTrue(guard.tick(vehicle, 350_000_000L) && !input.left && !input.up
                    && !input.rightYaw && !input.functionalDown, "超时没有释放持续按键");
            helper.assertTrue(input.xRotKeep && input.yRotKeep && input.xRot == 12 && input.yRot == 137
                    && vehicle.getDeltaMovement().equals(motion), "超时改变了姿态目标或速度");
            input.right = true;
            helper.assertTrue(!guard.tick(vehicle, 700_000_000L) && input.right, "重复回中覆盖了后续控制");
        }
        // 本体同步的杆量应清零，动力设定不受影响。
        helper.assertTrue(plane.getPitchInput() == 0 && plane.getRollInput() == 0 && plane.getYawInput() == 0,
                "固定翼残留旧杆量");
        helper.assertTrue(plane.getThrottleLevel() == 85 && rotor.getCollectivePitch() == 72
                && car.getPower() == 75, "超时影响了油门、总距或动力");
        helper.succeed();
    }
}
