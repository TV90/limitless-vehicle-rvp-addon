package org.ywzj.rvp.gametest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.uav.RVP_UavLoiterTickService;

/** 战术盘旋圆只对同阵营、已部署、拥有对应控制席的玩家发布。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_LoiterIffGameTests {
    @GameTest(template = "empty", batch = "rvp_targeting_pod")
    public static void loiterCirclesRequireCurrentSeatAndFaction(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absoluteVec(new Vec3(0.5, 25, 0.5));
        // 使用已有连接及空靶车，在真实世界建立乘坐关系。
        var seat = RVP_MissileAlertGameTests.spawnTargetVehicle(level, pos);
        var other = RVP_MissileAlertGameTests.spawnTargetVehicle(level, pos.add(0, 0, 9));
        var pilot = RVP_MissileAlertGameTests.listen(level, "iff_orbit_pilot", pos);
        var passenger = RVP_MissileAlertGameTests.listen(level, "iff_orbit_rider", pos);
        try (var iff = new RVP_TestIff()) {
            var player = pilot.player();
            var rider = passenger.player();
            // 空靶车无席位配置，显式指定本体实际操作者。
            helper.assertTrue(player.startRiding(seat, true) && rider.startRiding(seat, true), "未建立盘旋权限测试席位");
            RVP_TestDriver.seat(seat).setOwner(player);
            iff.assign(player, "A");
            iff.assign(rider, "A");
            iff.assign(seat, "A");
            iff.assign(other, "A");
            // 调用和同步包相同的发布授权检查，不能仅凭同阵营或同乘关系读到其他计划。
            helper.assertTrue(RVP_UavLoiterTickService.canReadMatchCircle(player, seat), "当前驾驶员未获得本车坐标");
            helper.assertTrue(!RVP_UavLoiterTickService.canReadMatchCircle(rider, seat), "普通乘客获得了控制席坐标");
            helper.assertTrue(!RVP_UavLoiterTickService.canReadMatchCircle(player, other), "读取到未关联的同方车辆坐标");
            // 对局身份变动应优先于仍留在本体上的操作者引用。
            iff.assign(seat, "B");
            helper.assertTrue(!RVP_UavLoiterTickService.canReadMatchCircle(player, seat), "换边后仍可读取坐标");
            iff.assign(seat, "");
            helper.assertTrue(!RVP_UavLoiterTickService.canReadMatchCircle(player, seat), "未知归属继承了旧坐标权限");
            iff.assign(seat, "A");
            iff.assign(player, "A", false);
            helper.assertTrue(!RVP_UavLoiterTickService.canReadMatchCircle(player, seat), "待部署状态仍可读取坐标");
        } finally {
            // 释放实际控制关系和测试连接，避免影响同批其他场景。
            RVP_TestDriver.seat(seat).setOwner(null);
            passenger.close();
            pilot.close();
            seat.discard();
            other.discard();
        }
        helper.succeed();
    }
}
