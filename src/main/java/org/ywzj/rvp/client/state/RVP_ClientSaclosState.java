package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.client.RVP_Keys;
import org.ywzj.rvp.client.firecontrol.RVP_RadarMissileTrackHelper;
import org.ywzj.rvp.client.laser.RVP_LaserWeapons;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.guidance.saclos.RVP_SaclosPodAim;
import org.ywzj.rvp.network.C2SSaclosDesignation;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

import java.util.UUID;

/**
 * Client SACLOS laser designator: cockpit pod aim, or HITL TV designated target marker.
 */
public final class RVP_ClientSaclosState {

    private static boolean laserEnabled;
    private static boolean serverTargetingActive;
    /** 只记录由本地真实实体确认的身份，代理不能仅凭数字编号接管提示。 */
    @Nullable private static HudFlight trackedFlight;
    private static int vehicleId = -1;
    @Nullable
    private static Vec3 laserHudPos;

    private RVP_ClientSaclosState() {}

    record HudFlight(int id, UUID uuid) {
        boolean matches(Entity entity) {
            return entity != null && id == entity.getId() && uuid.equals(entity.getUUID());
        }
    }

    public static void tick(Minecraft mc, LocalPlayer player) {
        if (mc.level == null || player == null) {
            resetLocal();
            return;
        }

        if (RVP_ClientHitlState.isDesignateMode()) {
            tickHitlDesignate(mc);
            return;
        }

        if (!LocalVehiclePlayer.instance.onVehicle()) {
            syncTargetingDisabled();
            resetLocal();
            return;
        }

        updateVehicleContext(player.getVehicle());
        if (LocalVehiclePlayer.instance.vehicle != null
                && RVP_ClientFcsState.isDestroyed(LocalVehiclePlayer.instance.vehicle)) {
            laserEnabled = false;
            laserHudPos = null;
            syncTargetingDisabled();
            return;
        }
        // 每刻核实一次本地 HUD，红字和世界方框共享结果，避免逐帧重复扫描。
        updateHudFlight(mc, player);
        laserEnabled = resolveEffectiveLaserEnabled();
        if (laserEnabled) {
            laserHudPos = resolvePodAimPoint();
        } else {
            laserHudPos = null;
        }
        syncDesignation();
    }

    private static void tickHitlDesignate(Minecraft mc) {
        int designatedEntityId = RVP_ClientHitlState.getClientDesignatedEntityId();
        if (designatedEntityId >= 0 && mc.level != null) {
            Entity target = mc.level.getEntity(designatedEntityId);
            if (target != null && target.isAlive()) {
                // [RVP] §46：HITL 指定 HUD 点与制导目标点同源（最大 OBB 中心）
                // 调用 TV 选骨锁点，目标标记与服务端制导保持同一骨身份。
                laserHudPos = RVP_ClientHitlState.resolveClientDesignatedPoint(target);
                return;
            }
        }
        // 调用服务端确认的锁点缓存，真实/虚拟导弹共用；脱锁后不读取弹体出生时的陈旧目标。
        laserHudPos = RVP_ClientHitlState.getClientDesignatedPos();
    }

    @Nullable
    private static Vec3 resolvePodAimPoint() {
        WeaponUnit unit = resolveOperatorWeaponUnit();
        // 目的：视线类制导（SACLOS 视线指令 / LBR 驾束）的光束与视线严格跟随鼠标瞄准线——
        // 武器站锁定实体不吸附瞄准点（雷达锁定后仍跟准星，修复"锁定后导弹追目标"）；
        // LH/SALH 等保持锁定吸附（锁定=照射承诺语义）。对齐服务端口径
        // （RVP_SaclosDesignation.resolveDesignationPoint 本就只允许 SACLOS-TV 用锁）。
        RVP_WeaponData weaponData = resolveCurrentWeapon() instanceof RVP_WeaponBase weapon ? weapon.getData() : null;
        boolean allowLockedEntity = weaponData == null || !weaponData.isLineOfSightGuided();
        boolean fromOpticalSight = weaponData != null && weaponData.isLaserFromOpticalSight();
        Vec3 hit = RVP_SaclosPodAim.resolvePodAimPoint(unit, allowLockedEntity, fromOpticalSight);
        if (hit != null) {
            return hit;
        }
        return unit != null ? unit.weaponHitPos : null;
    }

