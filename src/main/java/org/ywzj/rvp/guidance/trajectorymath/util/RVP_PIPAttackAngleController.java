package org.ywzj.rvp.guidance.trajectorymath.util;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * 航迹到机头指令适配器，供 PIP、固定坐标与 PRESET 共用，纯数学、不修改实体。
 * 外环沿用旧航迹响应和 G 预算，内环按同一总开关反解机头执行器，并计入沿机头推力。
 * 不预先扣诱导阻力；正式载荷与姿态只由返回的实际求解结果写回一次。
 */
public final class RVP_PIPAttackAngleController {
    /** 速度、方向和姿态响应的退化阈值。 */
    private static final double EPSILON = 1.0E-8;
    /** 单步攻角反解最多 INVERSE_ITERATIONS 轮，避免热路径随交战距离增长。 */
    private static final int INVERSE_ITERATIONS = 10;
    /** 球面逆响应避开完全反向的数值分支，单位弧度，保留目标所在转弯平面。 */
    private static final double MAX_INPUT_ANGLE = Math.PI - 0.003;

    private RVP_PIPAttackAngleController() { }

    /**
     * 估计攻角双轴执行器在响应受限时需要的目标前视 Tick 数。
     *
     * <p>这不是把有效惯量当作真实刚体参数，而是把已有的姿态响应和质量降阶系数转换为
     * 很小的有限时域补偿；仅在实际 {@link Result#responseLimited()} 时由外层调用，避免
     * 正常状态对恒速 PIP 额外加提前量。</p>
     */
    public static double estimateResponseLeadTicks(Vec3 velocity,
                                                    RVP_AeroSteeringLimits limits,
                                                    double mass) {
        if (!RVP_AttackAngleModel.INERTIA_ENABLED
                || !validDirection(velocity) || limits == null || !limits.attackAngleEnabled()) {
            return 0.0D;
        }
        double response = Mth.clamp(
                RVP_AttackAngleInertiaModel.effectiveResponse(velocity.length(), limits), 0.0D, 1.0D);
        double inertia = RVP_AttackAngleInertiaModel.effectiveInertia(mass);
        return Mth.clamp(1.0D + inertia * (1.0D - response), 0.0D, 3.0D);
    }

    /**
     * @param steering 本 Tick 实际姿态响应与攻角裁决结果，尚未写入实体
     * @param bodyCommand 送入原攻角求解器的机头指令方向
     * @param requestedVelocity 外环希望达到的速度方向及原速率
     * @param predictedVelocity 实际姿态响应后叠加本 Tick 推力的速度；仅供诊断
     * @param requestedTurnRadians 外环裁决后请求的单 Tick 航迹转角，单位弧度
     * @param responseLimited 机头本 Tick 无法到达反解姿态，已按原响应可达范围限幅
     */
    public record Result(RVP_AttackAngleSolution steering, Vec3 bodyCommand,
                         Vec3 requestedVelocity, Vec3 predictedVelocity,
                         double requestedTurnRadians, boolean responseLimited) { }

    /**
     * 反解 PIP 航迹请求；重力和阻力仍由运动阶段处理，本层只补偿控制器与轴向推力。
     *
     * @param velocity 当前速度，格/Tick
     * @param bodyDirection 当前独立机头轴
     * @param desiredDirection PIP 期望航迹方向，不预插值
     * @param limits 本 Tick 与实体共用的气动预算
     * @param motor 本 Tick 已冻结的发动机状态，不得在试算中触发点火或消耗燃料
     * @return 无副作用的单 Tick 实际求解及诊断数据
     */
    public static Result solve(Vec3 velocity, Vec3 bodyDirection, Vec3 desiredDirection,
                               RVP_AeroSteeringLimits limits, RVP_PropulsionMath.MotorState motor) {
        // 调用状态构造器提供零角速度的独立预测入口；连续仿真与实体改用显式状态重载。
        Vec3 body = validDirection(bodyDirection) ? bodyDirection
                : validDirection(velocity) ? velocity : new Vec3(0, 0, 1);
        return solve(velocity, RVP_AttackAngleState.fromDirection(body, 0), desiredDirection,
                limits, motor, motor == null ? 0.0 : motor.mass());
    }

    /** 读取当前角速度及惯量质量的无副作用入口；试算始终从同一个输入状态开始。 */
    public static Result solve(Vec3 velocity, RVP_AttackAngleState state, Vec3 desiredDirection,
            RVP_AeroSteeringLimits limits, RVP_PropulsionMath.MotorState motor, double mass) {
        // 调用原退化路径，保留空方向/零速及攻角关闭时的行为，不先做方向插值。
        if (!validDirection(velocity) || !validDirection(desiredDirection)
                || limits == null || !limits.attackAngleEnabled()) {
            return solveVelocityRequest(velocity, state, desiredDirection, limits, motor, mass);
        }
        // 调用公共反解入口；PIP 与中段追点保留原 turning_factor 外环响应。
        Vec3 request = limits == null || limits.rvpMaxGs() != null ? desiredDirection
                : RVP_TrajectorySteeringMath.applyTurningFactor(
                        velocity, desiredDirection, velocity.length(), limits.turningFactor());
        return solveVelocityRequest(velocity, state, request, limits, motor, mass);
    }

