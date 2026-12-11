package org.ywzj.rvp.client.visual;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.ywzj.vehicle.particle.SmokeCloudOption;

/** 沿已加载地表扩张的核爆烟尘前缘，外缘烟环交由本体粒子自行淡出。 */
final class RVP_NuclearGroundWave {
    /** 扩张时间，单位刻。 */
    static final int SPREAD_TICKS = 44;
    /** 分批采样地表的时间间隔，单位刻。 */
    private static final int SAMPLE_INTERVAL = 4;
    /** 完成扩张后外缘烟环的寿命，单位刻。 */
    private static final int DUST_RING_LIFETIME = 400;

    /** 用于采样客户端已加载的地面和创建烟云。 */
    private final ClientLevel level;
    /** 爆心的世界坐标，水平分量作为烟环中心。 */
    private final Vec3 center;
    /** 地面波扩张的最大视觉半径，单位格。 */
    private final float maximumRadius;
    /** 已应用客户端粒子选项的密度倍率。 */
    private final float density;
    /** 相对于事件时间的地面波开始时刻，空爆给下方地面留下短暂延迟。 */
    private final int startAge;
    /** 让不同位置连续爆炸的烟环粒子不固定在同一批角度。 */
    private final double phase;

    RVP_NuclearGroundWave(ClientLevel level, Vec3 center, float maximumRadius, float density, long seed) {
        this.level = level;
        this.center = center;
        this.maximumRadius = maximumRadius;
        this.density = density;
        phase = RandomSource.create(seed).nextDouble() * Math.PI * 2.0D;
        // 调用地表采样，空爆时先让波面到达爆心下方的地面。
        int surfaceY = groundY(center.x, center.z);
        startAge = surfaceY == level.getMinBuildHeight()
                ? 0 : Mth.clamp(Mth.ceil((center.y - surfaceY) / 2.25D), 0, 80);
    }

    void tick(int age) {
        int elapsed = age - startAge;
        if (density <= 0.0F || elapsed < SAMPLE_INTERVAL || elapsed > SPREAD_TICKS
                || elapsed % SAMPLE_INTERVAL != 0) {
            return;
        }
        boolean settled = elapsed == SPREAD_TICKS;
        float radius = radiusAt(maximumRadius, elapsed);
        float speed = (radiusAt(maximumRadius, elapsed + SAMPLE_INTERVAL) - radius) / SAMPLE_INTERVAL;
        // 前缘用短寿烟尘显示传播，最后一道暗环逐渐稀释。
        emitRing(radius, speed, settled);
    }

    boolean isFinished(int age) {
        return density <= 0.0F || age > startAge + SPREAD_TICKS;
    }

    /** 仅计算游戏烟环的位置，先快速扩张，再逐渐减速停在设定范围。 */
    static float radiusAt(float maximumRadius, int elapsed) {
        float remaining = 1.0F - Mth.clamp((float) elapsed / SPREAD_TICKS, 0.0F, 1.0F);
        return maximumRadius * (1.0F - remaining * remaining * remaining);
    }

    private void emitRing(float radius, float speed, boolean settled) {
        int segmentBudget = settled ? 260 : 112;
        int segments = Math.round(segmentBudget * Mth.lerp(density, 0.5F, 1.0F));
        float spacing = (float) (2.0D * Math.PI * radius / segments);
        float spriteSize = Mth.clamp(spacing * 0.7F, 1.35F, 7.5F);
        // 使用原爆炸烟雾粒子，快速前缘和持续暗色烟带分别渐隐。
        var smoke = settled
                ? new SmokeCloudOption(0.085F, 0.075F, 0.068F, 0.02F, 0.02F, 0.02F,
                        0.86F, DUST_RING_LIFETIME, spriteSize, spriteSize * 1.6F, -0.001F)
                : new SmokeCloudOption(0.28F, 0.26F, 0.23F, 0.11F, 0.09F, 0.08F,
                        0.74F, 15, spriteSize, spriteSize * 1.3F, -0.001F);
        for (int segment = 0; segment < segments; segment++) {
            double angle = phase + 2.0D * Math.PI * segment / segments;
            double dx = Math.cos(angle);
            double dz = Math.sin(angle);
            double x = center.x + dx * radius;
            double z = center.z + dz * radius;
            // 调用当前列的地表高度，确保烟环在斜坡及爆坑外沿可见。
            int y = groundY(x, z);
            if (y != level.getMinBuildHeight()) {
                level.addParticle(smoke, true, x, y + 0.5D, z, dx * speed * 0.32D,
                        settled ? 0.012D : 0.06D, dz * speed * 0.32D);
            }
        }
    }

    private int groundY(double x, double z) {
        BlockPos sample = BlockPos.containing(x, center.y, z);
        // 只读取已经加载的高度图，空列及未到达的区块均没有地面烟尘。
        return level.hasChunkAt(sample)
                ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sample.getX(), sample.getZ())
                : level.getMinBuildHeight();
    }
}
