package org.ywzj.rvp.guidance.loft;

import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.weapon.data.RVP_ArcLoftData;

/** 只计算航迹参考点。初始航程决定弧顶，实时目标决定水平方向和终点。 */
public final class RVP_ArcLoftProfile {
    /** 在初始水平航程上前看一成，避免追踪脚下的曲线点。 */
    private static final double LOOK_AHEAD = 0.1;

    private RVP_ArcLoftProfile() {}

    public static Vec3 resolveAimPoint(Vec3 launch, Vec3 initialTarget, Vec3 position,
                                       Vec3 target, RVP_ArcLoftData config) {
        double range = initialTarget.subtract(launch).horizontalDistance();
        // 只按初始距离决定是否起弧，近射或水平距离为零时保留原目标。
        if (range == 0 || range < config.getMinLaunchDistance() || config.getHeight() <= 0) return target;
        double progress = position.subtract(launch).horizontalDistance() / range;
        double sample = progress + LOOK_AHEAD;
        Vec3 remaining = target.subtract(position);
        if (sample >= 1 || remaining.horizontalDistance() <= range * LOOK_AHEAD) return target;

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
        double fraction = LOOK_AHEAD / (1 - progress);
        return new Vec3(position.x + remaining.x * fraction, y, position.z + remaining.z * fraction);
    }
}
