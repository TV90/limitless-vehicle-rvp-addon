package org.ywzj.rvp.config;

import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.RotatableUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;

import java.lang.reflect.Field;

/**
 * 发射架结构盒姿态与部署诊断。
 *
 * <p>发射架俯仰旋转组为本体 {@link WeaponUnit#xTurnGroup}（private，无公共 API）。这里用
 * 反射读取实例 xTurnGroup，仅用于诊断日志输出当前绕 X 旋转角；实际俯仰由
 * {@code LauncherDeployStateMachine#driveLauncherPitch} 通过驱动部件 {@code xRot/xAimRot}
 * （本体公共 API）实现。</p>
 */
public final class LauncherDeployPoseHelper {

    private static Field X_TURN_GROUP_FIELD;
    private static boolean X_TURN_GROUP_RESOLVED;

    private LauncherDeployPoseHelper() {}

    /** 实体在部件更新后调用，代理在全部姿态写入后调用。只改本次实例的结构组，不写驾驶员朝向。 */
    public static void applyObbYaw(AbstractVehicle vehicle, @Nullable RotatableUnit<?> currentPart) {
        // 按车型读取配置；空表直接跳过，未配置的载具不重写结构组。
        for (var config : RVP_LauncherDeployConfigCache.get(vehicle.getVehicleId())) {
            if (config.obbYawFollow() == null) continue;
            var part = currentPart != null ? currentPart : vehicle.getPartUnit(config.pitchPartUnitId()).orElse(null);
            if (part instanceof RotatableUnit<?> pitch && config.pitchPartUnitId().equals(part.getId())) {
                applyObbYaw(pitch, config.obbYawFollow());
            }
        }
    }

    /** 从静止姿态计算父转台的结构旋转，连同偏心的子骨枢轴一起转动，不累积上一帧的角度。 */
    public static boolean applyObbYaw(RotatableUnit<?> pitch, RVP_LauncherDeployConfig.ObbYawFollow follow) {
        // 仅接受俯仰组的直接父转台，避免误配置时改到其他部件。
        var parent = pitch.getVehicle().getPartUnit(follow.partUnitId()).orElse(null);
        if (!(parent instanceof RotatableUnit<?> yaw)) return false;
        VehicleCubeGroup group = yaw.getStructureGroup();
        if (group == null || pitch.getStructureGroup() == null || pitch.getStructureGroup().parent != group) {
            return false;
        }
        // 水平轴符号同本体 WeaponUnit.updateRot，保留部件逻辑角供视角和动画读取。
        float angle = follow.yawAt(pitch.getXRot(), yaw.getYRot());
        group.rotation = new Quaternionf(group.baseRotation).rotateY((float) Math.toRadians(-angle));
        return true;
    }

    /** 反射读取本体 {@code WeaponUnit.xTurnGroup}（private，无公共 API）。失败返回 null。 */
    @Nullable
    private static VehicleCubeGroup resolveXTurnGroup(WeaponUnit weaponUnit) {
        if (!X_TURN_GROUP_RESOLVED) {
            X_TURN_GROUP_RESOLVED = true;
            try {
                X_TURN_GROUP_FIELD = ObfuscationReflectionHelper.findField(WeaponUnit.class, "xTurnGroup");
                X_TURN_GROUP_FIELD.setAccessible(true);
            } catch (Throwable t) {
                X_TURN_GROUP_FIELD = null;
            }
        }
        if (X_TURN_GROUP_FIELD == null) {
            return null;
        }
        try {
            return (VehicleCubeGroup) X_TURN_GROUP_FIELD.get(weaponUnit);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 诊断用：返回武器站 xTurnGroup 的当前绕 X 旋转角（度）；不可用返回 NaN。 */
    public static float getXTurnGroupAngleDeg(WeaponUnit weaponUnit) {
        VehicleCubeGroup g = resolveXTurnGroup(weaponUnit);
        if (g == null || g.rotation == null) {
            return Float.NaN;
        }
        org.joml.Vector3f euler = new org.joml.Vector3f();
        g.rotation.getEulerAnglesXYZ(euler);
        return (float) Math.toDegrees(euler.x);
    }
}
