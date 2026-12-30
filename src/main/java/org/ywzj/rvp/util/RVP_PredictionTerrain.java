package org.ywzj.rvp.util;

import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.weapon.RVP_RocketBallistics;

import java.util.function.BiFunction;
import java.util.function.Predicate;

/** 客户端预览用的缺块地形。专服不安装回调，单机服务端也不得使用客户端远景。 */
public final class RVP_PredictionTerrain {
    private static RVP_PredictionTerrain client;
    private final Predicate<Level> active;
    private final BiFunction<Vec3, Vec3, Vec3> ray;
    private final RVP_RocketBallistics.TerrainHeightResolver surface;

    private RVP_PredictionTerrain(Predicate<Level> active, BiFunction<Vec3, Vec3, Vec3> ray,
                                  RVP_RocketBallistics.TerrainHeightResolver surface) {
        this.active = active;
        this.ray = ray;
        this.surface = surface;
    }

    public static void install(Predicate<Level> active, BiFunction<Vec3, Vec3, Vec3> ray,
                               RVP_RocketBallistics.TerrainHeightResolver surface) {
        client = new RVP_PredictionTerrain(active, ray, surface);
    }

    @Nullable
    public static RVP_PredictionTerrain forLevel(Level level) {
        return level.isClientSide() && client != null && client.active.test(level) ? client : null;
    }

    /** 高空段和同一区块内的实景段直接跳过。跨多个区块时不能只看两端。 */
    public boolean needsTrace(Level level, Vec3 from, Vec3 to) {
        if (Math.min(from.y, to.y) > level.getMaxBuildHeight()
                || Math.max(from.y, to.y) < level.getMinBuildHeight()) return false;
        int x = Mth.floor(from.x) >> 4, z = Mth.floor(from.z) >> 4;
        int x1 = Mth.floor(to.x) >> 4, z1 = Mth.floor(to.z) >> 4;
        int span = Math.abs(x1 - x) + Math.abs(z1 - z);
        return span > 1 || !level.getChunkSource().hasChunk(x, z)
                || span == 1 && !level.getChunkSource().hasChunk(x1, z1);
    }

    /** 只补测原生命中点之前的缺块；交界面同距时保留实景结果。 */
    @Nullable
    public Vec3 impact(Level level, Vec3 from, Vec3 to, @Nullable Vec3 nativeHit) {
        Vec3 end = nativeHit == null ? to : nativeHit;
        if (!needsTrace(level, from, end)) return nativeHit;
        Vec3 hit = ray.apply(from, end);
        return hit != null && (nativeHit == null || from.distanceToSqr(hit) < from.distanceToSqr(nativeHit))
                ? hit : nativeHit;
    }

    /** 已有真实区块或远景网格的列，不再用陈旧高度缓存或目标平面拦截弹道。 */
    public boolean hasTerrain(Level level, Vec3 point) {
        int x = Mth.floor(point.x), z = Mth.floor(point.z);
        return level.getChunkSource().hasChunk(x >> 4, z >> 4) || surface.resolve(x, z) != null;
    }
}
