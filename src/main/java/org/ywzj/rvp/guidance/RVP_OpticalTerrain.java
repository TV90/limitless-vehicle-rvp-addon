package org.ywzj.rvp.guidance;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.server.hitl.RVP_HitlRadioPath;

import java.lang.reflect.Method;
import java.util.Optional;

/** 图像制导仅在服务端真实方块缺失时查询本机远景；不从客户端接收地形或通视结论。 */
public final class RVP_OpticalTerrain {
    /** 可选服务端接口只查找一次，未安装时未知区段仍不可见。 */
    private static final Method TERRAIN = terrain();

    private RVP_OpticalTerrain() {}

    private static Method terrain() {
        try {
            Class<?> api = Class.forName("top.tv90.worldmotion.OpticalTerrain", false, RVP_OpticalTerrain.class.getClassLoader());
            return api.getMethod("firstHit", ServerLevel.class, Vec3.class, Vec3.class);
        } catch (ClassNotFoundException | NoSuchMethodException absent) {
            return null;
        }
    }

    /** null 表示无覆盖；空 Optional 才表示已有远景确认无遮挡。 */
    @Nullable
    @SuppressWarnings("unchecked")
    private static Optional<Vec3> missingHit(ServerLevel level, Vec3 from, Vec3 to) {
        if (TERRAIN == null) return null;
        try {
            return (Optional<Vec3>) TERRAIN.invoke(null, level, from, to);
        } catch (ReflectiveOperationException unavailable) {
            return null;
        }
    }

    /** 已加载区段存在遮挡时直接失败。未知区段只让服务端远景补测。 */
    public static boolean clear(ServerLevel level, Entity seeker, Vec3 from, Vec3 to) {
        // 与原有遮挡检查使用相同的方块轮廓，不触发加载，也不更改手动遥控弹的无线电策略。
        var result = RVP_HitlRadioPath.check(level, seeker, from, to);
        if (result != RVP_HitlRadioPath.Result.UNKNOWN) return result == RVP_HitlRadioPath.Result.CLEAR;
        var hit = missingHit(level, from, to);
        return hit != null && hit.isEmpty();
    }

    /** 锁地只承认射线上首个真实或远景表面，沿用原有 0.12 格的表面容差。 */
    @Nullable
    static Vec3 ground(ServerLevel level, Entity seeker, Vec3 origin, Vec3 hint) {
        Vec3 end = hint.add(hint.subtract(origin).normalize().scale(0.12));
        // 从瞄具开始检查，不能只在客户端给出的末端做一次短射线。
        var path = RVP_HitlRadioPath.trace(level, seeker, origin, end);
        Vec3 point = path.hit();
        if (path.missing()) {
            var fallback = missingHit(level, origin, point == null ? end : point);
            if (fallback == null) return null;
            if (fallback.isPresent() && (point == null || origin.distanceToSqr(fallback.get()) < origin.distanceToSqr(point))) {
                point = fallback.get();
            }
        }
        return point != null && point.distanceToSqr(hint) <= 0.12 * 0.12 ? point : null;
    }
}
