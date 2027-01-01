package org.ywzj.rvp.radar;

import net.minecraft.core.BlockPos;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.ywzj.vehicle.vehicle.structure.OBB;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationLevel;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.environment;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.write;

/** 验证雷达遮挡的两端 128 格裁剪、已加载区块边界与按 tick 缓存刷新。 */
class RVP_RadarOcclusionTest {
    @BeforeAll
    static void bootstrap() {
        RVP_ProjectileSimulationBootstrap.initialize();
    }

    @Test
    void tiltedBoxKeepsHorizontalCenterAndUsesHighestWorldVertex() {
        // 以本体实际八顶点逐个对照斜坡、滚转及多个轴同时旋转。
        for (Quaternionf rotation : List.of(new Quaternionf(), new Quaternionf().rotateX(1.2f),
                new Quaternionf().rotateZ(-0.7f), new Quaternionf().rotateYXZ(0.57f, 0.8f, -1.3f))) {
            OBB box = new OBB(new Vector3f(-3, 7, 12), new Vector3f(2, 0.5f, 4), rotation);
            double highest = Double.NEGATIVE_INFINITY;
            for (Vector3f vertex : box.getVertices()) highest = Math.max(highest, vertex.y);
            Vec3 probe = RVP_RadarOcclusion.topCenter(box);
            assertEquals(-3, probe.x);
            assertEquals(12, probe.z);
            assertEquals(highest, probe.y, 1e-5);
        }
    }

    @Test
    void lowCoverExposesBothTopsButSolidWallBlocksInBothDirections() {
        TestWorld world = TestWorld.create();
        Marker context = new Marker(EntityType.MARKER, RVP_ProjectileSimulationLevel.create(0, null));
        OBB antenna = new OBB(new Vector3f(0.5f, 10.5f, 0.5f), new Vector3f(1, 1, 1), new Quaternionf());
        OBB body = new OBB(new Vector3f(300.5f, 10.5f, 0.5f), new Vector3f(2, 1, 4), new Quaternionf());
        Vec3 start = RVP_RadarOcclusion.topCenter(antenna);
        Vec3 end = RVP_RadarOcclusion.topCenter(body);
        for (int x : new int[]{6, 294}) {
            // 先挡住原中心线，露出顶部，再把墙加高一格；反向模拟反辐射接收。
            world.stone(x, 10, 0);
            assertTrue(RVP_RadarOcclusion.isBlockedBetweenCenters(world.level,
                    new Vec3(antenna.center()), new Vec3(body.center()), context));
            assertFalse(RVP_RadarOcclusion.isBlockedBetweenCenters(world.level, start, end, context));
            assertFalse(RVP_RadarOcclusion.isBlockedBetweenCenters(world.level, end, start, context));
            world.stone(x, 11, 0);
            assertTrue(RVP_RadarOcclusion.isBlockedBetweenCenters(world.level, start, end, context));
            assertTrue(RVP_RadarOcclusion.isBlockedBetweenCenters(world.level, end, start, context));
            world.clearStone(x, 10, 0);
            world.clearStone(x, 11, 0);
        }
    }

    @Test
    void probeSegmentsCoverOnlyLocal128BlocksAtEachEnd() {
        List<RVP_RadarOcclusion.Segment> far = RVP_RadarOcclusion.probeSegments(new Vec3(0, 0, 0), new Vec3(300, 0, 0));
        assertEquals(2, far.size());
        assertEquals(new Vec3(0, 0, 0), far.get(0).start());
        assertEquals(new Vec3(128, 0, 0), far.get(0).end());
        assertEquals(new Vec3(300, 0, 0), far.get(1).start());
        assertEquals(new Vec3(172, 0, 0), far.get(1).end());

        List<RVP_RadarOcclusion.Segment> near = RVP_RadarOcclusion.probeSegments(new Vec3(0, 0, 0), new Vec3(50, 0, 0));
        assertEquals(1, near.size());
        assertEquals(new Vec3(50, 0, 0), near.get(0).end());
    }

    @Test
    void blocksAtRadarEndAndTargetEndOnlyMiddleBeyond128IsIgnored() {
        TestWorld world = TestWorld.create();
        Marker context = new Marker(EntityType.MARKER, RVP_ProjectileSimulationLevel.create(0, null));
        Vec3 radar = new Vec3(0.5, 10.5, 0.5);
        Vec3 target = new Vec3(300.5, 10.5, 0.5);

        // 雷达端 128 格内
        world.stone(40, 10, 0);
        assertTrue(RVP_RadarOcclusion.isBlockedBetweenCenters(world.level, radar, target, context));
        world.clearStone(40, 10, 0);

        // 目标端 128 格内（x 172..300）
        world.stone(250, 10, 0);
        assertTrue(RVP_RadarOcclusion.isBlockedBetweenCenters(world.level, radar, target, context));
        world.clearStone(250, 10, 0);

        // 中间 128 格之外（x 128..172）不查
        world.stone(150, 10, 0);
        assertFalse(RVP_RadarOcclusion.isBlockedBetweenCenters(world.level, radar, target, context));
    }

