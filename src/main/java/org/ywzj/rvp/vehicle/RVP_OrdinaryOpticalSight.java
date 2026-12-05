package org.ywzj.rvp.vehicle;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 普通过极点观瞄的连续解角；沿用本体武器站、稳定器资格、转速与机械范围。 */
public final class RVP_OrdinaryOpticalSight {
    private RVP_OrdinaryOpticalSight() {}

    /** 只接管明确允许经过竖直方向的普通焦点站，新版连续站仍执行自己的运动。 */
    public static boolean supports(WeaponUnit unit) {
        return unit != null && !(unit instanceof RVP_OpticalWeaponUnit) && unit.withFocusLocker()
                && (unit.xRotMax - unit.xSelfRot > 90 || unit.xRotMin - unit.xSelfRot < -90);
    }

    /** 由既有稳定器读取转发；本体已保存上一刻实际角，重算一次运动以避免重复消耗转速。 */
    public static boolean useBaseStabilizer(WeaponUnit unit, Vec3 worldAim, Vec3 previousWorld) {
        // 调用原有 FCS 判定，非过极点普通站完全保留本体稳定器路径。
        boolean stabilized = unit.withStabilizer() && !RVP_FcsState.isDestroyed(unit);
        if (!supports(unit)) return stabilized;
        // 调用本体请求方向，远离目标时也要把规范角还原为当前机械分支。
        Vec3 nativeRequest = unit.worldVec(unit.getXAimRot(), unit.getYAimRot());
        Vec3 direction = worldDirection(unit, unit.getXAimRot(), unit.getYAimRot());
        // 缓存仍是当前基座下的同一请求时保留精确角；只有方向已变化才使用原世界稳定缓存。
        if (stabilized && unit.getOwner() != null && VectorUtil.angleBetween(worldAim, previousWorld) < Math.PI / 36
                && !worldAim.equals(nativeRequest)) direction = worldAim;
        // 调用连续解角，以真正的上一刻机械姿态选分支，不能以已折叠的世界俯仰作起点。
        Vec2 target = localAngles(unit, direction, unit.xRotO, unit.yRotO);
        unit.setXAimRot(target.x);
        unit.setYAimRot(target.y);
        if (!unit.isDestroyed() && (!unit.needPower || unit.getVehicle().hasPower())) {
            // 调用单次限速，机体补偿与手动追赶共用本刻预算；有限轴不跨止挡取圆周近路。
            float pitch = step(unit.xRotO, target.x, unit.getXRotSpeed(), unit.xRotMin - unit.xSelfRot, unit.xRotMax - unit.xSelfRot);
            float yaw = step(unit.yRotO, target.y, unit.getYRotSpeed(), unit.yRotMin - unit.ySelfRot, unit.yRotMax - unit.ySelfRot);
            unit.setXRot(pitch);
            unit.setYRot(yaw);
            unit.xRotO = pitch - Mth.wrapDegrees(pitch - unit.xRotO);
            unit.yRotO = yaw - Mth.wrapDegrees(yaw - unit.yRotO);
        }
        return false;
    }

