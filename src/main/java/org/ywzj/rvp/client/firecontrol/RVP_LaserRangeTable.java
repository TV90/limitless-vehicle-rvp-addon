package org.ywzj.rvp.client.firecontrol;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/** 一次测距的距离、装表角和延迟结果。角度计算使用本体武器站的局部坐标。 */
final class RVP_LaserRangeTable {
    static final String NO_RANGE = "---";
    private static final int RESULT_DELAY_TICKS = 10;
    private static final int COINCIDENCE_TICKS = 4 * 20;

    record Result(double distance, float elevation) {
        static final Result MISS = new Result(Double.NaN, 0);
    }

    record Limits(float pitchMin, float pitchMax, float yawMin, float yawMax) {
        Vec2 clamp(Vec2 angles) {
            return new Vec2(Mth.clamp(Mth.wrapDegrees(angles.x), pitchMin, pitchMax),
                    Mth.clamp(Mth.wrapDegrees(angles.y), yawMin, yawMax));
        }
    }

    record Order(Vec2 aim, float appliedElevation) {}

    private Result result = Result.MISS;
    @Nullable private Result pending;
    private long readyAt;

    void request(Result measured, long gameTime) {
        pending = measured;
        readyAt = gameTime + RESULT_DELAY_TICKS;
    }

    /** 合像读数和装表量在同一刻生效，未命中也要等满四秒。 */
    void requestCoincidence(Result measured, long gameTime) {
        pending = measured;
        readyAt = gameTime + COINCIDENCE_TICKS;
    }

    int remainingTicks(long gameTime) {
        return pending == null ? 0 : (int) Math.max(0, readyAt - gameTime);
    }

    boolean advance(long gameTime, boolean fcsAvailable) {
        if (!fcsAvailable) {
            pending = null;
            return false;
        }
        if (pending == null || gameTime < readyAt) {
            return false;
        }
        result = pending;
        pending = null;
        return true;
    }

    void clear() {
        pending = null;
        result = Result.MISS;
    }

    boolean hasMeasurement() {
        return Double.isFinite(result.distance());
    }

    double measuredDistance() {
        return result.distance();
    }

    String rangeText() {
        return hasMeasurement() ? Math.round(result.distance()) + " m" : NO_RANGE;
    }

    /** 撤回上次实际写入的偏置，取得带有本帧玩家姿态变化的准星方向。 */
    static Vec2 sightFrom(Vec2 aim, float appliedElevation) {
        return new Vec2(Mth.wrapDegrees(aim.x - appliedElevation), Mth.wrapDegrees(aim.y));
    }

    Order order(Vec2 sight, Limits limits) {
        Vec2 reference = limits.clamp(sight);
        Vec2 aim = limits.clamp(new Vec2(reference.x + result.elevation(), reference.y));
        return new Order(aim, Mth.wrapDegrees(aim.x - reference.x));
    }

    static String elevationText(float appliedPitch) {
        int tenths = Math.round(-appliedPitch * 10.0f);
        return tenths == 0 ? "0.0°" : String.format(Locale.ROOT, "%+.1f°", tenths / 10.0f);
    }
}
