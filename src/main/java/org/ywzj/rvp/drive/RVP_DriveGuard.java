package org.ywzj.rvp.drive;

import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;

/** 每个手动驾驶会话独立计时，仅由已核对当前驾驶权的服务端主线程调用。 */
public final class RVP_DriveGuard {
    /** 连续输入中断阈值，使用单调时钟避免低 TPS 延长旧按键的有效期。 */
    static final long TIMEOUT_MS = 350;
    /** 最近一次通过会话、时效和序号校验的输入时刻。 */
    private long lastInputNanos;
    /** 未收到输入、交还控制权或已经回中时不再修改控制器。 */
    private boolean armed;

    public void accepted(long nowNanos) {
        lastInputNanos = nowNanos;
        armed = true;
    }

    public void reset() {
        armed = false;
    }

    boolean expire(long nowNanos) {
        if (!armed || nowNanos - lastInputNanos < TIMEOUT_MS * 1_000_000L) return false;
        armed = false;
        return true;
    }

    /** 超时只触发一次。本体继续计算惯性、油门、总距及姿态阻尼。 */
    public boolean tick(AbstractVehicle vehicle, long nowNanos) {
        if (!expire(nowNanos)) return false;
        neutralize(vehicle);
        return true;
    }

    /** 仅对仍由本次授权控制的手动输入回中，不能清除其他驾驶来源。 */
    void release(AbstractVehicle vehicle) {
        if (!armed) return;
        armed = false;
        neutralize(vehicle);
    }

    private void neutralize(AbstractVehicle vehicle) {
        var input = vehicle.getDriverControlUnit();
        // 本体 reset 还会取消手动定挡。菜单停发连续输入时只释放按键。
        input.forward = input.backward = input.left = input.right = false;
        input.up = input.down = input.leftYaw = input.rightYaw = false;
        input.functionalUp = input.functionalDown = input.functionalLeft = input.functionalRight = false;
        // 本体固定翼的滚转判断仍读取目标偏航角，不能只设置 Keep 而留下零航向。
        input.xRot = vehicle.getXRot();
        input.yRot = vehicle.getYRot();
        input.xRotKeep = input.yRotKeep = true;
        if (vehicle instanceof FixedWingVehicle plane) {
            // 本体固定翼从上刻杆量递推，释放按键时一并清除残留输入。
            plane.setPitchInput(0);
            plane.setYawInput(0);
            plane.setRollInput(0);
        }
    }
}
