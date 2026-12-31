package org.ywzj.rvp.config;

import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.RotatableUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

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

    /** 手动跟随和地图解算共用同一个结构约束。双轴同站时只有俯仰子组才应检查父级。 */
    public static boolean supportsFreeAim(WeaponUnit turn, WeaponUnit rack) {
        VehicleCubeGroup yaw = turn.getStructureGroup();
        VehicleCubeGroup pitch = turn == rack ? rack.xTurnGroup : rack.getStructureGroup();
        return yaw != null && pitch != null && pitch.parent == yaw;
    }

    /**
     * 在部件更新结束后对齐结构盒。客户端的多弹种槽会跳过子项 tick，
     * 即使俯仰已经到达终点，父组仍会在下一刻恢复到逻辑偏航。
     */
    public static void syncObbPose(RotatableUnit<?> pitch, RVP_LauncherDeployConfig.ObbYawFollow follow,
                                   boolean pitchChanged) {
        VehicleCubeGroup rack = pitch.getStructureGroup();
        if (rack == null || rack.parent == null) return;
        VehicleCubeGroup turn = rack.parent;
        Quaternionf before = turn.rotation;
        // 先按当前俯仰重新计算偏航，仅在结构姿态确实变化时刷新关联碰撞盒。
        if (!applyObbYaw(pitch, follow) || (!pitchChanged && turn.rotation.equals(before, 1e-6f))) return;
        if (pitchChanged) updateRotation(pitch);
        refreshSubtree(pitch.getVehicle(), turn);
    }

    /** 部署在本体部件更新后接管双轴。保留本刻插值起点，只刷新实际变化的组。 */
    public static void syncFreeAimPose(WeaponUnit turn, WeaponUnit rack, boolean yawChanged, boolean pitchChanged) {
        if (!yawChanged && !pitchChanged) return;
        // 同一部件的回转组和俯仰子组由本体在一次更新中同时写入。
        if (turn == rack) {
            updateRotation(rack);
        } else {
            if (yawChanged) updateRotation(turn);
            if (pitchChanged) updateRotation(rack);
        }
        // 俯仰组在水平组下，刷新父组即可同时更新两者。
        refreshSubtree(rack.getVehicle(), turn.getStructureGroup());
    }

    private static void updateRotation(RotatableUnit<?> unit) {
        VehicleCubeGroup group = unit.getStructureGroup();
        VehicleCubeGroup barrel = unit instanceof WeaponUnit weapon ? weapon.xTurnGroup : null;
        Quaternionf oldGroup = group.rotationO;
        Quaternionf oldBarrel = barrel == null ? null : barrel.rotationO;
        // 用本体的部件变换计算当前旋转，避免混用模型坐标和世界坐标。
        unit.updateRot();
        group.rotationO = oldGroup;
        if (barrel != null) barrel.rotationO = oldBarrel;
    }

    private static void refreshSubtree(AbstractVehicle vehicle, VehicleCubeGroup turn) {
        // 只更新转台子树。重复调用整车 updateOBBs 会覆盖车身、车轮及支腿的上一刻位置。
        for (var box : vehicle.getVehicleCubeOBBs()) refreshBox(vehicle, turn, box);
        for (var part : vehicle.getPartUnits()) {
            for (var box : part.getPartCubeOBBs()) refreshBox(vehicle, turn, box);
        }
    }

    private static void refreshBox(AbstractVehicle vehicle, VehicleCubeGroup root, VehicleCubeOBB box) {
        for (var group = box.group; group != null; group = group.parent) {
            if (group != root) continue;
            // 使用本体的层级变换重算中心和方向，避免把刚被纠正的错误姿态留给渲染插值。
            var positionO = box.positionO;
            var rotationO = box.rotationO;
            box.update(vehicle);
            box.positionO = positionO;
            box.rotationO = rotationO;
            return;
        }
    }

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