    @Nullable
    private static WeaponUnit resolveOperatorWeaponUnit() {
        LocalVehiclePlayer lvp = LocalVehiclePlayer.instance;
        WeaponUnit unit = lvp.getWeaponUnit();
        if (unit == null) {
            return null;
        }
        if (unit.isParentWeaponUnitAim()) {
            unit = unit.getRootParentWeaponUnit();
        }
        return unit;
    }

    /** 测距、普通机炮和纯视线指令均不提供照射提示，原有按键同步逻辑保持独立。 */
    static boolean supportsLaserHud(@Nullable AbstractVehicleWeapon<?> weapon) {
        return canUseVehicleLaser(weapon) && weapon instanceof RVP_WeaponBase rvp
                && rvp.getData().isLaserGuidanceType();
    }

    private static void updateHudFlight(Minecraft mc, LocalPlayer player) {
        if (!supportsLaserHud(resolveCurrentWeapon())) {
            trackedFlight = null;
            return;
        }
        if (trackedFlight != null) {
            // 远距代理没有 owner，只允许接续此前已核实的同一 UUID。本地实体仍须核实操作者。
            Entity tracked = mc.level.getEntity(trackedFlight.id());
            boolean proxy = tracked == null || !tracked.isAlive();
            if (proxy) {
                tracked = org.ywzj.rvp.client.state.remotevisibility.RVP_ClientVirtualMissileVisualState
                        .controlVisual(trackedFlight.id(), mc.getFrameTime());
            }
            if (tracked instanceof RVP_BaseBullet bullet && bullet.isAlive() && trackedFlight.matches(bullet)
                    && (proxy || RVP_ClientSaclosGuidance.matchesOperator(player, player.getVehicle(),
                            bullet.getOwner(), bullet.getShooterVehicle()))
                    && RVP_ClientSaclosGuidance.isInSaclosPhase(bullet)) {
                return;
            }
        }
        // 仅从本地已同步实体建立归属，兼容生成包与开火广播乱序。
        RVP_BaseBullet found = RVP_ClientSaclosGuidance.findGuidingMissile(player, mc.level);
        trackedFlight = found == null ? null : new HudFlight(found.getId(), found.getUUID());
    }

    private static void syncDesignation() {
        if (!laserEnabled || laserHudPos == null) {
            syncTargetingDisabled();
            return;
        }
        // 调用本项目火控三态与雷达硬锁解析器；只有当前RVP RF导弹处于STABLE且确有
        // 正式硬锁时才请求服务端PIP，服务端仍会独立复核全部条件。
        boolean stablePIPAssist = isStablePIPAssistRequested();
        RVP_Network.CHANNEL.sendToServer(
                C2SSaclosDesignation.of(true, laserHudPos, stablePIPAssist));
        serverTargetingActive = true;
    }

    /** 判断客户端当前是否应请求STABLE模式SACLOS PIP辅助。 */
    private static boolean isStablePIPAssistRequested() {
        WeaponUnit unit = resolveOperatorWeaponUnit();
        return unit != null
                && RVP_FireControlStabilizerState.getMode(unit)
                == RVP_FireControlStabilizerState.Mode.STABLE
                && RVP_RadarMissileTrackHelper.isEligible(unit)
                && RVP_RadarMissileTrackHelper.resolveHardLockedTarget(unit) != null;
    }

    private static void syncTargetingDisabled() {
        if (!serverTargetingActive) {
            return;
        }
        RVP_Network.CHANNEL.sendToServer(
                C2SSaclosDesignation.of(false, Vec3.ZERO, false));
        serverTargetingActive = false;
    }

