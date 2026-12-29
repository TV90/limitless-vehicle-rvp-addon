package org.ywzj.rvp.vehicle;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.ywzj.rvp.sight.RVP_DynamicPitchLimits;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 普通过极点观瞄的连续解角；沿用本体武器站、稳定器资格、转速与机械范围。 */
public final class RVP_OrdinaryOpticalSight {
    /** 保留请求时的双精度世界方向；弱键不阻止部件卸载，集成服双逻辑线程共用时按操作同步。 */
    private static final Map<WeaponUnit, WorldRequest> WORLD_REQUESTS = Collections.synchronizedMap(new WeakHashMap<>());

    private record WorldRequest(
            /** 最近一次提交给本体的局部目标俯仰，单位度。 */ float pitch,
            /** 最近一次提交给本体的局部目标偏航，单位度。 */ float yaw,
            /** 操作者实体 ID；不保留实体强引用，换操作者后不复用旧请求。 */ int ownerId,
            /** 对应的本体世界缓存，用于识别外部请求变更。 */ Vec3 nativeAim,
            /** 同一请求的双精度机械世界方向，不包含炮口固定偏角。 */ Vec3 preciseAim) {}

    private RVP_OrdinaryOpticalSight() {}

    /** 鼠标提交目标后保存精确世界请求，机体随后转向时不能再退回本体三角查表精度。 */
    public static void rememberRequest(WeaponUnit unit) {
        // 调用既有资格与方向换算，只保留普通观瞄请求，不改实际角或原同步字段。
        if (!supports(unit)) return;
        rememberRequest(unit, unit.worldVec(unit.getXAimRot(), unit.getYAimRot()),
                worldDirection(unit, unit.getXAimRot(), unit.getYAimRot()));
    }

    /** 更新世界缓存对应的角度基准，值对象不得反向强引用弱键部件。 */
    private static void rememberRequest(WeaponUnit unit, Vec3 nativeAim, Vec3 preciseAim) {
        var owner = unit.getOwner();
        WORLD_REQUESTS.put(unit, new WorldRequest(unit.getXAimRot(), unit.getYAimRot(),
                owner == null ? -1 : owner.getId(), nativeAim, preciseAim));
    }

    /** 只接管明确允许经过竖直方向的普通焦点站。 */
    public static boolean supports(WeaponUnit unit) {
        return unit != null && unit.withFocusLocker()
                && (unit.xRotMax - unit.xSelfRot > 90 || unit.xRotMin - unit.xSelfRot < -90);
    }

    /** 固定翼观瞄会话与机构接管共用此资格，不依赖本地玩家或当前是否开镜。 */
    public static boolean supportsAircraft(WeaponUnit unit) {
        // 调用既有过极点资格与本体类型查询；地面、旋翼和无观瞄站仍走原路径。
        return unit != null && unit.getVehicle() instanceof FixedWingVehicle && supports(unit)
                && unit.getOpticalSightType() != null
                && unit.getOpticalSightType() != WeaponUnitData.OpticalSightType.NONE;
    }

    /** 在本体父类写实际角前接管；只有成功处理的固定翼站才跳过本体运动。 */
    public static boolean advanceAircraft(WeaponUnit unit, Vec3 worldAim, Vec3 previousWorld) {
        // 调用双端资格门，开关镜或切换操作者不会改变机构推进者。
        if (!supportsAircraft(unit)) return false;
        // 调用本体实际角入口，保存真正前态，而不是从已经环绕的父类插值角倒推。
        unit.xRotO = unit.getXRot();
        unit.yRotO = unit.getYRot();
        // 调用共用已验收的推进算法与稳定器判定，整个刻只计算和提交一次实际角。
        advance(unit, worldAim, previousWorld, stabilized(unit));
        return true;
    }