    /**
     * 反解外环已生成的单刻航迹请求，不再重复乘 turning_factor。
     * 固定点末段按剩余交会时间生成请求；气动 G、攻角、质量惯量限制仍在此完整生效。
     */
    public static Result solveVelocityRequest(Vec3 velocity, RVP_AttackAngleState state, Vec3 request,
            RVP_AeroSteeringLimits limits, RVP_PropulsionMath.MotorState motor, double mass) {
        // 调用共同反解，PIP、点制导和独立轨迹试算沿用完整单刻补偿。
        return solveVelocityRequest(velocity, state, request, limits, motor, mass, 1.0);
    }

    /** @param pipResponseWeight 单刻惯量补偿的混合权重，范围 0～1，纯 PPN 为 0。 */
    public static Result solveVelocityRequest(Vec3 velocity, RVP_AttackAngleState state, Vec3 request,
            RVP_AeroSteeringLimits limits, RVP_PropulsionMath.MotorState motor, double mass,
            double pipResponseWeight) {
        // 调用本项目输入判据；非攻角分支不应使用此控制器，坏输入按原求解器安全退化。
        if (!validDirection(velocity) || !validDirection(request)
                || limits == null || !limits.attackAngleEnabled()) {
            var unchanged = RVP_AttackAngleModel.solve(velocity, state, request, limits, mass);
            return new Result(unchanged, unchanged.bodyDirection(), unchanged.velocity(), unchanged.velocity(), 0.0, false);
        }
        double speed = velocity.length();
        Vec3 axis = velocity.normalize();
        // 调用本项目有限方向判据，使控制器和执行器对缺失机头采用同一速度轴回退。
        // 调用双轴状态极点脱离入口：PIP 首次给出水平指令时沿目标水平投影选定转弯平面。
        state = state.sanitized().reanchorPoleYaw(request);
        // 调用本项目气动裁决，仅取得外环目标，不把此速度直接写入实体。
        Vec3 requestedVelocity = RVP_AeroSteeringModel.solve(velocity, request, limits).velocity();
        Vec3 requestedAxis = requestedVelocity.normalize();
        // 调用本项目夹角与确定性球面工具，建立包括反向输入在内的转弯平面。
        double requestedTurn = RVP_BallisticTrajectoryMath.angleBetween(axis, requestedAxis);
        Vec3 tangent = tangentToward(axis, requestedAxis);
        double low = 0.0;
        double high = Math.toRadians(limits.attackAngleLimitDeg());
        if (requestedTurn <= EPSILON) {
            high = 0.0;
        } else {
            for (int iteration = 0; iteration < INVERSE_ITERATIONS; iteration++) {
                double alpha = (low + high) * 0.5;
                // 调用本类方向构造和前向试算，只读取现有模型；不写实体、载荷或发动机状态。
                Vec3 candidate = directionAt(axis, tangent, alpha);
                // 调用指定姿态的气动求解，候选不重复积分机头惯量。
                var settled = RVP_AttackAngleModel.evaluateBody(velocity,
                        RVP_AttackAngleState.fromDirection(candidate, 0), limits);
                // 调用原始沿轴推力与共用预算，先识别合计饱和，避免追逐侧推折减后的角度差。
                Vec3 powered = RVP_PropulsionMath.applyThrust(settled.velocity(), settled.bodyDirection(), motor, 1.0);
                double forward = powered.dot(axis);
                double lateral = powered.subtract(axis.scale(forward)).length();
                boolean saturated = lateral > settled.lateralLimit(forward) + EPSILON;
                // 调用正式推进公式，侧推仍在合计限幅之后按原 0.6 比例保留。
                Vec3 predicted = RVP_PropulsionMath.applyAttackAngleThrust(settled.velocity(), settled, motor);
                double turn = Math.atan2(predicted.dot(tangent), predicted.dot(axis));
                if (turn < requestedTurn && !saturated) low = alpha;
                else high = alpha;
            }
        }
        // 调用本类方向构造，不可达请求停在合计预算首次饱和处，不能继续顶向满攻角。
        Vec3 desiredBody = directionAt(axis, tangent, (low + high) * 0.5);
        Vec3 command;
        if (RVP_AttackAngleModel.INERTIA_ENABLED) {
            // 调用现有惯量响应，按 PIP 权重逐步撤去单刻到位的补偿。
            double response = RVP_AttackAngleInertiaModel.response(speed, limits);
            double gain = Mth.lerp(1.0 - pipResponseWeight, RVP_AttackAngleInertiaModel.rateResponse(mass), 1.0);
            // 调用正式机头转角上限；逆解只能请求本刻舵面可提供的角速度，不能靠放大指令穿透限幅。
            double maxTurn = RVP_AttackAngleInertiaModel.maxTurnDeg(speed, limits);
            // 调用与前向执行器相同的等价角选择，保证跨极点时逆解与正式推进方向一致。
            var target = state.nearestRotation(desiredBody);
            double pitchStep = target.pitchDeg() - state.pitchDeg();
            double yawStep = Mth.wrapDegrees(target.yawDeg() - state.yawDeg());
            double pitchTargetRate = Mth.clamp(
                    (pitchStep - (1.0 - gain) * state.pitchRateDeg()) / gain, -maxTurn, maxTurn);
            double yawTargetRate = Mth.clamp(
                    (yawStep - (1.0 - gain) * state.yawRateDeg()) / gain, -maxTurn, maxTurn);
            double pitchCommand = response <= EPSILON ? state.pitchDeg() : state.pitchDeg() + pitchTargetRate / response;
            double yawCommand = response <= EPSILON ? state.yawDeg() : state.yawDeg() + yawTargetRate / response;
            // 两轴逆解只提供指令，不绕过攻角锥或把过大的偏航误差环绕成反向指令。
            command = new RVP_AttackAngleState(state.pitchDeg()
                    + Mth.clamp(pitchCommand - state.pitchDeg(), -179.9, 179.9),
                    state.yawDeg() + Mth.clamp(yawCommand - state.yawDeg(), -179.9, 179.9), 0, 0).direction();
        } else {
            // 调用无惯量模型的响应与夹角公式，恢复球面逆响应，不读取旧角速度或质量。
            Vec3 body = state.direction();
            double response = RVP_AttackAngleModel.bodyResponse(limits);
            double bodyStep = RVP_BallisticTrajectoryMath.angleBetween(body, desiredBody);
            // 调用确定性转弯平面构造，超出单刻机头响应能力时只提交可达的有界指令。
            command = response <= EPSILON ? body : directionAt(body, tangentToward(body, desiredBody),
                    Math.min(bodyStep / response, MAX_INPUT_ANGLE));
        }
        // 调用真实攻角模型，以当前机头执行一次实际响应；与上面假定已达姿态的试算区分。
        var steering = RVP_AttackAngleModel.solve(velocity, state, command, limits, mass);
        if (pipResponseWeight > 0.0) {
            // 调用锥边试算补足 PIP 的单刻响应，随接管收回指令，避免绕开 PPN 的惯量过渡。
            Vec3 saturatedCommand = directionAt(axis, tangent, Math.toRadians(limits.attackAngleLimitDeg()));
            if (pipResponseWeight < 1.0) {
                saturatedCommand = RVP_BallisticTrajectoryMath.slerpDirection(command, saturatedCommand, pipResponseWeight);
            }
            var saturated = RVP_AttackAngleModel.solve(velocity, state, saturatedCommand, limits, mass);
            if (RVP_BallisticTrajectoryMath.angleBetween(saturated.bodyDirection(), desiredBody)
                    < RVP_BallisticTrajectoryMath.angleBetween(steering.bodyDirection(), desiredBody)) {
                command = saturatedCommand;
                steering = saturated;
            }
        }
        // 调用实际姿态误差判据标记不可达请求，不能把理想反解当作已实现的转弯。
        boolean limited = RVP_BallisticTrajectoryMath.angleBetween(steering.bodyDirection(), desiredBody) > 1.0E-4;
        // 调用本项目共用推进工具，预测限幅后的实际速度，不提前向实体施加推力。
        Vec3 predicted = RVP_PropulsionMath.applyAttackAngleThrust(steering.velocity(), steering, motor);
        return new Result(steering, command, requestedVelocity, predicted, requestedTurn, limited);
    }

    /** 构造单位轴向与单位切向平面中的方向，支持有界外推而非只做内插。 */
    private static Vec3 directionAt(Vec3 axis, Vec3 tangent, double angle) {
        return axis.scale(Math.cos(angle)).add(tangent.scale(Math.sin(angle))).normalize();
    }

    /** 共线/反向时复用已有 slerp 的确定性转向平面，避免除以零或随机翻面。 */
    private static Vec3 tangentToward(Vec3 axis, Vec3 desired) {
        Vec3 tangent = desired.subtract(axis.scale(Mth.clamp(axis.dot(desired), -1.0, 1.0)));
        if (tangent.lengthSqr() > EPSILON * EPSILON) return tangent.normalize();
        // 调用本项目反向球面插值，得到确定性的正交方向。
        return RVP_BallisticTrajectoryMath.slerpDirection(axis, axis.reverse(), 0.5);
    }

    /** 与攻角模型一致的有效非零方向判据。 */
    private static boolean validDirection(Vec3 value) {
        // 调用本项目有限值检查，拒绝 NaN/Infinity。
        return value != null && RVP_BallisticTrajectoryMath.isFinite(value)
                && value.lengthSqr() > EPSILON * EPSILON;
    }
}
