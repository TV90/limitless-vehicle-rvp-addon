package org.ywzj.rvp.client.state;

import net.minecraft.util.Mth;
import net.minecraftforge.client.event.ViewportEvent;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.ywzj.rvp.event.RVP_TurretTraverseHandler;
import org.ywzj.rvp.vehicle.RVP_OpticalSightMath;
import org.ywzj.vehicle.client.handler.FirstPersonHandler;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 普通站按实际机械姿态生成连续画面横轴；不推进机构，不保存或限制焦点请求。 */
final class RVP_OrdinarySightView {
    /** 当前观瞄站，换站后不继承旧站的画面横轴。 */
    private WeaponUnit station;
    /** 开镜光轴的局部偏航零位，单位度；同一会话不随鼠标转动路径改变。 */
    private float yawReference;
    /** 上一次渲染使用的连续三轴表示，只用于避免等价角跳支。 */
    private RVP_OpticalSightMath.Angles rendered;

    /** 离开观瞄或世界后释放站引用与横轴。 */
    void clear() { station = null; yawReference = 0; rendered = null; }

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
        // 相对偏航折返为周期补偿量；±180°接缝归零，整圈后不会留下 sin(pitch)×360° 的残量。
        double yaw = Mth.wrapDegrees((double) unit.getViewYRot(partial) + unit.yBarrelSelfRot - yawReference);
        double foldedYaw = Math.copySign(Math.min(Math.abs(yaw), 180 - Math.abs(yaw)), yaw);
        // 俯仰到竖直时抵消正前半圈的偏航自转，水平时不补偿；只绕实际光轴转，不改变视线。
        double roll = -Math.sin(Math.toRadians(unit.getViewXRot(partial) + unit.xBarrelSelfRot)) * foldedYaw;
        return actual.rotateZ(Math.toRadians(roll));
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
        // 调用实际机械偏航校准一次零位，保留开镜横轴，后续补偿只由当前姿态决定。
        yawReference = unit.getYRot() + unit.yBarrelSelfRot;
    }

    /** 与模型共用基座、父级插值和炮口固定偏角，用同一份完整姿态生成三轴。 */
    private static Quaterniond actual(WeaponUnit unit, float partial) {
        // 调用现有父级与机体插值；载具尚未绑定时回退本体基座。
        var base = unit.getVehicle() == null ? unit.baseRot() : RVP_TurretTraverseHandler.sightBaseRotation(unit, partial);
        return new Quaterniond(base).rotateY(Math.toRadians(-unit.getViewYRot(partial) - unit.yBarrelSelfRot))
                .rotateX(Math.toRadians(unit.getViewXRot(partial) + unit.xBarrelSelfRot));
    }
}
