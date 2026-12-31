package org.ywzj.rvp.client.firecontrol;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.compat.RVP_WorldMotion;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteVehicleVisualState;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.rvp.network.C2SLaserRangefinder;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.sight.RVP_ScopeOrigin;
import org.ywzj.rvp.vehicle.RVP_FcsState;
import org.ywzj.rvp.weapon.core.RVP_AimContexts;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.laser.RVP_LaserRangefinder;
import org.ywzj.rvp.weapon.physics.RVP_UnguidedBallisticMath;
import org.ywzj.vehicle.all.AllKeys;
import org.ywzj.vehicle.network.Channel;
import org.ywzj.vehicle.network.message.ClientVehicleAction;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_LaserRangefinderClient {
    public record Readout(String range, @Nullable String elevation) {}

    private static final Readout EMPTY_READOUT = new Readout(RVP_LaserRangeTable.NO_RANGE, "0.0°");
    @Nullable private static Session session;

    private static final class Session {
        final WeaponUnit station;
        final AbstractVehicleWeapon<?> weapon;
        final RVP_LaserRangeTable table = new RVP_LaserRangeTable();
        /** 实际写入炮管的俯仰装表角。 */
        float appliedElevation;
        /** 和主炮同次取样，等测距结果生效再一起换表，防止新旧距离混用。 */
        @Nullable SecondaryOrder pendingSecondary;
        /** 当前生效的机炮弹链及其绝对装表角。 */
        @Nullable SecondaryOrder secondary;
        boolean controlsSight;

        Session(WeaponUnit station, AbstractVehicleWeapon<?> weapon) {
            this.station = station;
            this.weapon = weapon;
        }
    }

    /** 机炮武器实例用于识别换弹链。仰角与本体一致，向上为负。 */
    private record SecondaryOrder(AbstractVehicleWeapon<?> weapon, float elevation) {}

    private RVP_LaserRangefinderClient() {}

    public static boolean usesMode(@Nullable WeaponUnit station) {
        return isActiveScope(station) && RVP_LaserRangefinder.selectedWeapon(station) != null;
    }

    /** 区分观瞄界面的测距能力与当前是否可以写入方向。 */
    public static boolean controlsSight(@Nullable WeaponUnit station) {
        return usesMode(station) && !RVP_ManualRadarSelection.takesPriority(station);
    }

    /** 同时检查载具观瞄模式和实际第一人称相机，切换相机后交还自动火控。 */
    static boolean isOpticalView(LocalVehiclePlayer.ViewType viewType, CameraType cameraType) {
        return viewType == LocalVehiclePlayer.ViewType.SCOPE && cameraType.isFirstPerson();
    }

    private static boolean isActiveScope(@Nullable WeaponUnit station) {
        LocalVehiclePlayer local = LocalVehiclePlayer.instance;
        Minecraft minecraft = Minecraft.getInstance();
        return station != null && local != null && minecraft != null && minecraft.player != null
                && minecraft.getCameraEntity() == minecraft.player
                && isOpticalView(local.viewType, minecraft.options.getCameraType())
                && local.getWeaponUnit() == station;
    }

    public static Readout readout(WeaponUnit station) {
        Session active = currentSession(station);
        if (RVP_LaserRangefinder.isCoincidence(station)) {
            if (active == null || RVP_FcsState.isDestroyed(station)) {
                return new Readout(RVP_LaserRangeTable.NO_RANGE, null);
            }
            int ticks = active.table.remainingTicks(station.getVehicle().level().getGameTime());
            if (ticks > 0) return new Readout(((ticks + 19) / 20) + " s", null);
            // 合像测距成功后显示限位裁剪后的实际抬表角。
            return new Readout(active.table.rangeText(), active.table.hasMeasurement()
                    ? RVP_LaserRangeTable.elevationText(active.appliedElevation) : null);
        }
        return active == null ? EMPTY_READOUT : new Readout(active.table.rangeText(),
                RVP_LaserRangeTable.elevationText(active.appliedElevation));
    }

    public static boolean hasMeasurement(WeaponUnit station) {
        Session active = currentSession(station);
        return active != null && active.table.hasMeasurement() && !RVP_FcsState.isDestroyed(station);
    }

    @Nullable
    private static Session currentSession(WeaponUnit station) {
        Session active = session;
        return active != null && active.station == station && controlsSight(station)
                && active.weapon == RVP_LaserRangefinder.selectedWeapon(station) ? active : null;
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (event.getAction() == GLFW.GLFW_PRESS && AllKeys.TOGGLE_SEEKER.matches(event.getKey(), event.getScanCode())) {
            measure();
        }
    }

    @SubscribeEvent
    public static void onMouse(InputEvent.MouseButton.Pre event) {
        if (event.getAction() == GLFW.GLFW_PRESS && AllKeys.TOGGLE_SEEKER.matchesMouse(event.getButton())) {
            measure();
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        Minecraft mc = Minecraft.getInstance();
        Session active = session;
        if (active == null || !active.controlsSight || mc.player == null
                || event.getCamera().getEntity() != mc.player || currentSession(active.station) != active) {
            return;
        }
        WeaponUnit station = active.station;
        Vec2 reference = currentSight(active);
        Vec2 sight = station.worldRot(reference.x + station.xBarrelSelfRot, reference.y + station.yBarrelSelfRot);
        // 保持底层载具相机的滚转和受击晃动，分离炮管的装表角和观瞄方向。
        event.setPitch(event.getPitch() + Mth.wrapDegrees(sight.x - event.getCamera().getXRot()));
        event.setYaw(event.getYaw() + Mth.wrapDegrees(sight.y - event.getCamera().getYRot()));
    }

    /** 在本体更新观瞄和子武器站之后执行。 */
    public static void tick(@Nullable WeaponUnit station) {
        // 子站只有可改装弹链时，不保证每个客户端都运行独立的武器 tick。
        // 从本地观瞄站拦住本体按炮口位置重新瞄准的指令，未测距时沿用父炮管的方向。
        if (station != null) {
            for (WeaponUnit child : station.getSubWeaponUnits()) {
                if (child.rotByAim && RVP_LaserRangefinder.isRangedSecondary(child)) {
                    child.rotByAim = false;
                    aimLocally(child, new Vec2(0f, 0f));
                }
            }
        }
        Session active = session;
        if (active == null) {
            return;
        }
        if (active.station != station || !isActiveScope(station) || RVP_ManualRadarSelection.takesPriority(station)) {
            // 常规瞄准可能已经更新主炮指令，退出时只归零子炮差角。
            clearSecondary(active);
            session = null;
            return;
        }
        if (active.weapon != RVP_LaserRangefinder.selectedWeapon(station)) {
            clear(active);
            session = null;
            return;
        }
        boolean fcsAvailable = !RVP_FcsState.isDestroyed(station);
        if (!fcsAvailable && (RVP_LaserRangefinder.isCoincidence(station) || active.secondary != null || active.pendingSecondary != null)) {
            // 合像仪或双炮火控损坏时撤回上次装表，同时取消尚未完成的测距。
            clear(active);
            session = null;
            return;
        }
        // 测距类型只决定等待时间和告警，结果到达后共用视线分离、俯仰限位及炮管随动。
        boolean resultArrived = active.table.advance(station.getVehicle().level().getGameTime(), fcsAvailable);
        // 复用刚完成的测距，避免等待期间转动炮塔后再次取样。
        if (resultArrived && !RVP_LaserRangefinder.isCoincidence(station)) {
            org.ywzj.rvp.client.state.RVP_AirburstInput.onLaserResult(station, active.table.measuredDistance());
        }
        if (resultArrived) {
            if (active.pendingSecondary == null || active.secondary != null
                    && active.secondary.weapon() != active.pendingSecondary.weapon()) {
                clearSecondary(active);
            }
            active.secondary = active.pendingSecondary;
            active.pendingSecondary = null;
        }
        if (resultArrived && active.table.hasMeasurement()) {
            station.setFocusLockPos(null);
        }
        if (active.controlsSight || active.table.hasMeasurement()) {
            applyOrder(active);
            if (resultArrived || active.table.hasMeasurement()) {
                moveChild(station, active.weapon.getWeaponUnit());
                // 父炮管已有主炮补偿，机炮只需叠加两个装表角之差，避免把主炮抬升计算两次。
                if (active.secondary != null) {
                    var secondary = active.secondary;
                    if (secondary.weapon() != org.ywzj.rvp.util.RVP_WeaponResolveHelper.currentSecondary(station)) {
                        clearSecondary(active);
                    } else {
                        WeaponUnit child = secondary.weapon().getWeaponUnit();
                        float delta = secondary.elevation() - active.appliedElevation;
                        aimLocally(child, limits(child).clamp(new Vec2(delta, 0f)));
                    }
                }
            }
        }
    }

    private static void measure() {
        Minecraft mc = Minecraft.getInstance();
        LocalVehiclePlayer local = LocalVehiclePlayer.instance;
        if (mc.level == null || mc.player == null || local == null || mc.player.isSpectator() || mc.screen != null) {
            return;
        }
        WeaponUnit station = local.getWeaponUnit();
        if (!controlsSight(station)) {
            return;
        }
        AbstractVehicleWeapon<?> weapon = RVP_LaserRangefinder.selectedWeapon(station);
        if (weapon == null || !station.rotByAim) {
            return;
        }
        tick(station);
        if (RVP_FcsState.isDestroyed(station)) {
            if (session != null) {
                clear(session);
                if (session.controlsSight) moveChild(station, weapon.getWeaponUnit());
            }
            return;
        }
        Session active = session;
        if (active == null) {
            active = new Session(station, weapon);
            session = active;
        }
        Vec2 sight = currentSight(active);
        // 调用接入站实际光轴；独立装表控制仍从自己保存的未抬高视线测距。
        var podRay = active.controlsSight ? null
                : org.ywzj.rvp.client.state.RVP_ClientOpticalPod.actualRay(station, 1);
        Vec3 sightDirection = active.controlsSight ? station.worldVec(sight.x + station.xBarrelSelfRot,
                sight.y + station.yBarrelSelfRot).normalize()
                : podRay != null ? podRay.direction() : local.cameraDirection(0).normalize();
        // 调用客户端和服务端共用的观瞄挂点；非接入站继续走原测距路径。
        Vec3 sightOrigin = podRay != null ? podRay.origin() : RVP_ScopeOrigin.position(station, 1);
        double range = mc.options.getEffectiveRenderDistance() * 16.0;
        // 只在按键测距时更新授权代理的插值姿态及 OBB，不在每帧遍历整车。
        var hit = RVP_WorldMotion.active()
                ? RVP_LaserRangefinder.measureWithTerrain(station.getVehicle(), mc.player, sightOrigin, sightDirection,
                        RVP_WorldMotion.RANGE, RVP_WorldMotion.terrainHit(sightOrigin,
                                sightOrigin.add(sightDirection.scale(RVP_WorldMotion.RANGE))),
                        RVP_ClientRemoteVehicleVisualState.targetEntities(mc.level))
                : RVP_LaserRangefinder.measure(mc.level, station.getVehicle(), mc.player, sightOrigin, sightDirection, range);
        boolean passive = RVP_LaserRangefinder.isCoincidence(station);
        long now = mc.level.getGameTime();
        var result = RVP_LaserRangeTable.Result.MISS;
        active.pendingSecondary = null;
        if (hit != null) {
            // 仅激光测距向服务端报告照射。合像测距直接使用本地命中点。
            if (!passive && hit.targetVehicle() != null && !hit.targetVehicle().remote) {
                RVP_Network.CHANNEL.sendToServer(new C2SLaserRangefinder(hit.targetVehicle().getId(),
                        sightDirection, mc.options.getEffectiveRenderDistance()));
            }
            double distance = sightOrigin.distanceTo(hit.point());
            // 按键时锁存当前弹种的单次补偿，等待期间不跟踪目标或改写瞄准角。
            result = new RVP_LaserRangeTable.Result(distance,
                    calculateElevation(station, weapon, sightOrigin, sightDirection, distance));
            // 同一条激光射线，只发一次测距通知。副武器解包后按所装弹链自己的初速、重力和阻力解算。
            var secondary = org.ywzj.rvp.util.RVP_WeaponResolveHelper.currentSecondary(station);
            if (!passive && weapon.getWeaponUnit() == station && secondary != null
                    && secondary.getData() instanceof RVP_WeaponData ammo
                    && ammo.getWeaponKind() == RVP_EnumWeaponKind.MACHINEGUN
                    && RVP_LaserRangefinder.isRangedSecondary(secondary.getWeaponUnit())) {
                active.pendingSecondary = new SecondaryOrder(secondary,
                        calculateElevation(station, secondary, sightOrigin, sightDirection, distance));
            }
        }
        if (passive) {
            active.table.requestCoincidence(result, now);
        } else {
            active.table.request(result, now);
        }
    }

    private static float calculateElevation(WeaponUnit station, AbstractVehicleWeapon<?> weapon, Vec3 sightOrigin,
                                            Vec3 sightDirection, double distance) {
        var data = (RVP_WeaponData) weapon.getData();
        WeaponUnit launch = weapon.getWeaponUnit();
        if (launch.getBolts().isEmpty()) {
            return 0;
        }
        Vec3 muzzle = RVP_AimContexts.muzzle(launch.aimContext());
        if (station.getData() instanceof WeaponUnitDataExt ext && ext.ywzj_rvp$getSightFireDisguise() != null
                && sightOrigin.distanceTo(station.getVehicle().position()) <= ext.ywzj_rvp$getSightFireDisguise().maxDistance()) {
            muzzle = sightOrigin;
        }
        Vec3 inherited = data.isInheritVehicleVelocity() ? station.getVehicle().getDeltaMovement() : Vec3.ZERO;
        // 载具命中盒中心只提供距离，装表解算的目标沿当前准星射线构造。
        Vec3 sightPoint = sightOrigin.add(sightDirection.scale(distance));
        Vec3 direction = RVP_UnguidedBallisticMath.solveCannonDirection(sightPoint.subtract(muzzle), inherited,
                data.resolveMuzzleSpeed(RVP_EnumWeaponKind.MACHINEGUN),
                data.getCannonFriction(), data.getCannonGravity(), data.getLife());
        if (direction == null) {
            return 0;
        }
        Vec2 line = station.worldVecToLocalRot(sightDirection);
        Vec2 gun = station.worldVecToLocalRot(direction);
        return Mth.wrapDegrees(gun.x - line.x);
    }

    /** 机炮未装表时恢复原有同轴随动，不改变主炮或观瞄方向。 */
    private static void clearSecondary(Session active) {
        if (active.secondary == null) return;
        WeaponUnit child = active.secondary.weapon().getWeaponUnit();
        if (Minecraft.getInstance().level == child.getVehicle().level() && !child.getVehicle().isRemoved()) {
            aimLocally(child, new Vec2(0f, 0f));
        }
        active.secondary = null;
    }

    private static void clear(Session active) {
        active.pendingSecondary = null;
        clearSecondary(active);
        active.table.clear();
        if (active.controlsSight) {
            applyOrder(active);
        }
    }

    private static Vec2 currentSight(Session active) {
        WeaponUnit station = active.station;
        return active.controlsSight
                ? RVP_LaserRangeTable.sightFrom(new Vec2(station.getXAimRot(), station.getYAimRot()), active.appliedElevation)
                : new Vec2(station.getXRot(), station.getYRot());
    }

    private static void applyOrder(Session active) {
        WeaponUnit station = active.station;
        var order = active.table.order(currentSight(active), limits(station));
        aimLocally(station, order.aim());
        active.appliedElevation = order.appliedElevation();
        active.controlsSight = true;
        LocalVehiclePlayer.instance.mouseTurnedAfterScope = true;
    }

    /** 装表和激光意图圈共用炮塔能够追到的机械限位。 */
    static RVP_LaserRangeTable.Limits limits(WeaponUnit unit) {
        return new RVP_LaserRangeTable.Limits(unit.xRotMin - unit.xSelfRot, unit.xRotMax - unit.xSelfRot,
                unit.yRotMin - unit.ySelfRot, unit.yRotMax - unit.ySelfRot);
    }

    private static void moveChild(WeaponUnit station, WeaponUnit launch) {
        if (launch == station || !launch.rotByAim) {
            return;
        }
        Vec3 direction = station.worldVec(station.getXAimRot() + station.xBarrelSelfRot,
                station.getYAimRot() + station.yBarrelSelfRot);
        Vec2 local = launch.worldVecToLocalRot(direction);
        // 子炮也只继承俯仰装表，方位保持本体的跟瞄指令。
        aimLocally(launch, limits(launch).clamp(new Vec2(local.x - launch.xBarrelSelfRot, launch.getYAimRot())));
    }

    private static void aimLocally(WeaponUnit unit, Vec2 aim) {
        if (Math.abs(Mth.wrapDegrees(aim.x - unit.getXAimRot())) < 1.0e-4f
                && Math.abs(Mth.wrapDegrees(aim.y - unit.getYAimRot())) < 1.0e-4f) {
            return;
        }
        unit.setXAimRot(aim.x);
        unit.setYAimRot(aim.y);
        unit.updateWorldAimVec();
        ClientVehicleAction control = new ClientVehicleAction();
        control.vehicleEntityId = unit.getVehicle().getId();
        control.partUnitIndex = unit.getIndex();
        control.xAimRot = unit.getXAimRot();
        control.yAimRot = unit.getYAimRot();
        Channel.CHANNEL.sendToServer(control);
    }
}
