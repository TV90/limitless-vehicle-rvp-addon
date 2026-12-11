package org.ywzj.rvp.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaternionf;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.all.AllEntities;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_VehicleBlockCrushGameTests {
    /** 轮式载具首次接触时就碾碎橡树叶。 */
    @GameTest(template = "empty", batch = "rvp_vehicle_block_crush")
    public static void wheeledCrushesLeavesOnFirstContact(GameTestHelper helper) {
        var vehicle = new WheeledVehicle(AllEntities.WHEELED_VEHICLE.get(), helper.getLevel()) {
            {
                centerOffset = Vec3.ZERO;
                mainCubeOBB = VehicleCubeOBB.defaultCube();
            }
        };
        verifyFirstContact(helper, vehicle, Blocks.OAK_LEAVES);
    }

    /** 履带式载具使用同一方块标签，验证另一种树叶。 */
    @GameTest(template = "empty", batch = "rvp_vehicle_block_crush")
    public static void trackedCrushesLeavesOnFirstContact(GameTestHelper helper) {
        var vehicle = new TrackedVehicle(AllEntities.TRACKED_VEHICLE.get(), helper.getLevel()) {
            {
                centerOffset = Vec3.ZERO;
                mainCubeOBB = VehicleCubeOBB.defaultCube();
            }
        };
        verifyFirstContact(helper, vehicle, Blocks.CHERRY_LEAVES);
    }

    /** 用本体物理引擎采样车体前后的方块接触点。 */
    private static void verifyFirstContact(GameTestHelper helper, AbstractVehicle vehicle, Block leaves) {
        BlockPos leafPos = new BlockPos(1, 2, 1);
        BlockPos stonePos = leafPos.north();
        BlockPos distantLeafPos = leafPos.south();

        // 车体跨过石头和树叶的边界，远处的树叶在本次碰撞范围以外。
        helper.setBlock(leafPos, leaves);
        helper.setBlock(stonePos, Blocks.STONE);
        helper.setBlock(distantLeafPos, leaves);
        Vec3 origin = Vec3.atLowerCornerOf(helper.absolutePos(leafPos));
        vehicle.setPos(origin.add(0, -0.25, -0.75));
        vehicle.setDeltaMovement(0, 0, 0.25);

        // 构造一个实际参与本体碰撞采样的车体立方体。
        vehicle.getMainCubeOBB().group = new VehicleCubeGroup(null, new Quaternionf(), Vec3.ZERO);
        vehicle.physicsEngine.tick(Vec3.ZERO);

        helper.assertBlockPresent(Blocks.AIR, leafPos);
        helper.assertBlockPresent(Blocks.STONE, stonePos);
        helper.assertBlockPresent(leaves, distantLeafPos);
        helper.succeed();
    }
}
