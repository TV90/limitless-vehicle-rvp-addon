package org.ywzj.rvp.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.drive.RVP_VehiclePassage;
import org.ywzj.vehicle.api.YwzjVehicleAPI;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 原生碰撞与悬挂共用同一车对，撤权后直接恢复。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_VehiclePassageGameTests {
    @GameTest(template = "empty", batch = "rvp_pair")
    public static void pairedCollision(GameTestHelper helper) {
        var level = helper.getLevel();
        var start = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(1, 0, 1)).atY(level.getMaxBuildHeight() - 20));
        // 用本体实车的主盒和独立的高空位置隔离地形支撑。
        var data = YwzjVehicleAPI.getVehicleDataManager().getVehicleData(ResourceLocation.parse("ywzj_vehicle:hiace")).orElseThrow();
        var a = (AbstractVehicle) data.construct(level, start, 0, 0);
        var b = (AbstractVehicle) data.construct(level, start.add(-12, 0, 0), 0, 0);
        var c = (AbstractVehicle) data.construct(level, start.add(12, 0, 0), 0, 0);
        helper.assertTrue(level.addFreshEntity(a) && level.addFreshEntity(b) && level.addFreshEntity(c), "车辆登记失败");
        helper.runAfterDelay(3, () -> verify(helper, a, b, c, start));
    }

    private static void verify(GameTestHelper helper, AbstractVehicle a, AbstractVehicle b, AbstractVehicle c, Vec3 start) {
        try {
            // 本体在首刻初始化结构，之后再布置接触位置，避免使用初始的一格占位盒。
            prepare(a, start);
            prepare(b, start.add(.5, 0, 0));
            Vec3 top = new Vec3(b.getMainCubeOBB().obb().center()).add(0, b.getMainCubeOBB().obb().extents().y, 0);
            helper.assertTrue(supports(a, top), "未触发原生车辆支撑");
            var stop = RVP_VehiclePassage.begin(a, b, () -> true);
            helper.assertTrue(stop != null && RVP_VehiclePassage.begin(a, c, () -> true) == null, "同车重复授权");
            helper.assertTrue(!RVP_VehiclePassage.skipsPush(a,c) && !supports(a, top), "支撑未隔离或误放行第三车");
            a.push(b);
            b.push(a);
            helper.assertTrue(a.getDeltaMovement().lengthSqr() == 0 && b.getDeltaMovement().lengthSqr() == 0, "授权期间仍发生推挤");
            stop.run();
            helper.assertTrue(supports(a, top), "撤销后支撑未恢复");
            a.push(b);
            b.push(a);
            helper.assertTrue(a.getDeltaMovement().lengthSqr() > 0 && b.getDeltaMovement().lengthSqr() > 0, "原生推挤未恢复");
            helper.succeed();
        } finally {
            a.discard();
            b.discard();
            c.discard();
        }
    }

    private static void prepare(AbstractVehicle vehicle, Vec3 start) {
        vehicle.moveTo(start.x, start.y, start.z, 0, 0);
        vehicle.setDeltaMovement(Vec3.ZERO);
        vehicle.updateOBBs();
        vehicle.setBoundingBox(vehicle.makeBoundingBox());
    }

    private static boolean supports(AbstractVehicle vehicle, Vec3 top) {
        return vehicle.physicsEngine.findVehicleSupport(top.add(0, .5, 0), top.add(0, -.5, 0)).isPresent();
    }
}
