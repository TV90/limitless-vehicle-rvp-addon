package org.ywzj.rvp.radar;

import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.function.BooleanSupplier;

import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.environment;

/** 只提供客户端区块缓存的命中状态与一张高度图，雷达仍调用生产查询。 */
public final class RVP_RadarTestChunkCache extends ClientChunkCache {
    private BooleanSupplier loaded;
    private TestChunk chunk;

    private RVP_RadarTestChunkCache() {
        super(null, 2);
    }

    public static RVP_RadarTestChunkCache create(BooleanSupplier loaded, int firstFreeY) {
        RVP_RadarTestChunkCache cache = environment(RVP_RadarTestChunkCache.class);
        cache.loaded = loaded;
        cache.chunk = environment(TestChunk.class);
        cache.chunk.topBlockY = firstFreeY - 1;
        return cache;
    }

    @Override public LevelChunk getChunkNow(int x, int z) {
        return loaded.getAsBoolean() ? chunk : null;
    }

    private static final class TestChunk extends LevelChunk {
        private int topBlockY;

        private TestChunk() {
            super(null, new ChunkPos(0, 0));
        }

        @Override public int getHeight(Heightmap.Types type, int x, int z) {
            return topBlockY;
        }
    }
}
