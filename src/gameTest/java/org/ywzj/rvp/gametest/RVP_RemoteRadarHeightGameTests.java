package org.ywzj.rvp.gametest;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.network.S2CRadarTargetHeights;
import org.ywzj.rvp.radar.RVP_RadarHeightSync;
import org.ywzj.rvp.radar.RVP_RadarSelfFilter;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.custom.part.data.RadarUnitPojo;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.vehicle.part.RadarUnit;

import java.util.HashMap;
import java.util.List;

@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_RemoteRadarHeightGameTests {
    @GameTest(template = "empty", batch = "rvp_remote_radar_height")
    public static void serverMeasuresOccupiedGroundVehicleAndUncrewedAirVehicle(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(48, 0, 1));
        BlockPos groundPos = new BlockPos(anchor.getX(), level.getMaxBuildHeight() - 60, anchor.getZ());
        var originalBlock = level.getBlockState(groundPos);
        level.setBlockAndUpdate(groundPos, Blocks.STONE.defaultBlockState());
        Vec3 drivingPosition = Vec3.atBottomCenterOf(groundPos.above());
        Vec3 flightPosition = drivingPosition.add(0, 40, 0);
        var observer = RVP_MissileAlertGameTests.spawnTargetVehicle(level, drivingPosition.add(-48, 35, 0));
        var ground = RVP_MissileAlertGameTests.spawnTargetVehicle(level, drivingPosition);
        var drone = RVP_MissileAlertGameTests.spawnTargetVehicle(level, flightPosition);
        RVP_TestDriver.seat(ground).setOwner(FakePlayerFactory.getMinecraft(level));
        drone.uav = true;
        ground.setBoundingBox(AABB.ofSize(drivingPosition.add(0, 0.5, 0), 1, 1, 1));
        drone.setBoundingBox(AABB.ofSize(flightPosition.add(0, 0.5, 0), 1, 1, 1));
        try {
            helper.assertTrue(ground.getDriver() != null && drone.getDriver() == null,
                    "测试需要有人驾驶的地面载具和无人驾驶的空中载具");
            var pojo = GsonUtil.GSON.fromJson(
                    "{\"id\":\"height_test\",\"scan_animation_mode\":\"phase\"}", RadarUnitPojo.class);
            var radar = new RadarUnit(0, observer, new RadarUnitData(pojo));
            helper.assertTrue(RVP_RadarSelfFilter.isPhaseRadar(radar), "测试雷达应走相控阵高度门");
            helper.assertTrue(!RVP_RadarSelfFilter.passesPhaseHeight(radar, ground)
                    && RVP_RadarSelfFilter.passesPhaseHeight(radar, drone),
                    "服务端默认 25 格高度门应排除地面载具并保留无人机");

            var snapshot = RVP_RadarHeightSync.snapshot(level, observer, 100 * 100,
                    List.of(ground, drone), new HashMap<>());
            helper.assertTrue(snapshot.heights().getOrDefault(ground.getId(), -1f) == 0.5f
                    && snapshot.heights().getOrDefault(drone.getId(), -1f) == 40.5f,
                    "目标高度样本应使用实际地形和服务端包围盒中心：" + snapshot.heights());
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                S2CRadarTargetHeights.encode(snapshot, buffer);
                helper.assertTrue(snapshot.equals(S2CRadarTargetHeights.decode(buffer)),
                        "高度快照中的维度、观察载具和两个目标应可无损传输");
            } finally {
                buffer.release();
            }
            helper.assertTrue(RVP_RadarHeightSync.snapshot(level, observer, 32 * 32,
                    List.of(ground, drone), new HashMap<>()).heights().isEmpty(),
                    "雷达距离以外的目标不应进入高度同步");
        } finally {
            RVP_TestDriver.seat(ground).setOwner(null);
            ground.discard();
            drone.discard();
            observer.discard();
            level.setBlockAndUpdate(groundPos, originalBlock);
        }
        helper.succeed();
    }
}
