package org.ywzj.rvp.vehicle;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** EODAS 和 IRST 共用的机体坐标扫描范围。 */
public record BoneInfraredSearchConfig(
        /** 探测球半径，单位为格。 */
        double range,
        /** 水平半角，单位为度，180 表示整个方位。 */
        double yawHalfAngle,
        /** 俯仰角下界，单位为度，负值向上。 */
        double minPitch,
        /** 俯仰角上界，单位为度，正值向下。 */
        double maxPitch
) {
    /** 将同一套角度和距离参数与实际受击骨绑定。 */
    public record Mount(String bone, BoneModuleType type, BoneInfraredSearchConfig config) {
        public Vec3 origin(AbstractVehicle vehicle) {
            // 复用本体部件骨的世界变换。没有独立 PartUnit 时使用载具受击包围盒中心。
            var part = vehicle.getPartUnit(bone).orElse(null);
            return part != null ? part.worldPivotPosition() : vehicle.getBoundingBox().getCenter();
        }
    }

    public static @Nullable BoneInfraredSearchConfig parse(@Nullable JsonElement element) {
        if (element == null || !element.isJsonObject()) return null;
        JsonObject object = element.getAsJsonObject();
        return parseCoverage(object, GsonHelper.getAsDouble(object, "range", 0));
    }

    static @Nullable BoneInfraredSearchConfig parseCoverage(JsonObject object, double range) {
        double yaw = GsonHelper.getAsDouble(object, "yaw_half_angle", 180);
        double minPitch = GsonHelper.getAsDouble(object, "min_pitch", -90);
        double maxPitch = GsonHelper.getAsDouble(object, "max_pitch", 90);
        if (!Double.isFinite(range) || range <= 0 || !Double.isFinite(yaw) || yaw <= 0 || yaw > 180
                || !Double.isFinite(minPitch) || !Double.isFinite(maxPitch)
                || minPitch < -90 || maxPitch > 90 || minPitch >= maxPitch) return null;
        return new BoneInfraredSearchConfig(range, yaw, minPitch, maxPitch);
    }

    public boolean isOmnidirectional() {
        return yawHalfAngle == 180 && minPitch == -90 && maxPitch == 90;
    }

    /** 传入机体旋转的逆变换，保留飞机滚转对扫描区域的影响。 */
    public boolean contains(Vec3 offset, Quaternionf inverseRotation) {
        double distanceSquared = offset.lengthSqr();
        if (distanceSquared > range * range) return false;
        return containsDirection(offset, inverseRotation);
    }

    /** 仅按水平/俯仰角判定方向是否落入扇区角度，不检查 range；供 APS 弱辐射扇区判定使用。 */
    public boolean containsDirection(Vec3 offset, Quaternionf inverseRotation) {
        double distanceSquared = offset.lengthSqr();
        if (isOmnidirectional() || distanceSquared == 0) return true;
        var local = inverseRotation.transform(offset.toVector3f());
        double yaw = Math.toDegrees(Math.atan2(local.x, local.z));
        double pitch = Math.toDegrees(Math.atan2(-local.y, Math.hypot(local.x, local.z)));
        // 逆变换使用 float，给正好落在配置边界的点保留舍入余量。
        double epsilon = 1.0e-4;
        return Math.abs(yaw) <= yawHalfAngle + epsilon
                && pitch >= minPitch - epsilon && pitch <= maxPitch + epsilon;
    }

    /** 将本体同符号的局部角转成世界方向，供调试范围绘制使用。 */
    public static Vec3 direction(Quaternionf rotation, double yaw, double pitch) {
        // 与本体 rotToVec 同符号，调试边界用精确三角函数避免查表误差。
        double azimuth = Math.toRadians(-yaw);
        double elevation = Math.toRadians(pitch);
        return new Vec3(rotation.transform(new org.joml.Vector3f(
                (float) (Math.sin(azimuth) * Math.cos(elevation)), (float) -Math.sin(elevation),
                (float) (Math.cos(azimuth) * Math.cos(elevation)))));
    }
}
