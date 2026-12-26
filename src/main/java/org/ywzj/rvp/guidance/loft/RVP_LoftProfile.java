package org.ywzj.rvp.guidance.loft;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AeroSteeringLimits;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_BallisticTrajectoryMath;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_PredictiveInterceptMath;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_TargetMotionState;

/** 普通高抛只决定路线权重，不持有目标、弹体或自主捕获时钟。 */
public final class RVP_LoftProfile {
    private RVP_LoftProfile() {}

    /** 普通高抛与捕获交接共用。按真实目标估算退出前剩余刻数，时间限制只能降低距离权重。 */
    public static double resolveWeight(Vec3 position, Vec3 velocity, RVP_TargetMotionState target,
                                       double height, double end, double blend, RVP_AeroSteeringLimits limits) {
        Vec3 delta = target.position().subtract(position);
        double distance = delta.horizontalDistance();
        double speed = velocity.length();
        if (height <= 0 || speed <= 1.0E-6 || distance <= end) return 0;
        // 沿用原距离退坡和非气动配置的行为。
        double route = weight(distance, end, blend, speed, limits);
        if (!limits.enabled()) return route;
        // 与气动前视共用转弯半径和机头响应；零机动能力时不再额外抬升。
        double radius = RVP_BallisticTrajectoryMath.resolveTurnRadius(speed, limits);
        if (!Double.isFinite(radius)) return 0;
        double response = RVP_BallisticTrajectoryMath.resolveSteeringResponseTicks(speed, limits);
        // 只取真实目标的匀速交会时间，避免抬高后的虚拟点反过来延长高抛。
        var intercept = RVP_PredictiveInterceptMath.solve(position, velocity, target.position(), target.velocity());
        double ticks = intercept.timeTicks();
        if (!intercept.usable()) {
            // 无正根时按径向接近率估时；尚未接近时保持距离策略。
            double closing = delta.dot(velocity.subtract(target.velocity()));
            if (closing <= 0) return route;
            ticks = delta.lengthSqr() / closing;
        }
        // 以水平匀速闭合近似扣除退出后的时间。已有高差占一段，额外抬升和回落各占一段。
        double available = ticks * (distance - end) / distance;
        double start = response + heightPathLength(Math.abs(delta.y), radius) / speed;
        double span = 2 * heightPathLength(height, radius) / speed;
        double x = Mth.clamp((available - start) / span, 0.0, 1.0);
        return Math.min(route, x * x * (3 - 2 * x));
    }

    /** 两段反向圆弧跨越高差的路程（格），超过直径的部分按直线延伸。 */
    private static double heightPathLength(double height, double radius) {
        double diameter = 2 * radius;
        return height > diameter ? Math.PI * radius + height - diameter
                : diameter * Math.acos(1 - height / diameter);
    }

    /** 距离单位格，速率单位格/刻。保留配置的退出距离和零过渡硬切语义。 */
    public static double weight(double distance, double end, double blend,
                                double speed, RVP_AeroSteeringLimits limits) {
        double remaining = distance - end;
        if (remaining <= 0) return 0;
        if (blend <= 0 || remaining >= 2 * blend) return 1;

        if (limits.enabled() && speed > 0) {
            // 复用本刻气动前视。平滑压缩到一个原过渡区间以内，短过渡也能随响应变化。
            double lead = RVP_BallisticTrajectoryMath.resolveLoftLookAhead(speed, limits);
            blend += blend / (1 + blend / lead);
        }
        // 提早开始回落，结束位置不变。捕获后的前馈另由交接时钟收回。
        double progress = Mth.clamp(remaining / blend, 0.0, 1.0);
        return progress * progress * (3.0 - 2.0 * progress);
    }
}
