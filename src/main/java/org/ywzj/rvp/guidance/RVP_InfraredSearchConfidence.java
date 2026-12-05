package org.ywzj.rvp.guidance;

/** 被动红外识别公式，距离单位为格、速度单位为格/刻、节流阀用百分数。 */
public final class RVP_InfraredSearchConfidence {
    /** 识别分必须严格超过 50%。 */
    private static final double THRESHOLD = 0.50;
    /** 车体投影达到参考画幅短边的四个百分点时，尺寸项取满。 */
    private static final double FULL_APPARENT_SIZE = 0.04;
    /** 导弹距离项的衰减尺度，避免远距离导弹仅靠可见度和距离出标。 */
    private static final double MISSILE_DISTANCE_FALLOFF = 336.0;

    private RVP_InfraredSearchConfidence() {}

    /** 载具的非可见度部分，由投影尺寸和热量组成。 */
    public static double vehicleBase(double projectedSize, double heat) {
        return 0.30 * unit(projectedSize / FULL_APPARENT_SIZE) + 0.40 * unit(heat);
    }

    /** 非固定翼载具热量随距离衰减，发动机关闭后只保留少量残热。 */
    public static double vehicleHeat(double distance, boolean engineRunning) {
        return unit(1.0 - distance / 640.0) * (engineRunning ? 1.0 : 0.15);
    }

    /** 固定翼热量取自速度和节流阀，实际处于加力时增加热量分。 */
    public static double fixedWingHeat(double speed, double throttle, boolean powered) {
        double airspeedHeat = 0.18 * unit(speed / 3.0);
        if (!powered) return airspeedHeat * 0.15;
        return airspeedHeat + 0.10 * unit(throttle / 100.0) + (throttle > 100.0 ? 0.20 : 0.0);
    }

    /** 导弹的非可见度部分，由平方衰减的距离项和动力段热量组成。 */
    public static double missileBase(double distance, double speed, boolean burning) {
        double proximity = unit(1.0 - distance / MISSILE_DISTANCE_FALLOFF);
        double heat = (0.06 + 0.80 * unit(speed / 5.0)) * (burning ? 1.0 : 0.12);
        return 0.30 * proximity * proximity + 0.40 * heat;
    }

    public static boolean detects(double base, double visibility) {
        return visibility > 0.0 && base + 0.30 * unit(visibility) > THRESHOLD;
    }

    private static double unit(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
