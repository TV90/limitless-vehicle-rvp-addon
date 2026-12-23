package org.ywzj.rvp.client.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.CampfireSmokeParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

/** 沿用原版烟的寿命、扩散、浮力和淡出，只省去已知全空路径的碰撞枚举。 */
final class RVP_CampfireSmoke extends CampfireSmokeParticle {
    RVP_CampfireSmoke(ClientLevel level, double x, double y, double z, double vx, double vy, double vz,
                      boolean signal, SpriteSet sprites) {
        super(level, x, y, z, vx, vy, vz, signal);
        setAlpha(signal ? .95f : .9f);
        pickSprite(sprites);
    }

    @Override public void move(double dx, double dy, double dz) {
        // 只有原版会做碰撞的小步移动才值得提前检查。未知区块和靠近方块的路径一律回退。
        if (!hasPhysics || dx*dx+dy*dy+dz*dz > 1 || !clear(getBoundingBox(), dx, dy, dz)) {
            super.move(dx, dy, dz);
            return;
        }
        hasPhysics = false;
        try {
            super.move(dx, dy, dz);
        } finally {
            hasPhysics = true;
        }
    }

    private boolean clear(AABB box, double dx, double dy, double dz) {
        int x0 = low(box.minX, dx), x1 = high(box.maxX, dx);
        int z0 = low(box.minZ, dz), z1 = high(box.maxZ, dz);
        int y0 = low(box.minY, dy), y1 = high(box.maxY, dy);
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
            for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                if (chunk == null) return false;
                int start = Math.max(y0 >> 4, level.getMinSection());
                int end = Math.min(y1 >> 4, level.getMaxSection() - 1);
                for (int cy = start; cy <= end; cy++) {
                    LevelChunkSection section = chunk.getSection(cy - level.getMinSection());
                    if (section.hasOnlyAir()) continue;
                    // 同区段有地形时，只检查扫掠范围内的格子，遇到非空气交还原版。
                    if (!airBox(section, x0 - (cx << 4), y0 - (cy << 4), z0 - (cz << 4),
                            x1 - (cx << 4), y1 - (cy << 4), z1 - (cz << 4))) return false;
                }
            }
        }
        return true;
    }

    private static boolean airBox(LevelChunkSection section, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int y = Math.max(0, y0); y <= Math.min(15, y1); y++) {
            for (int z = Math.max(0, z0); z <= Math.min(15, z1); z++) {
                for (int x = Math.max(0, x0); x <= Math.min(15, x1); x++) {
                    if (!section.getBlockState(x, y, z).isAir()) return false;
                }
            }
        }
        return true;
    }

    // 与 BlockCollisions 的扫掠范围一致，额外一格覆盖相邻伸出的碰撞箱。
    static int low(double min, double delta) {
        return (int)Math.floor(min + Math.min(0, delta) - 1e-7) - 1;
    }

    static int high(double max, double delta) {
        return (int)Math.floor(max + Math.max(0, delta) + 1e-7) + 1;
    }
}
