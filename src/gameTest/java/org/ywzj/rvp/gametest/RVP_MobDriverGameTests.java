package org.ywzj.rvp.gametest;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.drive.RVP_DriveServer;
import org.ywzj.rvp.util.RVP_VehicleSeatAccess;
import org.ywzj.vehicle.api.YwzjVehicleAPI;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;

/** 无玩家会话时，由普通生物在专有批次验证本体原生驾驶与离座。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_MobDriverGameTests {
    /** 当场驾驶员，批次结束时无条件移除。 */
    private static Mob driver;
    /** 由当前载具包构造的实车，保留生产物理与座位逻辑。 */
    private static WheeledVehicle car;
    /** 夹具上方空中跑道的起点。 */
    private static BlockPos origin;

    @GameTest(template = "empty", batch = "rvp_mob_driver", timeoutTicks = 200)
    public static void mobDrivesAndReleasesSeat(GameTestHelper helper) {
        var level = helper.getLevel();
        // 空模板只覆盖 3³，跑道在生成地形上方独立布置，避免覆盖原有方块。
        var point = helper.absolutePos(new BlockPos(1, 0, 1)).atY(level.getMaxBuildHeight() - 16);
        var strip = BlockPos.betweenClosed(point.offset(-10, 0, -6), point.offset(10, 0, 34));
        for (var pos : strip) {
            helper.assertTrue(level.isEmptyBlock(pos), "驾驶测试区域已被占用 " + pos + " " + level.getBlockState(pos));
        }
        origin = point;
        for (var pos : strip) {
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        }
        // 联动环境优先使用已加载的 RVP 轮式车，独立测试环境沿用本体自带客车。
        var vehicles = YwzjVehicleAPI.getVehicleDataManager();
        var data = vehicles.getVehicleData(ResourceLocation.parse("rvp:zbl08a"))
                .or(() -> vehicles.getVehicleData(ResourceLocation.parse("ywzj_vehicle:hiace")))
                .orElseThrow(() -> new IllegalStateException("缺少驾驶测试车型，请检查默认载具包"));
        var start = Vec3.atBottomCenterOf(origin.above());
        car = (WheeledVehicle) data.construct(level, start, 0, 0);
        driver = EntityType.VILLAGER.create(level);
        driver.setNoAi(true);
        driver.setPos(start.add(2, 0, 0));
        helper.assertTrue(level.addFreshEntity(car) && level.addFreshEntity(driver), "实车或驾驶员无法加入世界");
        // 本体默认关闭无限燃料，夹具在交车时按该车型的原生容量加一次油。
        car.setEnergy(car.energyInfo.energyCapacity);
        helper.startSequence().thenExecuteAfter(10, () -> {
            // 等待车体和生物完成初始刻，只通过正常登乘取得驾驶座。
            helper.assertTrue(driver.startRiding(car) && car.getDriver() == driver
                    && RVP_VehicleSeatAccess.isPrimaryPassenger(driver, car), "未坐上驾驶位");
            helper.assertTrue(!RVP_DriveServer.locked(car), "车辆已被托管");
            helper.assertTrue(car.isEngineOn(), "驾驶座未自动启动发动机");
        }).thenExecuteAfter(30, () -> {
            // 检查原生动力建立后再按前进键。
            helper.assertTrue(car.isEngineOn() && car.hasPower(), "动力未就绪 " + car.getPower()
                    + " fuel=" + car.getEnergy() + " on=" + car.isEngineOn() + " age=" + car.tickCount);
            car.getDriverControlUnit().forward = true;
        }).thenExecuteAfter(18, () -> {
            helper.assertTrue(car.getZ() - start.z > 1, "未前进 " + car.position().subtract(start));
            car.getDriverControlUnit().right = true;
        }).thenExecuteAfter(10, () -> {
            helper.assertTrue(car.getYRot() > 3, "没有右转 " + car.getYRot());
            // 释放方向并按反向键减速，速度归零后立即松开。
            car.getDriverControlUnit().reset();
            car.getDriverControlUnit().backward = true;
        }).thenWaitUntil(() -> {
            // 原生轮速已接近零，避免反向输入造成倒车。
            helper.assertTrue(car.getForwardSpeed() <= 0.03f, "车辆未制动");
            car.getDriverControlUnit().reset();
        }).thenExecuteAfter(10, () -> {
            helper.assertTrue(car.getDeltaMovement().horizontalDistance() < 0.03, "车辆仍在滑行");
            helper.assertTrue(car.getDriver() == driver && driver.getVehicle() == car, "行驶中驾驶权丢失");
            // 原生熄火和下车应清除操作者与座位关系。
            car.toggleEngine(false);
            driver.stopRiding();
            helper.assertTrue(!car.isEngineOn() && car.getDriver() == null && !driver.isPassenger()
                    && car.getPassengers().isEmpty() && car.seats.stream().allMatch(seat -> seat.passengerId == -1),
                    "离座后状态残留");
            LogUtils.getLogger().info("RVP_MOB_DRIVER model={} offset={} yaw={} speed={}",
                    car.getVehicleId(), car.position().subtract(start), car.getYRot(), car.getDeltaMovement().horizontalDistance());
        }).thenSucceed();
    }

    @AfterBatch(batch = "rvp_mob_driver")
    public static void clearCourse(ServerLevel level) {
        if (driver != null) driver.discard();
        if (car != null) car.discard();
        if (origin != null) {
            for (var pos : BlockPos.betweenClosed(origin.offset(-10, 0, -6), origin.offset(10, 0, 34))) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
        }
        driver = null;
        car = null;
        origin = null;
    }
}
