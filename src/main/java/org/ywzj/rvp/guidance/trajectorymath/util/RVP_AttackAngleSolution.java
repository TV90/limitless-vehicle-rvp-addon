package org.ywzj.rvp.guidance.trajectorymath.util;

import net.minecraft.world.phys.Vec3;

/**
 * 单 Tick 准三自由度求解结果；姿态为独立状态，攻角为本次施力前的派生量。
 *
 * @param velocity 法向转向后的速度，单位格/Tick；保持输入速率
 * @param bodyDirection 本 Tick 弹体前向单位向量，供推力、同步和下一 Tick 使用
 * @param attackAngleRadians 本次施力前的总攻角，单位弧度
 * @param loadFactor sin(攻角)/sin(上限) 的饱和值，范围 0～1，供诱导阻力使用
 * @param turnAngleRadians 实际速度方向转角，单位弧度
 * @param state 更新后的双轴姿态与角速度，供下一 Tick 和虚拟化交接使用
 * @param incomingVelocity 施加气动力前的速度，作为动力段横向分量的参考轴
 * @param maxLateralStep 当前可用 G 对应的横向速度增量上限，单位格/Tick
 * @param maxTurnRadians 当前可用 G 和绝对限角共同给出的总航迹转角上限，单位弧度
 */
public record RVP_AttackAngleSolution(Vec3 velocity, Vec3 bodyDirection,
                                     double attackAngleRadians, double loadFactor,
                                     double turnAngleRadians, RVP_AttackAngleState state,
                                     Vec3 incomingVelocity, double maxLateralStep, double maxTurnRadians) {

    /** 合并 G 与绝对限角的法向速度上限，单位格/Tick；PIP 试算与实际推进共用同一饱和边界。 */
    public double lateralLimit(double forwardSpeed) {
        return maxTurnRadians < Math.PI * 0.5
                ? Math.min(maxLateralStep, Math.max(0.0, forwardSpeed) * Math.tan(maxTurnRadians))
                : maxLateralStep;
    }
}