    /** 非接管站的原转发；普通过极点站仍可在本体已保存前态后修正结果。 */
    public static boolean useBaseStabilizer(WeaponUnit unit, Vec3 worldAim, Vec3 previousWorld) {
        // 调用共用稳定器判定；不满足过极点条件时让本体继续处理稳定器。
        boolean stabilized = stabilized(unit);
        if (!supports(unit)) {
            // 此处父类已完成本刻转向。非稳定站不会再更新角度，在刷新世界方向前检查抬炮限位。
            if (!stabilized) RVP_DynamicPitchLimits.afterTraverse(unit);
            return stabilized;
        }
        // 调用原修正规则，地面或旋翼等非接管站不改变机械路径。
        advance(unit, worldAim, previousWorld, stabilized);
        return false;
    }

    /** 判定武器站的稳定器是否可用，保持 FCS 失效规则。 */
    private static boolean stabilized(WeaponUnit unit) {
        // 调用本体开关和 RVP 毁伤状态，保持双端一致。
        return unit.withStabilizer() && !RVP_FcsState.isDestroyed(unit);
    }

    /** 使用已经记录的机械前态限速推进，不读可能经过父链推进的当前实际角。 */
    private static void advance(WeaponUnit unit, Vec3 worldAim, Vec3 previousWorld, boolean stabilized) {
        float minPitch = unit.xRotMin - unit.xSelfRot, maxPitch = unit.xRotMax - unit.xSelfRot;
        float minYaw = unit.yRotMin - unit.ySelfRot, maxYaw = unit.yRotMax - unit.ySelfRot;
        // 本体可能已为跨接缝插值把 O 改写一整圈；调用周期归位恢复有限轴的真实前态，无限轴保留接缝表示。
        if (maxPitch - minPitch < 360) unit.xRotO = constrain(unit.xRotO, minPitch, maxPitch);
        if (maxYaw - minYaw < 360) unit.yRotO = constrain(unit.yRotO, minYaw, maxYaw);
        float requestedPitch = unit.getXAimRot();
        float requestedYaw = unit.getYAimRot();
        // 调用本体机械方向缓存检查；实际求解须包含固定炮口偏角，等价光轴才不会换成另一条视线。
        Vec3 nativeRequest = unit.worldVec(requestedPitch, requestedYaw);
        Vec3 preciseRequest = worldDirection(unit, requestedPitch, requestedYaw);
        Vec3 direction = worldDirection(unit, requestedPitch + unit.xBarrelSelfRot, requestedYaw + unit.yBarrelSelfRot);
        Vec3 preciseAim = worldAim;
        var saved = WORLD_REQUESTS.get(unit);
        var owner = unit.getOwner();
        // 优先复用仍有效的精确快照；即使本体查表方向碰撞，也不能把机体转动后的局部方向当作原世界请求。
        if (saved != null && saved.ownerId() == (owner == null ? -1 : owner.getId())
                && saved.pitch() == requestedPitch && saved.yaw() == requestedYaw && saved.nativeAim().equals(worldAim)) {
            preciseAim = saved.preciseAim();
        } else if (worldAim.equals(nativeRequest)) {
            preciseAim = preciseRequest;
        }
        // 只有精确世界方向改变时才补偿；本体缓存相等不足以证明基座和请求都未变化。
        if (stabilized && owner != null && VectorUtil.angleBetween(worldAim, previousWorld) < Math.PI / 36
                && !preciseAim.equals(preciseRequest)) {
            direction = preciseAim;
            if (unit.xBarrelSelfRot != 0 || unit.yBarrelSelfRot != 0) {
                // 本体缓存不含炮口偏角，先沿当前请求分支还原机械角，再补成真实光轴。
                Vec2 cached = RVP_OpticalSightMath.localAngles(RVP_OpticalSightMath.inverse(new Quaterniond(unit.baseRot()), preciseAim),
                        requestedPitch, requestedYaw, unit.xRotMin - unit.xSelfRot, unit.xRotMax - unit.xSelfRot,
                        unit.yRotMin - unit.ySelfRot, unit.yRotMax - unit.ySelfRot);
                requestedYaw = cached.y;
                direction = worldDirection(unit, cached.x + unit.xBarrelSelfRot, cached.y + unit.yBarrelSelfRot);
            }
        }
        // 调用连续解角，以真正的上一刻机械姿态选分支，不能以已折叠的世界俯仰作起点。
        Vec2 target = localAngles(unit, direction, unit.xRotO, unit.yRotO);
        unit.setXAimRot(target.x);
        unit.setYAimRot(target.y);
        if (unit.xBarrelSelfRot != 0 && Math.abs(Mth.wrapDegrees(target.y - requestedYaw)) > 90) {
            // 固定俯仰偏角换支后机械方向已改变；调用本体缓存更新，避免下一刻被旧机械方向拉回。
            unit.updateWorldAimVec();
            worldAim = unit.worldVec(target.x, target.y);
            preciseAim = worldDirection(unit, target.x, target.y);
        }
        float pitch = unit.xRotO, yaw = unit.yRotO;
        if (!unit.isDestroyed() && (!unit.needPower || unit.getVehicle().hasPower())) {
            // 调用单次限速，机体补偿与手动追赶共用本刻预算；有限轴不跨止挡取圆周近路，零速度也从真实前态重算。
            pitch = step(unit.xRotO, target.x, unit.getXRotSpeed(), minPitch, maxPitch);
            yaw = step(unit.yRotO, target.y, unit.getYRotSpeed(), minYaw, maxYaw);
        }
        // 调用本体实际角写入；冻结时同样恢复前态，不能把父链已经 wrap/clamp 的实际角当作静止结果。
        unit.setXRot(pitch);
        unit.setYRot(yaw);
        // 只有无限轴才折回接缝插值；有限轴即使单刻预算超过半圈，也必须保留合法长路的前态。
        if (maxPitch - minPitch >= 360) unit.xRotO = pitch - Mth.wrapDegrees(pitch - unit.xRotO);
        if (maxYaw - minYaw >= 360) unit.yRotO = yaw - Mth.wrapDegrees(yaw - unit.yRotO);
        // 保存补偿后目标角对应的同一世界请求；外部重新写角或更换操作者会使该快照失效。
        rememberRequest(unit, worldAim, preciseAim);
    }

