package org.ywzj.rvp.guidance.loft;

import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AeroSteeringLimits;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_BallisticTrajectoryMath;
import org.ywzj.rvp.weapon.data.RVP_ArcLoftData;

/** 只计算航迹参考点。初始航程决定弧顶，实时目标决定水平方向和终点。 */
public final class RVP_ArcLoftProfile {
    /** 前视最多覆盖初始航程的两成，避免短程时跳过整个上升段。 */
    private static final double MAX_LOOK_AHEAD = 0.20;

    private RVP_ArcLoftProfile() {}

    /** 本刻前视距离（格）。由共用气动模型给出响应路程和当前可用过载对应的转弯半径。 */
    public static double lookAheadDistance(double speed, RVP_AeroSteeringLimits limits) {
        // 沿用 PRESET 的机头响应估计和动压折算，不读取世界或改变弹体姿态。
        double response = RVP_BallisticTrajectoryMath.resolveSteeringResponseTicks(speed, limits);
        double radius = RVP_BallisticTrajectoryMath.resolveTurnRadius(speed, limits);
        return speed * response + radius;
    }

    /** 区分短程直飞与弧线完成后的定点交接，两者的参考坐标都可能等于目标。 */
    public record Reference(/** 本刻转向点，格。 */ Vec3 aim, /** 是否已从弧线交接至终点。 */ boolean endpoint) {}

    public static Reference resolve(Vec3 launch, Vec3 initialTarget, Vec3 position,
                                    Vec3 target, RVP_ArcLoftData config, double lookAheadDistance) {
        double range = initialTarget.subtract(launch).horizontalDistance();
        // 只按初始距离决定是否起弧，近射或水平距离为零时保留原目标。
        if (range == 0 || range < config.getMinLaunchDistance() || config.getHeight() <= 0) {
            return new Reference(target, false);
        }
        double progress = position.subtract(launch).horizontalDistance() / range;
        // 前视点的高度、水平位移及交接使用相同进度，避免只提前某一个轴。
        double ahead = Math.min(MAX_LOOK_AHEAD, lookAheadDistance / range);
        double sample = progress + ahead;
        Vec3 remaining = target.subtract(position);
        if (sample >= 1 || remaining.horizontalDistance() <= range * ahead) return new Reference(target, true);

        // 读取弧顶形状。上升段两端斜率为零，下降段从水平切线逐步下弯。
        double apex = Math.max(launch.y, initialTarget.y) + config.getHeight();
        double ratio = config.getApexRatio();
        double y;
        if (sample < ratio) {
            double u = sample / ratio;
            y = launch.y + (apex - launch.y) * u * u * (3 - 2 * u);
        } else {
            double u = (sample - ratio) / (1 - ratio);
            y = apex + (target.y - apex) * u * u;
        }
        // 按剩余航程比例投向实时目标，换源后也能在前视点到达末端时连续交接。
        double fraction = ahead / (1 - progress);
        Vec3 aim = new Vec3(position.x + remaining.x * fraction, y, position.z + remaining.z * fraction);
        return new Reference(aim, false);
    }
}
