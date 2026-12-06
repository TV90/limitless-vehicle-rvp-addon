package org.ywzj.rvp.client.firecontrol;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 激光观瞄的意图圈使用炮塔转动误差，以一对世界方向样本做帧间插值。 */
public final class RVP_LaserIntent {
    private record Directions(
            /** 正在观瞄的武器站。 */ WeaponUnit station,
            /** 驱动炮塔的世界目标方向。 */ Vec3 desired,
            /** 炮塔当前的世界方向。 */ Vec3 actual) {}

    /** 相邻两个客户端刻的方向样本。 */
    private static Directions previous;
    private static Directions current;

    private RVP_LaserIntent() {}

    /** 客户端刻末在装表写入之后采样，渲染帧只读取样本。 */
    public static void sample(@Nullable WeaponUnit station) {
        if (!RVP_LaserRangefinderClient.usesMode(station)) {
            previous = current = null;
            return;
        }
        // 调用装表共用的机械限位，炮塔顶到限位后也能与有效目标角对齐。
        Vec2 aim = RVP_LaserRangefinderClient.limits(station).clamp(new Vec2(station.getXAimRot(), station.getYAimRot()));
        Vec3 desired = station.worldVec(aim.x + station.xBarrelSelfRot, aim.y + station.yBarrelSelfRot);
        Vec3 actual = station.worldVec(station.getXRot() + station.xBarrelSelfRot,
                station.getYRot() + station.yBarrelSelfRot);
        Directions next = new Directions(station, desired, actual);
        previous = current != null && current.station() == station ? current : next;
        current = next;
    }

    public static Vec3 screenPosition(WeaponUnit station, float partialTick) {
        var window = Minecraft.getInstance().getWindow();
        int width = window.getGuiScaledWidth();
        int height = window.getGuiScaledHeight();
        if (current == null || current.station() != station) {
            return new Vec3(width * 0.5, height * 0.5, 1);
        }
        float frame = Mth.clamp(partialTick, 0f, 1f);
        return projectError(previous.desired().lerp(current.desired(), frame),
                previous.actual().lerp(current.actual(), frame),
                VectorUtil.modelViewMatrix, VectorUtil.projectionMatrix, width, height);
    }

    /** 将炮塔角误差旋转到镜头前向再投影，去掉绝对炮口仰角和射线距离对圈的位置的影响。 */
    static Vec3 projectError(Vec3 desired, Vec3 actual, Matrix4f view, Matrix4f projection, int width, int height) {
        if (actual.distanceToSqr(desired) < 1e-12 || actual.lengthSqr() < 1e-12 || desired.lengthSqr() < 1e-12) {
            return new Vec3(width * 0.5, height * 0.5, 1);
        }
        Vector3f actualInView = view.transformDirection(actual.toVector3f()).normalize();
        Vector3f desiredInView = view.transformDirection(desired.toVector3f()).normalize();
        Vector3f offset = new Quaternionf().rotationTo(actualInView, desiredInView).transform(new Vector3f(0, 0, -1));
        double depth = -offset.z;
        if (depth <= 1e-5) {
            return new Vec3(0, 0, -1);
        }
        return new Vec3(width * 0.5 * (1 + projection.m00() * offset.x / depth),
                height * 0.5 * (1 - projection.m11() * offset.y / depth), depth);
    }
}
