package org.ywzj.rvp.client.state;

import net.minecraft.util.Mth;
import net.minecraftforge.client.event.ViewportEvent;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.ywzj.rvp.event.RVP_TurretTraverseHandler;
import org.ywzj.rvp.vehicle.RVP_OpticalSightMath;
import org.ywzj.vehicle.client.handler.FirstPersonHandler;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 普通站按实际机械姿态生成连续画面横轴；不推进机构，不保存或限制焦点请求。 */
final class RVP_OrdinarySightView {
    /** 当前观瞄站，换站后不继承旧站的画面横轴。 */
    private WeaponUnit station;
    /** 开镜时完整基座的逆旋转；同一会话不随当前机体、父站或鼠标路径改变。 */
    private Quaterniond referenceBaseInverse;
    /** 开镜光轴在固定开镜基座系中的偏航零位，单位度。 */
    private float yawReference;
    /** 上一次渲染使用的连续三轴表示，只用于避免等价角跳支。 */
    private RVP_OpticalSightMath.Angles rendered;

    /** 离开观瞄或世界后释放站引用与横轴。 */
    void clear() { station = null; referenceBaseInverse = null; yawReference = 0; rendered = null; }

    /** 本体更新之后修正其两帧逻辑相机，玩家射线和后续相机插值读取同一姿态。 */
    void update(LocalVehiclePlayer local, WeaponUnit unit) {
        // 调用与画面、鼠标相同的固定参考求解，两帧都由实际机构重新计算。
        var before = RVP_OpticalSightMath.cameraAngles(new Quaternionf(rotation(unit, 0)), rendered);
        var after = RVP_OpticalSightMath.cameraAngles(new Quaternionf(rotation(unit, 1)), before);
        local.cameraAimRotXO = before.pitch(); local.cameraAimRotYO = before.yaw(); local.cameraAimRotZO = before.roll();
        local.cameraAimRotX = after.pitch(); local.cameraAimRotY = after.yaw(); local.cameraAimRotZ = after.roll();
        local.getPlayer().setXRot(after.pitch()); local.getPlayer().setYRot(after.yaw());
    }

    /** 鼠标与画面共用的插值姿态；渲染重复读取不改变逻辑状态。 */
    Quaterniond rotation(WeaponUnit unit, float partial) {
        ensure(unit);
        Quaterniond actual = actual(unit, partial);
        if (!unit.withStabilizer()) return actual;
        // 在固定开镜基座中读取实际完整姿态；机体运动已被机构抵消时，不得再按机械偏航重复补偿。
        Quaterniond relative = new Quaterniond(referenceBaseInverse).mul(actual).normalize();
        Vector3d right = relative.transform(new Vector3d(1, 0, 0));
        Vector3d forward = relative.transform(new Vector3d(0, 0, 1));
        double yaw = Mth.wrapDegrees(Math.toDegrees(Math.atan2(right.z, right.x)) - yawReference);
        // 相对右轴偏航折返为周期量，整圈闭合；静止基座时前轴 Y 分量正好为 -sin(机构光轴俯仰)。
        double foldedYaw = Math.copySign(Math.min(Math.abs(yaw), 180 - Math.abs(yaw)), yaw);
        // 右轴接近固定基座的竖直方向时，正交前轴的 Y 分量同时趋零，避免投影偏航奇点造成滚屏。
        // 只绕实际光轴转动，视线、限位与机构转速均保持原值，不累乘历史姿态。
        return actual.rotateZ(Math.toRadians(forward.y * foldedYaw));
    }

    /** 在焦点相机与震屏之前修正普通站基础画面；焦点仍由原入口覆盖。 */
    void apply(WeaponUnit unit, ViewportEvent.ComputeCameraAngles event) {
        // 调用输入共用姿态与连续拆角，绕过本体渲染相机在极点处再次拆角的误差。
        rendered = RVP_OpticalSightMath.cameraAngles(new Quaternionf(rotation(unit, (float) event.getPartialTick())), rendered);
        event.setPitch(rendered.pitch()); event.setYaw(rendered.yaw()); event.setRoll(rendered.roll());
        FirstPersonHandler.zRot = rendered.roll();
    }

    /** 首帧直接从本体基座和真实机械角初始化，不能继承本体已翻转的横滚。 */
    private void ensure(WeaponUnit unit) {
        if (station == unit) return;
        clear();
        station = unit;
        // 调用与实际机构相同的完整基座采样，固定参考不跟随下一刻机体或父站转动。
        referenceBaseInverse = base(unit, 1).invert();
        yawReference = unit.getYRot() + unit.yBarrelSelfRot;
    }

    /** 与模型共用基座、父级插值和炮口固定偏角，用同一份完整姿态生成三轴。 */
    private static Quaterniond actual(WeaponUnit unit, float partial) {
        // 调用统一基座采样后叠加实际机构与炮口固定偏角。
        return base(unit, partial).rotateY(Math.toRadians(-unit.getViewYRot(partial) - unit.yBarrelSelfRot))
                .rotateX(Math.toRadians(unit.getViewXRot(partial) + unit.xBarrelSelfRot));
    }

    /** 开镜参考与实际相机共用完整基座，包含机体、结构固定偏角和父级插值。 */
    private static Quaterniond base(WeaponUnit unit, float partial) {
        // 调用现有父级与机体插值；载具尚未绑定时回退本体基座。
        return new Quaterniond(unit.getVehicle() == null ? unit.baseRot() : RVP_TurretTraverseHandler.sightBaseRotation(unit, partial));
    }
}
