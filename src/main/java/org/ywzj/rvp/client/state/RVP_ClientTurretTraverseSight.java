package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.event.RVP_TurretTraverseHandler;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.control.InputHandler;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeGroup;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.rvp.vehicle.RVP_OrdinaryOpticalSight;
import java.util.IdentityHashMap;

/** 受损方向机的观瞄跟随实际炮口；输入仍然驱动炮塔，不能用相机反向绕过转速限制。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_ClientTurretTraverseSight {
    private RVP_ClientTurretTraverseSight() {}

    // 只在本机乘员镜头渲染期间替换父站旧姿态，逻辑帧、服务器和其他载具不受影响。
    private static final IdentityHashMap<VehicleCubeGroup, Quaternionf> previous = new IdentityHashMap<>();

    private static WeaponUnit passengerStation() {
        var mc = Minecraft.getInstance();
        var local = LocalVehiclePlayer.instance;
        if (mc.player == null || mc.getCameraEntity() != mc.player || local.vehicle == null
                || mc.player.getVehicle() != local.vehicle || local.vehicle.getDriver() == mc.player
                || local.vehicle instanceof FixedWingVehicle || !mc.options.getCameraType().isFirstPerson()
                || InputHandler.freeCamera || RVP_ClientHitlState.isActive()
                || (local.viewType != LocalVehiclePlayer.ViewType.SCOPE
                    && local.viewType != LocalVehiclePlayer.ViewType.OPERATOR)) return null;
        if (local.vehicle.getOwnOperatorUnit(mc.player) instanceof WeaponUnit unit && !unit.isDestroyed()
                && !RVP_OrdinaryOpticalSight.supports(unit)) return unit;
        return null;
    }

    /** 稳定器会在同一刻两次更新骨骼，直接用父站上刻的轴角恢复渲染起点。 */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onPassengerFrame(TickEvent.RenderTickEvent event) {
        if (!previous.isEmpty()) {
            previous.forEach((group, old) -> group.rotationO = old);
            previous.clear();
        }
        if (event.phase != TickEvent.Phase.START) return;
        WeaponUnit unit = passengerStation();
        if (unit == null) return;
        VehicleCubeGroup root = unit.getStructureGroup() != null ? unit.getStructureGroup() : unit.xTurnGroup;
        if (root == null) return;
        for (var group = root.parent; group != null; group = group.parent) {
            for (var part : unit.getVehicle().getPartUnits()) {
                if (!(part instanceof WeaponUnit parent) || parent == unit) continue;
                boolean yaw = group == parent.getStructureGroup();
                boolean pitch = group == parent.xTurnGroup;
                if (!yaw && !pitch) continue;
                previous.put(group, group.rotationO);
                var start = new Quaternionf(group.baseRotation);
                if (yaw) start.rotateY(-parent.getViewYRot(0) * Mth.DEG_TO_RAD);
                if (pitch) start.rotateX(parent.getViewXRot(0) * Mth.DEG_TO_RAD);
                group.rotationO = start;
                break;
            }
        }
    }

    private static WeaponUnit constrainedSight() {
        var mc = Minecraft.getInstance();
        var local = LocalVehiclePlayer.instance;
        if (mc.player == null || mc.getCameraEntity() != mc.player || local.vehicle == null
                || !mc.options.getCameraType().isFirstPerson() || InputHandler.freeCamera
                || local.viewType == LocalVehiclePlayer.ViewType.THIRD_PERSON
                || RVP_ClientHitlState.isActive()) return null;
        if (local.vehicle.getOwnOperatorUnit(mc.player) instanceof WeaponUnit unit
                && RVP_TurretTraverseHandler.isLimited(unit)) return unit;
        return null;
    }

    /** 仅本地受损观瞄沿实际炮口；供已有意图圈绘制入口使用，不改写鼠标目标角。 */
    public static boolean followsActualSight(WeaponUnit unit) {
        return unit != null && unit == constrainedSight();
    }

    /** 与绿色弹道准星共享两帧落点及投影，避免装填圈继续追逐受损炮塔无法达到的目标角。 */
    public static net.minecraft.world.phys.Vec3 actualHitScreenPosition(WeaponUnit unit, float partial) {
        if (LocalVehiclePlayer.instance.viewType != LocalVehiclePlayer.ViewType.SCOPE
                || !followsActualSight(unit) || unit.weaponHitPos == null || unit.weaponHitPosO == null) return null;
        var previous = org.ywzj.vehicle.util.VectorUtil.worldToScreen(unit.weaponHitPosO);
        var current = org.ywzj.vehicle.util.VectorUtil.worldToScreen(unit.weaponHitPos);
        return previous.lerp(current, partial);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforePlayerTickEnd(TickEvent.PlayerTickEvent event) {
        if (event.side != net.minecraftforge.fml.LogicalSide.CLIENT) return;
        var mc = Minecraft.getInstance();
        if (event.phase != TickEvent.Phase.END || event.player != mc.player) return;
        if (event.player.getVehicle() instanceof org.ywzj.vehicle.entity.vehicle.AbstractVehicle vehicle
                && vehicle.getOwnOperatorUnit(event.player) instanceof WeaponUnit unit) {
            // 本体的 NORMAL PlayerTick 会先 tickHit、测距、更新视线，再瞄准子站；必须先于整个链路。
            RVP_TurretTraverseHandler.constrain(unit);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        WeaponUnit unit = constrainedSight();
        if (unit == null) return;
        // 在本体 PlayerTick 观瞄更新和本项目炮塔限速之后，以实际炮口更新瞄准射线。
        RVP_TurretTraverseHandler.constrain(unit);
        // 普通过极点站由连续相机服务同步逻辑角，不能在同一刻末尾再写回本体拆角。
        if (org.ywzj.rvp.vehicle.RVP_OrdinaryOpticalSight.supports(unit)) return;
        var local = LocalVehiclePlayer.instance;
        local.cameraAimWith(unit);
        local.cameraAimRotXO = local.cameraAimRotX - Mth.wrapDegrees(local.cameraAimRotX - local.cameraAimRotXO);
        local.cameraAimRotYO = local.cameraAimRotY - Mth.wrapDegrees(local.cameraAimRotY - local.cameraAimRotYO);
        local.cameraAimRotZO = local.cameraAimRotZ - Mth.wrapDegrees(local.cameraAimRotZ - local.cameraAimRotZO);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onCamera(ViewportEvent.ComputeCameraAngles event) {
        WeaponUnit unit = constrainedSight();
        // 二号位开镜时以镜头位置使用的同一帧车体、父炮塔和本站角度重建视线。
        // 非开镜乘员保留自由观察方向，只修正上面的父级位移。
        if (unit == null && LocalVehiclePlayer.instance.viewType == LocalVehiclePlayer.ViewType.SCOPE) {
            unit = passengerStation();
        }
        if (unit == null) return;
        float partial = (float) event.getPartialTick();
        // 调用武器站的实际姿态；普通过极点观瞄随后由普通相机修正拆角。
        Quaternionf rotation = RVP_TurretTraverseHandler.sightRotation(unit, partial);
        Vector3f euler = rotation.getEulerAnglesYXZ(new Vector3f());
        event.setYaw((float) Math.toDegrees(-euler.y));
        event.setPitch((float) Math.toDegrees(euler.x));
        event.setRoll((float) Math.toDegrees(euler.z));
        // 本体后续仍会用这个公开值设置滚转；保留正常的开火/爆炸镜头震动叠加顺序。
        org.ywzj.vehicle.client.handler.FirstPersonHandler.zRot = event.getRoll();
    }
}