    public static boolean isGuiding() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            return false;
        }

        if (RVP_ClientHitlState.isDesignateMode()) {
            // 调用既有会话的统一显示入口，导弹虚拟化期间保留镜头/操控显示，不新增目标权限。
            Entity missile = RVP_ClientHitlState.resolveActiveMissile(mc);
            return missile instanceof RVP_BaseBullet bullet
                    && bullet.isAlive();
        }
        if (LocalVehiclePlayer.instance.vehicle != null
                && RVP_ClientFcsState.isDestroyed(LocalVehiclePlayer.instance.vehicle)) {
            return false;
        }

        // 离车、换车或切武器可能早于下一次客户端 Tick，绘制前再次核对上下文。
        Entity vehicle = player.getVehicle();
        return trackedFlight != null && vehicle != null && vehicle == LocalVehiclePlayer.instance.vehicle
                && vehicle.getId() == vehicleId && supportsLaserHud(resolveCurrentWeapon());
    }

    public static boolean isLaserEnabled() {
        if (RVP_ClientHitlState.isDesignateMode()) {
            return getLaserHudPos() != null;
        }
        if (LocalVehiclePlayer.instance.vehicle != null
                && RVP_ClientFcsState.isDestroyed(LocalVehiclePlayer.instance.vehicle)) {
            return false;
        }
        return laserEnabled;
    }

    @Nullable
    public static Vec3 getLaserHudPos() {
        return laserHudPos;
    }

    public static void reset() {
        syncTargetingDisabled();
        resetLocal();
    }

    private static void resetLocal() {
        laserEnabled = false;
        trackedFlight = null;
        vehicleId = -1;
        laserHudPos = null;
    }

    private static void updateVehicleContext(@Nullable Entity vehicle) {
        int nextVehicleId = vehicle != null ? vehicle.getId() : -1;
        if (nextVehicleId == vehicleId) {
            return;
        }
        // 服务端无会话时默认开启；按住按键上车也必须先明确发送关闭，而非等到曾经照射过。
        if (RVP_Keys.TOGGLE_LASER_DESIGNATION.isDown()) serverTargetingActive = true;
        syncTargetingDisabled();
        vehicleId = nextVehicleId;
        trackedFlight = null;
        laserHudPos = null;
    }

    private static boolean resolveEffectiveLaserEnabled() {
        if (LocalVehiclePlayer.instance.vehicle != null
                && RVP_ClientFcsState.isDestroyed(LocalVehiclePlayer.instance.vehicle)) {
            return false;
        }
        AbstractVehicleWeapon<?> currentWeapon = resolveCurrentWeapon();
        if (!canUseVehicleLaser(currentWeapon)) {
            return false;
        }
        // 激光键仅作按住暂停：每 Tick 读取当前按键，松开立即回到该武器的自动照射状态。
        return isAutoLaserWeapon(currentWeapon) && !RVP_Keys.TOGGLE_LASER_DESIGNATION.isDown();
    }

    @Nullable
    private static AbstractVehicleWeapon<?> resolveCurrentWeapon() {
        WeaponUnit unit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (unit == null) {
            return null;
        }
        return RVP_LaserWeapons.unwrap(unit.getCurrentWeapon().orElse(null));
    }

    private static boolean isAutoLaserWeapon(@Nullable AbstractVehicleWeapon<?> weapon) {
        if (!(weapon instanceof RVP_WeaponBase rvp)) {
            return false;
        }
        return rvp.getData().isOperatorGuided();
    }

    private static boolean canUseVehicleLaser(@Nullable AbstractVehicleWeapon<?> weapon) {
        if (!(weapon instanceof RVP_WeaponBase rvp)) {
            return false;
        }
        RVP_WeaponData data = rvp.getData();
        if (!data.isOperatorGuided()) {
            return false;
        }
        return data.getWeaponKind() == RVP_EnumWeaponKind.MISSILE
                || data.getWeaponKind() == RVP_EnumWeaponKind.BOMB;
    }
}
