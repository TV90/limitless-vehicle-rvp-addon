package org.ywzj.rvp.client.visual;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.ywzj.vehicle.all.AllParticleTypes;
import org.ywzj.vehicle.client.particle.ExplosionParticle;
import org.ywzj.vehicle.client.shader.light.DynamicLightManager;

/** 复用本体 1.0.0 爆炸特效；RVP 武器暂时关闭 MCHR 视觉时走此入口，且 >32 格保持普通爆炸而非核爆。 */
@OnlyIn(Dist.CLIENT)
public final class RVP_BaseExplosionEffect {
    /** 与本体爆炸火球一致的缩放。 */
    private static final float FIREBALL_SCALE = 1.5F;

    private RVP_BaseExplosionEffect() {}

    /** 仅绘制本体普通爆炸闪光和粒子，声音与冲击波震动由 RVP 独立处理。 */
    public static void play(ClientLevel level, Vec3 position, float radius) {
        if (level == null || position == null || !Float.isFinite(radius) || radius <= 0.0F) {
            return;
        }
        double x = position.x;
        double y = position.y;
        double z = position.z;
        // 本体完整入口还会播放通用爆炸音并立即震动，这里只复用闪光与原有粒子分档。
        DynamicLightManager.explosionFlash(position, radius);
        if (radius > 1) {
            spawnFireball(level, x, y, z, radius);
        }
        if (radius > 8) {
            largeExplosionEffect(x, y, z, radius);
        }
        if (radius >= 3) {
            spawnExplosionSmoke(level, x, y, z, radius);
        }
        if (radius > 2 && level.getBlockState(BlockPos.containing(x, y, z)).is(Blocks.WATER)) {
            spawnWaterSplash(level, x, y, z, radius);
        }
    }

    private static void spawnExplosionSmoke(Level level, double x, double y, double z, double radius) {
        double spread = radius * 0.6;
        addParticles(level, ParticleTypes.LARGE_SMOKE, x, y + 0.5, z,
                Math.min(90, (int) radius - 2), spread, 0.5, spread, 0.01);
        if (radius >= 4) {
            addParticlesOnSolid(level, ParticleTypes.CAMPFIRE_COSY_SMOKE, x, y + 0.25, z,
                    Math.min(180, (int) ((radius - 3) * 4)), radius, 0.05, radius, 0);
        }
    }

    private static void largeExplosionEffect(double x, double y, double z, double radius) {
        int layers = Math.min(3, (int) (radius / 8));
        int segments = 24 + (int) (radius * 2);
        spawnExplosionRing(x, y, z, layers, segments, radius * 0.2, 0.5, 0.4,
                8 + (int) (radius / 2), (float) (1 + radius * 0.1), 0.02f, 0f);
    }

    private static void spawnWaterSplash(Level level, double x, double y, double z, float radius) {
        double spread = Math.min(8, radius * 0.25);
        double height = Math.min(16, radius * 0.6);
        int count = (int) Math.min(700, radius * radius);
        addParticles(level, ParticleTypes.CLOUD, x, y + height * 0.5, z, count / 3, spread, height * 0.75, spread, 0.02);
        addParticles(level, ParticleTypes.FALLING_WATER, x, y + height * 0.4, z, count, spread, height, spread, 1);
        addParticles(level, ParticleTypes.BUBBLE_COLUMN_UP, x, y, z, count * 3 / 4, spread * 1.5, spread * 0.25, spread * 1.5, 0.1);
    }

    private static void spawnExplosionRing(double x, double y, double z, int layers, int segments,
                                           double baseSpeed, double baseYOffset, double yStep,
                                           int baseLife, float baseSize,
                                           float vyBase, float gravity) {
        for (int h = 0; h < layers; h++) {
            double waveSpeed = Math.max(0.1, baseSpeed - h * 0.35);
            double yOff = baseYOffset + h * yStep;
            int life = Math.max(8, baseLife - h * 2);
            float size = Math.max(1.0f, baseSize - h * 0.35f);
            for (int i = 0; i < segments; i++) {
                double angle = 2 * Math.PI * i / segments;
                ExplosionParticle.spawn(AllParticleTypes.EXPLOSION_SMOKE.get(), x, y + yOff, z,
                        Math.cos(angle) * waveSpeed, vyBase, Math.sin(angle) * waveSpeed, size, life, gravity);
            }
        }
    }