    /** 鼠标沿画面轴修改目标，保留普通站的输入幅度；只返回目标，不推进机构或移动相机。 */
    public static Vec2 turn(WeaponUnit unit, Quaterniondc view, double yawInput, double pitchInput) {
        // 调用双精度方向换算保留固定炮口偏角，请求尚未追上时也能继续累加。
        Vec3 requested = worldDirection(unit, unit.getXAimRot() + unit.xBarrelSelfRot, unit.getYAimRot() + unit.yBarrelSelfRot);
        // 调用现有画面轴旋转，过正下方后横移仍沿画面左右，而不是直接加机械偏航。
        var rotation = RVP_OpticalSightMath.turnInView(view, requested,
                yawInput * inputStep(unit.getYRotSpeed(), unit.getYAimRot() - unit.getYRot()),
                pitchInput * inputStep(unit.getXRotSpeed(), unit.getXAimRot() - unit.getXRot()));
        // 调用连续解角，求光轴角时带上炮口偏角，写回机械目标时再扣除。
        Vec2 angles = RVP_OpticalSightMath.localAngles(RVP_OpticalSightMotion.inverse(new Quaterniond(unit.baseRot()),
                        RVP_OpticalSightMath.direction(rotation)),
                unit.getXAimRot() + unit.xBarrelSelfRot, unit.getYAimRot() + unit.yBarrelSelfRot,
                unit.xRotMin - unit.xSelfRot + unit.xBarrelSelfRot, unit.xRotMax - unit.xSelfRot + unit.xBarrelSelfRot,
                unit.yRotMin - unit.ySelfRot + unit.yBarrelSelfRot, unit.yRotMax - unit.ySelfRot + unit.yBarrelSelfRot);
        // 调用同分支周期归位，有限偏航存在合法长路时不得先钳在另一侧止挡。
        return new Vec2(constrain(angles.x - unit.xBarrelSelfRot, unit.xRotMin - unit.xSelfRot, unit.xRotMax - unit.xSelfRot),
                constrain(angles.y - unit.yBarrelSelfRot, unit.yRotMin - unit.ySelfRot, unit.yRotMax - unit.ySelfRot));
    }

    /** 沿用本体基座和两轴顺序，以双精度保留每次小输入，不经过本体三角函数查表。 */
    public static Vec3 worldDirection(WeaponUnit unit, double pitch, double yaw) {
        // 调用已有双精度方向与基座变换，固定炮口偏角由调用方按用途传入。
        return RVP_OpticalSightMotion.transform(new Quaterniond(unit.baseRot()), RVP_OpticalSightMotion.direction(pitch, yaw));
    }

    /** 本体灵敏度方法为私有；此处保留其转速、追赶误差和 0.15 输入系数，不引入新版倍率配置。 */
    private static double inputStep(float speed, float error) {
        if (speed <= 0) return 0;
        float effective = Math.max(speed, 1);
        float tracking = Math.abs(Mth.wrapDegrees(error)) / effective;
        return 0.15F * Math.min(effective / 16, effective / Math.max(tracking * 10, 1));
    }

    /** 将世界方向还原到同一机械分支，保持现有固定偏角与机械限位。 */
    private static Vec2 localAngles(WeaponUnit unit, Vec3 direction, float pitch, float yaw) {
        // 调用本体基座逆变换，再由现有连续算法选择等价角。
        Vec2 angles = RVP_OpticalSightMath.localAngles(RVP_OpticalSightMotion.inverse(new Quaterniond(unit.baseRot()), direction), pitch, yaw,
                unit.xRotMin - unit.xSelfRot, unit.xRotMax - unit.xSelfRot,
                unit.yRotMin - unit.ySelfRot, unit.yRotMax - unit.ySelfRot);
        // 调用同一周期归位，保持机械分支，只选择范围内的等价整圈表示。
        return new Vec2(constrain(angles.x, unit.xRotMin - unit.xSelfRot, unit.xRotMax - unit.xSelfRot),
                constrain(angles.y, unit.yRotMin - unit.ySelfRot, unit.yRotMax - unit.ySelfRot));
    }

    /** 等价角有合法整圈表示时使用它；无合法表示时才落在当前分支的止挡。 */
    private static float constrain(float angle, float min, float max) {
        if (angle >= min && angle <= max) return angle;
        double first = Math.ceil((min - (double) angle) / 360);
        double last = Math.floor((max - (double) angle) / 360);
        return first <= last ? (float) (angle + 360 * Math.max(first, Math.min(0, last))) : Mth.clamp(angle, min, max);
    }

    /** 有限轴沿合法区间前进，无限旋转轴才使用环绕最短路。 */
    private static float step(float current, float target, float speed, float min, float max) {
        float next = max - min < 360 ? Mth.approach(current, target, speed)
                : Mth.wrapDegrees(Mth.approachDegrees(current, target, speed));
        return Mth.clamp(next, min, max);
    }
}