    /** 鼠标沿画面轴修改目标，保留普通站的输入幅度；只返回目标，不推进机构或移动相机。 */
    public static Vec2 turn(WeaponUnit unit, Quaterniondc view, double yawInput, double pitchInput) {
        // 调用同一套已验收解角，普通宿主路径从武器站读请求。
        return turn(unit, view, new Vec2(unit.getXAimRot(), unit.getYAimRot()), yawInput, pitchInput);
    }

    /** 用明确传入的局部请求角（度）续写鼠标目标，不直接推进机构。 */
    public static Vec2 turn(WeaponUnit unit, Quaterniondc view, Vec2 request, double yawInput, double pitchInput) {
        // 调用双精度方向换算保留固定炮口偏角，请求尚未追上时也能继续累加。
        Vec3 requested = worldDirection(unit, request.x + unit.xBarrelSelfRot, request.y + unit.yBarrelSelfRot);
        // 调用现有画面轴旋转，过正下方后横移仍沿画面左右，而不是直接加机械偏航。
        var rotation = RVP_OpticalSightMath.turnInView(view, requested,
                yawInput * inputStep(unit.getYRotSpeed(), request.y - unit.getYRot()),
                pitchInput * inputStep(unit.getXRotSpeed(), request.x - unit.getXRot()));
        // 调用连续解角，求光轴角时带上炮口偏角，写回机械目标时再扣除。
        Vec2 angles = RVP_OpticalSightMath.localAngles(RVP_OpticalSightMath.inverse(new Quaterniond(unit.baseRot()),
                        RVP_OpticalSightMath.direction(rotation)),
                request.x + unit.xBarrelSelfRot, request.y + unit.yBarrelSelfRot,
                unit.xRotMin - unit.xSelfRot + unit.xBarrelSelfRot, unit.xRotMax - unit.xSelfRot + unit.xBarrelSelfRot,
                unit.yRotMin - unit.ySelfRot + unit.yBarrelSelfRot, unit.yRotMax - unit.ySelfRot + unit.yBarrelSelfRot);
        // 调用同分支周期归位，有限偏航存在合法长路时不得先钳在另一侧止挡。
        return new Vec2(constrain(angles.x - unit.xBarrelSelfRot, unit.xRotMin - unit.xSelfRot, unit.xRotMax - unit.xSelfRot),
                constrain(angles.y - unit.yBarrelSelfRot, unit.yRotMin - unit.ySelfRot, unit.yRotMax - unit.ySelfRot));
    }

