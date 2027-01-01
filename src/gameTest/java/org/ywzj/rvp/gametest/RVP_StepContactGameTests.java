package org.ywzj.rvp.gametest;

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
import org.ywzj.vehicle.api.YwzjVehicleAPI;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.ArrayList;
import java.util.List;

/** 用同一辆车依次验证高速进入连续坡和正面撞墙。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_StepContactGameTests {
    /** 专有批次中按原生物理行驶的测试车。 */
    private static AbstractVehicle car;
    /** 只持续按前进键的驾驶员。 */
    private static Mob driver;
    /** 仅清理夹具实际放置的方块。 */
    private static final List<BlockPos> course = new ArrayList<>();

    @GameTest(template = "empty", batch = "rvp_step_contact", timeoutTicks = 340)
    public static void climbThenStopAtWall(GameTestHelper h) {
        var level = h.getLevel();
        var base = h.absolutePos(new BlockPos(1, 0, 1)).atY(200);
        // 18 格助跑，每两格升一格，坡顶设不可破坏的八格高墙。
        for (int z = -8; z <= 54; z++) {
            int height = Math.min(12, Math.max(0, Math.floorDiv(z - 18, 2) + 1));
            for (int x = -5; x <= 5; x++) {
                for (int y = -2; y <= (z == 54 ? 8 : 0); y++) {
                    var pos = base.offset(x, height + y, z);
                    h.assertTrue(level.isEmptyBlock(pos), "跑道被占用 " + pos);
                    course.add(pos);
                    level.setBlock(pos, (y > 0 ? Blocks.BEDROCK : Blocks.STONE).defaultBlockState(), 2);
                }
            }
        }
        // 通过本体工厂构造复现过急停的履带车，补满燃料后由生物登乘。
        var data = YwzjVehicleAPI.getVehicleDataManager().getVehicleData(ResourceLocation.parse("rvp:t90m")).orElseThrow();
        var start = Vec3.atBottomCenterOf(base.above());
        car = data.construct(level, start, 0, 0);
        driver = EntityType.VILLAGER.create(level);
        driver.setNoAi(true);
        driver.setPos(start.add(2, 0, 0));
        h.assertTrue(level.addFreshEntity(car) && level.addFreshEntity(driver), "驾驶测试实体未入世");
        car.setEnergy(car.energyInfo.energyCapacity);
        h.runAfterDelay(10, () -> h.assertTrue(driver.startRiding(car) && car.getDriver() == driver, "未就座"));
        for (int tick = 40; tick <= 310; tick++) {
            h.runAfterDelay(tick, () -> {
                // 保持原生动力，在进入坡道后逐刻检查急停和穿墙。
                h.assertTrue(car.isEngineOn() && car.getDriver() == driver, "动力或驾驶员丢失");
                car.getDriverControlUnit().forward = true;
                double z = car.getZ() - start.z;
                if (z >= 14 && z < 43) h.assertTrue(car.getDeltaMovement().z > 0.1, "爬坡急停 z=" + z);
                h.assertTrue(z < 54, "车身穿过高墙");
            });
        }
        h.runAfterDelay(311, () -> {
            var offset = car.position().subtract(start);
            h.assertTrue(offset.z > 48 && offset.z < 54 && Math.abs(offset.y - 12) < 1,
                    "未完整爬坡并抵达墙前 " + offset);
            h.assertTrue(car.getDeltaMovement().horizontalDistance() < 0.05, "持续给油时未被墙挡住");
            h.succeed();
        });
    }

    @AfterBatch(batch = "rvp_step_contact")
    public static void clear(ServerLevel level) {
        if (driver != null) driver.discard();
        if (car != null) car.discard();
        driver = null;
        car = null;
        for (var pos : course) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        course.clear();
    }
}