    private static void spawnFireball(Level level, double x, double y, double z, float radius) {
        var random = level.random;
        float size = FIREBALL_SCALE * Math.min(radius * 0.45f, 2.5f * (float) Math.sqrt(Math.min(radius, 160)));
        int life = 6 + (int) Math.min(32, radius * 1.5f);
        y += size * 0.22;
        ExplosionParticle.spawn(AllParticleTypes.EXPLOSION_BURST.get(), x, y, z, 0, size * 0.065, 0,
                size, life, -0.04f);

        if (radius < 3) {
            return;
        }
        int lobes = Math.min(15, (int) radius - 2);
        double rotation = random.nextDouble() * Math.PI * 2;
        for (int i = 0; i < lobes; i++) {
            double angle = rotation + (i + random.nextDouble() * 0.5) * Math.PI * 2 / lobes;
            double speed = size * (0.12 + random.nextDouble() * 0.1);
            double rise = size * (0.03 + random.nextDouble() * 0.18);
            ExplosionParticle.spawn(AllParticleTypes.EXPLOSION_BURST.get(), x, y, z,
                    Math.cos(angle) * speed, rise, Math.sin(angle) * speed,
                    size * (0.38f + random.nextFloat() * 0.3f), life + random.nextInt(7) - 1, -0.03f);
        }

        if (radius < 5) {
            return;
        }
        int jets = Math.min(16, (int) radius - 3);
        double speedScale = Math.sqrt(size);
        for (int i = 0; i < jets; i++) {
            double angle = rotation + (i + random.nextDouble()) * Math.PI * 2 / jets;
            double elevation = 0.53 + random.nextDouble() * 0.73;
            double speed = speedScale * (0.37 + random.nextDouble() * 0.2);
            double horizontal = Math.cos(elevation) * speed;
            level.addParticle(AllParticleTypes.EXPLOSION_SPLASH.get(), true, x, y, z,
                    Math.cos(angle) * horizontal, Math.sin(elevation) * speed, Math.sin(angle) * horizontal);
        }
    }

    private static void addParticles(Level level, net.minecraft.core.particles.ParticleOptions particle,
                                     double x, double y, double z,
                                     int count, double xSpread, double ySpread, double zSpread, double speed) {
        for (int i = 0; i < count; i++) {
            double ox = (level.random.nextDouble() - 0.5) * 2 * xSpread;
            double oy = (level.random.nextDouble() - 0.5) * 2 * ySpread;
            double oz = (level.random.nextDouble() - 0.5) * 2 * zSpread;
            level.addParticle(particle, true, x + ox, y + oy, z + oz, ox * speed, oy * speed + 0.02, oz * speed);
        }
    }

    private static void addParticlesOnSolid(Level level, net.minecraft.core.particles.ParticleOptions particle,
                                            double x, double y, double z,
                                            int count, double xSpread, double ySpread, double zSpread, double speed) {
        for (int i = 0; i < count; i++) {
            double ox = (level.random.nextDouble() - 0.5) * 2 * xSpread;
            double oy = (level.random.nextDouble() - 0.5) * 2 * ySpread;
            double oz = (level.random.nextDouble() - 0.5) * 2 * zSpread;
            double px = x + ox;
            double py = y + oy;
            double pz = z + oz;
            if (level.getBlockState(BlockPos.containing(px, py, pz).below()).isSolid()) {
                level.addParticle(particle, true, px, py, pz, ox * speed, oy * speed + 0.02, oz * speed);
            }
        }
    }
}
