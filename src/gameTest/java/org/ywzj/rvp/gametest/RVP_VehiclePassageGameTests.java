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

import java.util.concurrent.atomic.AtomicBoolean;

/** 原生推挤与支撑共用通行授权，撤权后直接恢复。 */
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
            // 本体 1.0.0 只在接触点存在相对速度时施加冲量，给主动车一个朝向被碰车的初速。
            a.setDeltaMovement(new Vec3(0.05, 0, 0));
            a.push(b);
            b.push(a);
            helper.assertTrue(a.getDeltaMovement().lengthSqr() > 0 && b.getDeltaMovement().lengthSqr() > 0, "原生推挤未恢复");
            // 沿用同一批实车，核对跨组隔离和三车同时接触。
            verifyGroup(helper, a, b, c, start, top);
            helper.succeed();
        } finally {
            a.discard();
            b.discard();
            c.discard();
        }
    }

    private static void verifyGroup(GameTestHelper helper, AbstractVehicle a, AbstractVehicle b, AbstractVehicle c,
                                    Vec3 start, Vec3 top) {
        prepare(a, start);
        prepare(b, start.add(.5, 0, 0));
        prepare(c, start.add(.25, 0, 0));
        // 两局可有相同阵营名称，只有共享同一个对象的车辆可互相穿过。
        Object group = new String("team");
        var valid = new AtomicBoolean(true);
        RVP_VehiclePassage.join(a, group, () -> true);
        RVP_VehiclePassage.join(b, group, () -> true);
        var stop = RVP_VehiclePassage.join(c, new String("team"), () -> true);
        helper.assertTrue(!RVP_VehiclePassage.skipsPush(a, c) && supports(a, top), "跨组车辆误放行");
        stop.run();
        var leave = RVP_VehiclePassage.join(c, group, valid::get);
        stop.run();
        // 用本体推挤、支撑查询验证三个方向都生效，且旧回执没有撤销新授权。
        a.push(b);
        b.push(c);
        c.push(a);
        helper.assertTrue(a.getDeltaMovement().lengthSqr() == 0 && b.getDeltaMovement().lengthSqr() == 0
                && c.getDeltaMovement().lengthSqr() == 0 && !supports(a, top), "同组三车仍互相推挤或支撑");
        // 模拟真人接管后离开，剩余两车的放行不受这一辆车失权的影响。
        valid.set(false);
        helper.assertTrue(!RVP_VehiclePassage.skipsPush(c, a) && !RVP_VehiclePassage.skipsPush(b, c)
                && RVP_VehiclePassage.skipsPush(a, b) && supports(a, top), "单车失权未恢复原生物理");
        valid.set(true);
        helper.assertTrue(RVP_VehiclePassage.skipsPush(c, a) && !supports(a, top), "恢复权限后未重新放行");
        leave.run();
        helper.assertTrue(!RVP_VehiclePassage.skipsPush(a, c) && supports(a, top), "退组后未恢复原生物理");
        RVP_VehiclePassage.leave(b);
        helper.assertTrue(!RVP_VehiclePassage.skipsPush(a, b), "车辆离开世界后仍放行");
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
