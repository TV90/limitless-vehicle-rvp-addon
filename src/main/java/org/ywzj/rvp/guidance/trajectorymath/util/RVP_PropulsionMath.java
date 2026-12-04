package org.ywzj.rvp.guidance.trajectorymath.util;

import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.weapon.data.RVP_ProjectileData;

/** RVP 推进弹体的燃烧阶段、推力、质量与速度增量共享计算。 */
public final class RVP_PropulsionMath {

    /** 气动与推力合计限幅后，发动机侧向速度增量的保留比例。 */
    private static final double LATERAL_THRUST_RETENTION = 0.6D;

    /** 工具类不允许实例化。 */
    private RVP_PropulsionMath() {
    }

    /**
     * 当前主发动机或第二脉冲阶段的冻结数据。
     *
     * @param burning 发动机是否在当前 Tick 提供推力
     * @param thrust 当前阶段推力，RVP 游戏单位
     * @param mass 当前阶段质量；推力积分沿用原值，阻力仅在质量小于 1 时换算为千克
     */
    public record MotorState(boolean burning, double thrust, double mass) {
    }

    /** 惯量质量不以“是否正在提供推力”为门控；点火前/无有效发动机保持满载，之后沿用变质量。 */
    public static double resolveAttitudeMass(RVP_ProjectileData data, int motorTick) {
        if (data == null) return 0.0;
        // 调用既有质量和推进资格出口，避免未燃烧时提前扣除燃料。
        if (motorTick < 0) return data.getResolvedMass();
        // 无动力弹体（炸弹等）不受 engine 门控，惯量沿用弹道质量，不能因未开发动机变成 0。
        if (!data.usesPropulsion()) return data.getBallisticDragMass();
        // 调用已有动力解析公式；二脉冲仍使用主燃尽干质量，不需要在此触发点火。
        return resolveMotorState(data, motorTick, false).mass();
    }

    /**
     * 根据点火后的燃烧 Tick 与第二脉冲状态解析当前发动机状态。
     * 主燃烧期使用推力曲线和变质量；第二脉冲与燃尽阶段使用主燃烧结束时的干质量。
     *
     * @param projectileData 当前武器的弹体推进数据
     * @param motorTick 点火后的 Tick；负值表示尚未点火
     * @param secondPulseBurning 调用方按触发时机解析出的第二脉冲燃烧状态
     * @return 当前阶段的推力、质量和燃烧标记；非燃烧阶段推力为 0
     */
    public static MotorState resolveMotorState(RVP_ProjectileData projectileData,
                                               int motorTick, boolean secondPulseBurning) {
        float primaryBurnTime = projectileData.getResolvedMotorBurnTime();
        boolean primaryBurning = motorTick >= 0 && motorTick <= primaryBurnTime;
        if (primaryBurning) {
            // 调用本项目弹体数据解析器：主燃烧期读取曲线推力与当前变质量。
            float thrust = projectileData.resolveThrustAt(motorTick);
            float mass = projectileData.resolveMassAt(motorTick, primaryBurnTime);
            return new MotorState(true, thrust, mass);
        }
        if (secondPulseBurning && projectileData.usesSecondPulse()) {
            // 调用本项目弹体数据解析器：第二脉冲使用配置推力和主燃料燃尽后的干质量。
            float thrust = projectileData.getResolvedSecondPulseThrust();
            float mass = projectileData.resolveMassAt(Math.round(primaryBurnTime), primaryBurnTime);
            return new MotorState(true, thrust, mass);
        }

        // 调用本项目弹体数据解析器：无推力阶段仍返回干质量，供阻力按正确质量计算。
        float dryMass = projectileData.resolveMassAt(Math.round(primaryBurnTime), primaryBurnTime);
        return new MotorState(false, 0.0F, dryMass);
    }

    /**
     * 把 RVP 游戏单位推力换算成单 Tick 加速度。
     *
     * @param thrust 发动机推力，RVP 游戏单位
     * @param mass 弹体质量，RVP 游戏单位
     * @return 加速度，单位格/Tick²；质量下限防止除零
     */
    public static double accelerationPerTick(double thrust, double mass) {
        return thrust / Math.max(mass, 1.0E-6D);
    }

    /**
     * 沿推力方向将发动机加速度积分到速度向量。
     *
     * @param velocity 当前速度，单位格/Tick
     * @param thrustDirection 当前发动机推力方向；非法或零方向时保持原速度
     * @param state 当前发动机推力与质量快照
     * @param tickFraction 本次积分占完整 Tick 的比例
     * @return 施加当前阶段推力后的速度
     */
    public static Vec3 applyThrust(Vec3 velocity, Vec3 thrustDirection,
                                   MotorState state, double tickFraction) {
        if (state == null || !state.burning() || !Double.isFinite(tickFraction) || tickFraction <= 0.0D
                || !Double.isFinite(state.thrust()) || state.thrust() <= 0.0F
                || !Double.isFinite(state.mass()) || state.mass() <= 0.0F
                || thrustDirection == null || !Double.isFinite(thrustDirection.lengthSqr())
                || thrustDirection.lengthSqr() <= 1.0E-12D) {
            return velocity;
        }
        return velocity.add(thrustDirection.normalize().scale(
                accelerationPerTick(state.thrust(), state.mass()) * tickFraction));
    }

    /**
     * 合并气动与推力的侧向变化，限幅后折减有效侧推，再把推力增量写入实际运动速度。
     *
     * @param velocity 运动阶段实际速度，可能已包含风漂等外部变化
     * @param steering 本 Tick 提交的攻角结果及转向预算
     * @param motor 本 Tick 用于实际推进或试算的发动机快照
     * @return 追加受限推力后的速度，燃尽时保持原输入
     */
    public static Vec3 applyAttackAngleThrust(Vec3 velocity, RVP_AttackAngleSolution steering, MotorState motor) {
        Vec3 steered = steering.velocity();
        // 调用既有推力入口，沿用点火、质量、有限值和推力方向校验。
        Vec3 powered = applyThrust(steered, steering.bodyDirection(), motor, 1.0);
        if (powered == steered) return velocity;

        if (Double.isFinite(steering.maxLateralStep())) {
            Vec3 incoming = steering.incomingVelocity();
            Vec3 axis = incoming.scale(1.0 / incoming.length());
            double forwardSpeed = powered.dot(axis);
            Vec3 forward = axis.scale(forwardSpeed);
            Vec3 lateral = powered.subtract(forward);
            double lateralLimit = steering.maxLateralStep();
            // 锥内机头与气动速度均朝前；转角小于 90 度时可从前向速度直接换算侧向上限。
            if (steering.maxTurnRadians() < Math.PI * 0.5) {
                lateralLimit = Math.min(lateralLimit, Math.max(0.0, forwardSpeed) * Math.tan(steering.maxTurnRadians()));
            }
            double lateralSpeed = lateral.length();
            if (lateralSpeed > lateralLimit) {
                powered = forward.add(lateral.scale(lateralLimit / lateralSpeed));
            }
            // 以只追加前向推力的速度为基准，保留气动转向与前向推力。
            Vec3 forwardOnly = steered.add(axis.scale(forwardSpeed - steered.dot(axis)));
            powered = forwardOnly.lerp(powered, LATERAL_THRUST_RETENTION);
        }
        return velocity == steered ? powered : velocity.add(powered.subtract(steered));
    }
}