    @Test
    void missingChunkClipsRayWithoutLoadingOrBlocking() {
        TestWorld world = TestWorld.create();
        Marker context = new Marker(EntityType.MARKER, RVP_ProjectileSimulationLevel.create(0, null));
        Vec3 radar = new Vec3(0.5, 10.5, 0.5);
        Vec3 target = new Vec3(300.5, 10.5, 0.5);
        world.stone(40, 10, 0);
        world.loadedMaxChunkX = 1; // 只加载 x=0..1 区块，墙位于 x=2 区块
        assertFalse(RVP_RadarOcclusion.isBlockedBetweenCenters(world.level, radar, target, context));
        assertTrue(world.source.nonLoadingReads > 0, "必须执行真实体素射线而非直接返回假结果");
    }

    @Test
    void serverCacheRefreshesOnlyEveryTenTicks() {
        TestWorld world = TestWorld.create();
        Marker context = new Marker(EntityType.MARKER, RVP_ProjectileSimulationLevel.create(0, null));
        Marker target = new Marker(EntityType.MARKER, context.level());
        target.setPos(300.5, 10.5, 0.5);
        FixedWingVehicle owner = environment(FixedWingVehicle.class);
        write(Entity.class, owner, "level", world.level);
        TestRadar radar = environment(TestRadar.class);
        radar.anchor = new Vec3(0.5, 10.5, 0.5);
        write(PartUnit.class, radar, "vehicle", owner);

        world.stone(40, 10, 0);
        world.level.time = 0;
        assertTrue(RVP_RadarOcclusion.isOccluded(radar, target));
        // 同一 tick 移除墙，缓存尚未到期仍返回旧结果
        world.clearStone(40, 10, 0);
        assertTrue(RVP_RadarOcclusion.isOccluded(radar, target));
        world.level.time = 9;
        assertTrue(RVP_RadarOcclusion.isOccluded(radar, target));
        // 到达重算周期后重新执行射线
        world.level.time = 10;
        assertFalse(RVP_RadarOcclusion.isOccluded(radar, target));
        world.stone(40, 10, 0);
        world.level.time = 20;
        assertTrue(RVP_RadarOcclusion.isOccluded(radar, target));
    }

    private static final class TestRadar extends RadarUnit {
        private Vec3 anchor = Vec3.ZERO;
        private TestRadar() { super(0, null, null); }
        @Override public Vec3 worldRadarPosition() { return anchor; }
        @Override public void setLockedEntity(Entity entity) { write(RadarUnit.class, this, "lockedEntity", entity); }
    }

    private static final class TestWorld {
        private LoadedOnlyLevel level;
        private LoadedOnlySource source;
        private Set<Long> blocks = new HashSet<>();
        private long time;
        private int loadedMaxChunkX = 30;

        private static TestWorld create() {
            TestWorld world = new TestWorld();
            world.level = environment(LoadedOnlyLevel.class);
            world.source = environment(LoadedOnlySource.class);
            world.source.world = world;
            world.level.source = world.source;
            world.level.world = world;
            return world;
        }

        private void stone(int x, int y, int z) {
            blocks.add(BlockPos.asLong(x, y, z));
        }

        private void clearStone(int x, int y, int z) {
            blocks.remove(BlockPos.asLong(x, y, z));
        }

        private BlockState blockAt(BlockPos pos) {
            return blocks.contains(pos.asLong()) ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
        }
    }

    private static final class LoadedOnlyLevel extends ServerLevel {
        private LoadedOnlySource source;
        private TestWorld world;
        private long time;
        private LoadedOnlyLevel() { super(null, null, null, null, null, null, null, false, 0, List.of(), false, null); }
        @Override public ServerChunkCache getChunkSource() { return source; }
        @Override public boolean hasChunkAt(BlockPos pos) { return true; }
        @Override public int getHeight() { return 384; }
        @Override public int getMinBuildHeight() { return -64; }
        @Override public long getGameTime() { return time; }
        @Override public BlockState getBlockState(BlockPos pos) { throw new AssertionError("不应进入 Level.getBlockState 的加载路径"); }
    }

    private static final class LoadedOnlySource extends ServerChunkCache {
        private TestWorld world;
        private LevelChunk view;
        private int nonLoadingReads;
        private LoadedOnlySource() { super(null, null, null, null, null, null, 0, 0, false, null, null, null); }
        @Override public LevelChunk getChunkNow(int x, int z) {
            nonLoadingReads++;
            if (x < 0 || x > world.loadedMaxChunkX || z < -1 || z > 1) return null;
            if (view == null) {
                view = environment(LoadedOnlyChunk.class);
                write(LoadedOnlyChunk.class, view, "world", world);
            }
            return view;
        }
        @Override public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean create) {
            throw new AssertionError("雷达遮挡不得加载区块");
        }
    }

    private static final class LoadedOnlyChunk extends LevelChunk {
        private TestWorld world;
        private LoadedOnlyChunk() { super(null, new ChunkPos(0, 0)); }
        @Override public BlockState getBlockState(BlockPos pos) { return world.blockAt(pos); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
    }
}