    /** 沿用本体基座和两轴顺序，以双精度保留每次小输入，不经过本体三角函数查表。 */
    public static Vec3 worldDirection(WeaponUnit unit, double pitch, double yaw) {
        // 调用已有双精度方向与基座变换，固定炮口偏角由调用方按用途传入。
        return RVP_OpticalSightMath.transform(new Quaterniond(unit.baseRot()), RVP_OpticalSightMath.direction(pitch, yaw));
    }

    /** 本体灵敏度方法为私有；此处保留其转速、追赶误差和 0.15 输入系数，不引入新版倍率配置。 */
    private static double inputStep(float speed, float error) {
        if (speed <= 0) return 0;
        float effective = Math.max(speed, 1);
        float tracking = Math.abs(Mth.wrapDegrees(error)) / effective;
        return 0.15F * Math.min(effective / 16, effective / Math.max(tracking * 10, 1));
    }

    /** 将真实光轴还原为机械角；有可达分支时先保留目标，否则维持最近分支的止挡语义。 */
    private static Vec2 localAngles(WeaponUnit unit, Vec3 direction, float pitch, float yaw) {
        float minPitch = unit.xRotMin - unit.xSelfRot;
        float maxPitch = unit.xRotMax - unit.xSelfRot;
        float minYaw = unit.yRotMin - unit.ySelfRot;
        float maxYaw = unit.yRotMax - unit.ySelfRot;
        // 调用现有连续算法比较带偏角的光轴，再扣回机械角；普通鼠标仍单独保留原止挡规则。
        Vec2 optical = RVP_OpticalSightMath.localAngles(RVP_OpticalSightMath.inverse(new Quaterniond(unit.baseRot()), direction),
                pitch + unit.xBarrelSelfRot, yaw + unit.yBarrelSelfRot,
                minPitch + unit.xBarrelSelfRot, maxPitch + unit.xBarrelSelfRot,
                minYaw + unit.yBarrelSelfRot, maxYaw + unit.yBarrelSelfRot);
        Vec2 angles = new Vec2(optical.x - unit.xBarrelSelfRot, optical.y - unit.yBarrelSelfRot);
        if (!reachable(angles.x, minPitch, maxPitch) || !reachable(angles.y, minYaw, maxYaw)) {
            // 最近分支超限时只在另一组角确实可达时换支，不能把本可瞄准的目标夹成错误视线。
            Vec2 other = new Vec2(pitch + Mth.wrapDegrees(180 - optical.x - unit.xBarrelSelfRot - pitch),
                    yaw + Mth.wrapDegrees(optical.y + 180 - unit.yBarrelSelfRot - yaw));
            if (reachable(other.x, minPitch, maxPitch) && reachable(other.y, minYaw, maxYaw)) angles = other;
        }
        // 调用周期归位，有限偏航仍沿合法长路前进；两组都不可达时才夹到原分支止挡。
        return new Vec2(constrain(angles.x, minPitch, maxPitch), constrain(angles.y, minYaw, maxYaw));
    }

    /** 任意整圈等价角能落入范围即视为可达，不把 ±180°接缝误判为止挡。 */
    private static boolean reachable(float angle, float min, float max) {
        return Math.ceil((min - (double) angle) / 360) <= Math.floor((max - (double) angle) / 360);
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
