package org.ywzj.rvp.client.state;

import com.mojang.logging.LogUtils;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.util.Mth;
import org.ywzj.rvp.client.RVP_Keys;
import org.ywzj.rvp.client.shader.TVMissileVideoPostHandler;
import org.ywzj.rvp.config.RVP_ThermalColor;
import org.ywzj.rvp.debug.RVP_DebugFlags;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.guidance.RVP_EnumHitlControlMode;
import org.ywzj.rvp.guidance.RVP_TvVideoModeMask;
import org.ywzj.rvp.network.C2SExitHitlView;
import org.ywzj.rvp.network.C2SHitlDesignate;
import org.ywzj.rvp.network.C2SHitlDetonate;
import org.ywzj.rvp.network.C2SHitlSteeringInput;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.weapon.data.RVP_GuidanceDataHITL;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.client.shader.ThermalHandler;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.List;

public class RVP_ClientHitlState {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final int ENTITY_WAIT_TICKS = 80;
    private static final int VEHICLE_WAIT_TICKS = 8;
    private static final int EXIT_CLICK_GUARD_TICKS = 4;
    /** 消费右键时的客户端世界，保护窗口仅在该世界有效。 */
    private static @Nullable ClientLevel rightClickGuardLevel;
    /** 消费右键的世界刻，用于在同一世界内屏蔽随后两刻的余留输入。 */
    private static long rightClickConsumedTick;
    /** Shared range for HUD crosshair, designation, and virtual sky aim points. */
    public static final double DESIGNATE_AIM_RANGE = org.ywzj.rvp.guidance.RVP_HitlTvTargeting.DESIGNATE_AIM_RANGE;
    /** HITL 独立倍率范围与滚轮步进；倍率只影响电视画面，不写回武器站 zoom。 */
    private static final float HITL_ZOOM_MIN = 1.0f;
    private static final float HITL_ZOOM_MAX = 8.0f;
    private static final float HITL_ZOOM_STEP = 1.25f;

    /** 视频终结后的独立显示计时，不延长远程地图或导弹控制会话。 */
    private static final RVP_HitlSignalLossPresentation signalLoss = new RVP_HitlSignalLossPresentation();
    /** 旧服务端仍会重发自动入镜，记住本世界最近结束的镜头。手动回看不受限制。 */
    private static final java.util.ArrayDeque<Integer> retiredViews = new java.util.ArrayDeque<>();
    private static int activeMissileId = -1;
    private static RVP_EnumHitlControlMode controlMode = RVP_EnumHitlControlMode.VIEW;
    private static int entityWaitTicks;
    private static int vehicleWaitTicks;
    /** 跟随服务端入镜包，客户端不能自行切换来源。 */
    private static boolean handheldView;
    private static int exitClickGuardTicks;
    private static boolean missileEntitySeen;
    private static int controlSeq;
    private static boolean viewTypeCaptured;
    private static LocalVehiclePlayer.ViewType prevViewType;
    private static RVP_EnumVideoMode videoMode = RVP_EnumVideoMode.COLOR;
    private static boolean videoModeUserSelected;
    /** 当前弹头画面的独立热像颜色选择。0 为数据列表中的首项。 */
    private static List<RVP_ThermalColor> videoThermalColors = RVP_TvVideoModeMask.THERMAL_COLORS;
    private static int videoThermalIndex;
    /** 当前弹头画面的固定倍率，0 表示使用滚轮倍率。 */
    private static float fixedVideoZoom;
    /** 缓存数据对象，切换或热重载时重新选择画面选项。 */
    private static RVP_WeaponData videoWeapon;
    /** 独立摇杆输入；回中使用单调时间，网络仍每个逻辑刻发送一次。 */
    private static final RVP_HitlSteeringInput steering = new RVP_HitlSteeringInput();
    private static float lookOffsetYaw;
    private static float lookOffsetPitch;
    private static float displayLookOffsetYaw;
    private static float displayLookOffsetPitch;
    private static final float LOOK_OFFSET_TAU = 0.055f;
    private static boolean initialDesignateSent;
    /** 可变倍率的弹头画面每次入镜从 1 倍开始。 */
    private static float hitlZoom = HITL_ZOOM_MIN;
    /** 本次入镜的起始 gameTime，用于“发射 2 秒内未按 R 标记”提示。 */
    private static long launchTick = -1L;
    /** 本次入镜后玩家是否成功按过 R 标记；用于关闭延迟提示。 */
    private static boolean redesignatePressedSinceLaunch;
    @Nullable
    private static Vec3 clientDesignatedPos;
    private static int clientDesignatedEntityId = -1;
    /** 服务端确认的锁定/脱锁原因。 */
    private static org.ywzj.rvp.hitl.RVP_HitlLockSnapshot.Status lockStatus = org.ywzj.rvp.hitl.RVP_HitlLockSnapshot.Status.NONE;
    /** DIRCM 白闪结束后的剩余禁锁期，随服务端快照更新。 */
    private static int noRedesignateTicks;
    private static boolean hitlLinkBlocked;
    /** DIRCM 对 HITL 弹的临时干扰状态（服务端 S2CHitlLinkState 同步，驱动白闪滤镜）。 */
    private static boolean dircmJam;
    private static int dircmJamRemainTick;
    private static int dircmJamTotalTick;
    @Nullable
    private static Vec3 clientAimPoint;
    /** 当前 TV 实体锁点的稳定 OBB 身份，与目标实体 ID 一并使用。 */
    private static org.ywzj.rvp.util.RVP_NamedVehicleObbs.Key clientDesignatedObb;
    /** Updated once per client tick for hot-path particle suppression (no getEntity in particle spawn). */
    private static boolean particleSuppressActive;
    private static double particleSuppressX;
    private static double particleSuppressY;
    private static double particleSuppressZ;
    /**
     * 抑制球半径平方（动态）：尾迹生成点在弹体后 missle_native_trail_offset（默认 3 格），
     * 高速弹单 tick 位移可达数格——固定 4.5 格球会漏抑制尾段，按"弹速 + 偏移 + 余量"扩展。
     */
    private static double particleSuppressRadiusSq = 20.25D;

    public static boolean isActive() {
        return activeMissileId >= 0;
    }

    public static void markRightClickConsumed(ClientLevel level) {
        rightClickGuardLevel = level;
        rightClickConsumedTick = level.getGameTime();
    }

    public static boolean isRightClickGuardActive(ClientLevel level) {
        if (level != rightClickGuardLevel) {
            return false;
        }
        long elapsed = level.getGameTime() - rightClickConsumedTick;
        if (elapsed < 0 || elapsed > 2) {
            // 服务器回拨时间或窗口结束后消费该状态，后续刻不会重新进入保护。
            rightClickGuardLevel = null;
            return false;
        }
        return true;
    }

    public static boolean isMouseSteering() {
        return isActive() && controlMode == RVP_EnumHitlControlMode.MOUSE;
    }

    public static boolean isDesignateMode() {
        return isActive() && controlMode == RVP_EnumHitlControlMode.DESIGNATE;
    }

    /** 动作条与输入入口共享禁锁条件，干扰期仍展示按键但按禁用状态绘制。 */
    public static boolean canRedesignate() {
        return isDesignateMode() && !hitlLinkBlocked && !dircmJam && noRedesignateTicks <= 0;
    }

    /**
     * 是否应闪烁“按 R 锚定目标点”提示：本次入镜是指令线弹、发射后已超过 2 秒，
     * 且玩家尚未成功按过 R。自动指定仍照常执行，本提示只提醒玩家主动确认锁点。
     */
    public static boolean shouldPromptDesignateKey() {
        if (!isDesignateMode() || redesignatePressedSinceLaunch || launchTick < 0L) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc.level != null && mc.level.getGameTime() - launchTick >= 40L;
    }

    public static float getLookOffsetYaw() {
        return isDesignateMode() ? displayLookOffsetYaw : lookOffsetYaw;
    }

    public static float getLookOffsetPitch() {
        return isDesignateMode() ? displayLookOffsetPitch : lookOffsetPitch;
    }

    /** Frame-rate smoothing for SACLOS+TV crosshair offset (called from camera pose update). */
    public static void tickDesignateLookOffset(float dtSeconds) {
        if (!isDesignateMode()) {
            displayLookOffsetYaw = lookOffsetYaw;
            displayLookOffsetPitch = lookOffsetPitch;
            return;
        }
        if (dtSeconds <= 0f) {
            displayLookOffsetYaw = lookOffsetYaw;
            displayLookOffsetPitch = lookOffsetPitch;
            return;
        }
        float alpha = 1f - (float) Math.exp(-dtSeconds / LOOK_OFFSET_TAU);
        displayLookOffsetYaw = Mth.wrapDegrees(
                displayLookOffsetYaw + Mth.wrapDegrees(lookOffsetYaw - displayLookOffsetYaw) * alpha);
        displayLookOffsetPitch += (lookOffsetPitch - displayLookOffsetPitch) * alpha;
    }

    public static int getActiveMissileId() {
        return activeMissileId;
    }

    /** 当前人在回路画面倍率（1 = 不放大）。 */
    public static float getHitlZoom() {
        return fixedVideoZoom > 0f ? fixedVideoZoom : hitlZoom;
    }

    /** 滚轮调整画面倍率：向上（正增量）放大、向下缩小；只改 HITL 状态，不触及武器站 zoom。 */
    public static void adjustHitlZoom(double scrollDelta) {
        if (scrollDelta == 0.0 || fixedVideoZoom > 0f) {
            return;
        }
        hitlZoom = Mth.clamp(hitlZoom * (float) Math.pow(HITL_ZOOM_STEP, scrollDelta),
                HITL_ZOOM_MIN, HITL_ZOOM_MAX);
    }

    public static int getClientDesignatedEntityId() {
        return clientDesignatedEntityId;
    }

    public static boolean isHitlLinkBlocked() {
        return hitlLinkBlocked;
    }

    public static void onHitlLinkState(int missileEntityId, boolean blocked, boolean severed) {
        if (missileEntityId != activeMissileId) {
            return;
        }
        hitlLinkBlocked = blocked;
        if (severed) {
            // 调用既有视频结束流程；彻底断链时接续临时阻断的雪花。
            endFeed(missileEntityId);
        } else {
            // 调用显示时钟更新瞬时阻断；同一阻断的重复快照不重新渐入。
            signalLoss.setBlocked(Minecraft.getInstance().level, blocked, System.nanoTime());
        }
    }

    public static void onHitlDircmJam(int missileEntityId, boolean jam, int remainTick, int totalTick) {
        if (missileEntityId != activeMissileId) {
            return;
        }
        dircmJam = jam;
        dircmJamRemainTick = jam ? Math.max(0, remainTick) : 0;
        dircmJamTotalTick = jam ? Math.max(1, totalTick) : 0;
    }

    /** 只接受当前镜头的服务端结果，拒绝请求也能清除旧实体框。 */
    public static void onHitlLockState(int missileEntityId, org.ywzj.rvp.hitl.RVP_HitlLockSnapshot lock) {
        if (missileEntityId != activeMissileId) return;
        clientDesignatedEntityId = lock.entityId();
        clientDesignatedObb = lock.obb();
        clientDesignatedPos = lock.point();
        lockStatus = lock.status();
        noRedesignateTicks = lock.noRedesignateTicks();
    }

    /** 只返回服务端确认的坐标锁，排除遮挡后保留的最后可见点。 */
    @Nullable
    public static Vec3 getConfirmedGroundLock() {
        return lockStatus == org.ywzj.rvp.hitl.RVP_HitlLockSnapshot.Status.POINT ? clientDesignatedPos : null;
    }

    /** 沿用紧凑侧栏缩写，状态不再由客户端本地实体 ID 猜测。 */
    public static String getLockStatusLabel() {
        return switch (lockStatus) {
            case ENTITY -> "ENT";
            case POINT -> "PNT";
            case SMOKE -> "SMK";
            case OCCLUDED -> "LOS";
            case SPEED -> "SPD";
            case DIRCM -> "JAM " + (noRedesignateTicks + 19) / 20;
            default -> "--";
        };
    }

    /** 是否正被 DIRCM 干扰（HITL 白闪滤镜驱动，与雪花互斥）。 */
    public static boolean isDircmJammed() {
        return dircmJam && !hitlLinkBlocked;
    }

    /** DIRCM 干扰剩余 tick（客户端白闪消退计时）。 */
    public static int getDircmJamRemainTick() {
        return dircmJamRemainTick;
    }

    /** DIRCM 干扰总时长 tick（白闪进度计算基准）。 */
    public static int getDircmJamTotalTick() {
        return dircmJamTotalTick;
    }

    public static boolean shouldHideActiveMissileVfx(Entity entity) {
        // 调用共用 ID 门，远程克隆和本地实体使用同一 HITL 身份。
        return entity != null && shouldHideActiveMissileVfx(entity.getId());
    }

    /** 缓存喷焰也按实体 ID 排除自身，不依赖本帧相机是否已拿到本地或远端实体对象。 */
    public static boolean shouldHideActiveMissileVfx(int entityId) {
        return isActive() && entityId == activeMissileId;
    }

    public static boolean shouldSuppressParticleNearActiveMissile(double x, double y, double z) {
        if (!particleSuppressActive) {
            return false;
        }
        double dx = x - particleSuppressX;
        double dy = y - particleSuppressY;
        double dz = z - particleSuppressZ;
        return dx * dx + dy * dy + dz * dz <= particleSuppressRadiusSq;
    }

    public static RVP_EnumHitlControlMode getControlMode() {
        return controlMode;
    }

    public static RVP_EnumVideoMode getVideoMode() {
        return videoMode;
    }

    public static RVP_ThermalColor getVideoThermalColor() {
        return videoThermalColors.get(videoThermalIndex);
    }

    private static void resetVideoOptics() {
        videoWeapon = null;
        videoThermalColors = RVP_TvVideoModeMask.THERMAL_COLORS;
        videoThermalIndex = 0;
        fixedVideoZoom = 0f;
        hitlZoom = HITL_ZOOM_MIN;
    }

    private static void updateVideoOptics(RVP_MissileEntity missile) {
        var weapon = missile.getResolvedWeaponConfig();
        if (weapon == null || videoWeapon == weapon) return;
        videoWeapon = weapon;
        var videoGuidance = weapon.getGuidanceData();
        List<String> modes = videoGuidance.getMissileViewVideoModes();
        if (modes.isEmpty() && videoGuidance instanceof RVP_GuidanceDataHITL hitl) {
            modes = hitl.getHitlVideoModes();
        }
        videoThermalColors = RVP_TvVideoModeMask.thermalColors(modes);
        videoThermalIndex = 0;
        float requested = videoGuidance.getMissileViewFixedZoom();
        fixedVideoZoom = requested > 0f ? Mth.clamp(requested, HITL_ZOOM_MIN, HITL_ZOOM_MAX) : 0f;
    }

    public static float getHitlYaw() {
        steering.advance(System.nanoTime());
        return steering.yaw();
    }

    public static float getHitlPitch() {
        steering.advance(System.nanoTime());
        return steering.pitch();
    }

    static void retireView(int id, RVP_EnumHitlControlMode mode) {
        if (id < 0 || mode == RVP_EnumHitlControlMode.VIEW) return;
        // 只保留编号，不延长实体和地图生命周期。覆盖连续切换时积压的五刻重发。
        if (retiredViews.size() >= 32) retiredViews.removeFirst();
        retiredViews.addLast(id);
    }

    public static void enter(int missileEntityId, RVP_EnumHitlControlMode mode) {
        enter(missileEntityId, mode, false);
    }

    public static void enter(int missileEntityId, RVP_EnumHitlControlMode mode, boolean handheld) {
        if (mode != RVP_EnumHitlControlMode.VIEW && retiredViews.contains(missileEntityId)) return;
        // 服务端入镜重发是可靠性兜底，不能重置已确认的锁点、离轴游标或再次自动指定。
        if (activeMissileId == missileEntityId && controlMode == mode) return;
        if (activeMissileId != missileEntityId) retireView(activeMissileId, controlMode);
        // 新视频优先，不能被上一发导弹的失图计时遮挡。
        signalLoss.clear();
        // 同弹重发不清额外地图，切弹则先通知服务端释放旧会话。
        org.ywzj.rvp.client.hitl.RVP_ClientHitlRemoteView.onEnter(missileEntityId);
        boolean missileChanged = activeMissileId != missileEntityId;
        RVP_ClientHitlCamera.reset();
        if (activeMissileId < 0 && missileEntityId >= 0 && !viewTypeCaptured) {
            viewTypeCaptured = true;
            prevViewType = LocalVehiclePlayer.instance.viewType;
        }
        activeMissileId = missileEntityId;
        handheldView = handheld;
        controlMode = mode != null ? mode : RVP_EnumHitlControlMode.VIEW;
        entityWaitTicks = 0;
        vehicleWaitTicks = 0;
        exitClickGuardTicks = EXIT_CLICK_GUARD_TICKS;
        missileEntitySeen = false;
        controlSeq = 0;
        steering.reset();
        lookOffsetYaw = 0f;
        lookOffsetPitch = 0f;
        displayLookOffsetYaw = 0f;
        displayLookOffsetPitch = 0f;
        initialDesignateSent = false;
        launchTick = -1L;
        redesignatePressedSinceLaunch = false;
        clientDesignatedPos = null;
        clientDesignatedEntityId = -1;
        clientDesignatedObb = null;
        lockStatus = org.ywzj.rvp.hitl.RVP_HitlLockSnapshot.Status.NONE;
        noRedesignateTicks = 0;
        hitlLinkBlocked = false;
        dircmJam = false;
        dircmJamRemainTick = 0;
        dircmJamTotalTick = 0;
        clientAimPoint = null;
        // 预激活发射点粒子抑制（替换原 clear）：枪口烟/火花 burst 早于导弹实体同步到达，
        // 见 preactivateParticleSuppressFromVehicle 注释
        preactivateParticleSuppressFromVehicle();
        if (missileChanged) {
            videoMode = RVP_EnumVideoMode.COLOR;
            videoModeUserSelected = false;
            resetVideoOptics();
            launchTick = Minecraft.getInstance().level != null
                    ? Minecraft.getInstance().level.getGameTime() : -1L;
            redesignatePressedSinceLaunch = false;
        }
        // 入镜前用于载具锁定、热像的点击不能作为新导弹的重新指定或视频切换。
        while (RVP_Keys.HITL_REDESIGNATE.consumeClick()) {}
        while (RVP_Keys.HITL_SWITCH_VIDEO_MODE.consumeClick()) {}
        while (RVP_Keys.HITL_EXIT.consumeClick()) {
            // Drain the fire-click residue when TV enter is bound to the same mouse button as exit.
        }
    }

    /** 视频结束先完全释放远程会话，再显示独立 NO IMAGE；过期旧弹消息不能影响新弹。 */
    public static void endFeed(int missileEntityId) {
        endFeed(missileEntityId, false);
    }

    /** 收到本弹实际爆炸或按下引爆键时，立即显示全不透明雪花。 */
    public static void onDetonation(int missileEntityId) {
        endFeed(missileEntityId, true);
    }

    private static void endFeed(int missileEntityId, boolean detonated) {
        if (missileEntityId < 0 || missileEntityId != activeMissileId) return;
        Minecraft mc = Minecraft.getInstance();
        // 下车后到达的结束包不能把正常视角重新盖成雪花。
        boolean showEnd = RVP_HitlSignalLossPresentation.shouldBegin(activeMissileId, missileEntityId,
                isMouseSteering() || isDesignateMode() || RVP_ClientOpticalState.isViewing(missileEntityId),
                mc.player != null && mc.player.getVehicle() instanceof AbstractVehicle);
        // 调用原有退出流程，立即归还相机/热成像/区块，提示不保留导弹实体。
        if (showEnd) {
            clearSession(true);
            long now = System.nanoTime();
            if (detonated) signalLoss.detonate(mc.level, now);
            else signalLoss.endLink(mc.level, now);
        } else {
            clear();
        }
    }

    /** GUI 查询独立失图状态；世界改变或一秒到期自动失效。 */
    public static boolean isNoImage(Object currentWorld) {
        return signalLoss.isVisible(currentWorld, System.nanoTime());
    }

    /** GUI 读取链路阻断与结束共用的透明度。 */
    public static float getSnowOpacity(Object currentWorld) {
        return signalLoss.opacity(currentWorld, System.nanoTime());
    }

    public static void clear() {
        signalLoss.clear();
        clearSession(true);
    }

    /** 世界卸载或断线时销毁旧会话，包括普通退出电视视角必须保留的短暂输入保护。 */
    public static void clearForWorldChange() {
        rightClickGuardLevel = null;
        retiredViews.clear();
        signalLoss.clear();
        clearSession(false);
    }

    /** 释放操控与镜头；终结提示可以在释放后接着播放。 */
    private static void clearSession(boolean notifyServer) {
        handheldView = false;
        if (notifyServer) retireView(activeMissileId, controlMode);
        boolean thermalView = isActive() && videoMode == RVP_EnumVideoMode.THERMAL;
        // 退出镜头时回收额外缓存；世界卸载后的旧会话不再向当前连接发心跳。
        org.ywzj.rvp.client.hitl.RVP_ClientHitlRemoteView.clear(notifyServer);
        RVP_ClientHitlCamera.reset();
        activeMissileId = -1;
        controlMode = RVP_EnumHitlControlMode.VIEW;
        entityWaitTicks = 0;
        vehicleWaitTicks = 0;
        exitClickGuardTicks = 0;
        missileEntitySeen = false;
        controlSeq = 0;
        videoMode = RVP_EnumVideoMode.COLOR;
        videoModeUserSelected = false;
        resetVideoOptics();
        TVMissileVideoPostHandler.setActive(false);
        if (thermalView) ThermalHandler.setActive(false);
        LocalVehiclePlayer.instance.thermalImaging = false;
        steering.reset();
        lookOffsetYaw = 0f;
        lookOffsetPitch = 0f;
        displayLookOffsetYaw = 0f;
        displayLookOffsetPitch = 0f;
        initialDesignateSent = false;
        launchTick = -1L;
        redesignatePressedSinceLaunch = false;
        clientDesignatedPos = null;
        clientDesignatedEntityId = -1;
        clientDesignatedObb = null;
        lockStatus = org.ywzj.rvp.hitl.RVP_HitlLockSnapshot.Status.NONE;
        noRedesignateTicks = 0;
        hitlLinkBlocked = false;
        dircmJam = false;
        dircmJamRemainTick = 0;
        dircmJamTotalTick = 0;
        clientAimPoint = null;
        clearParticleSuppressCache();
        if (viewTypeCaptured) {
            viewTypeCaptured = false;
            if (prevViewType != null) {
                LocalVehiclePlayer.instance.viewType = prevViewType;
            }
            prevViewType = null;
        }
    }

    public static void tick(Minecraft mc, LocalPlayer player) {
        if (activeMissileId < 0) {
            if (player == null || !(player.getVehicle() instanceof AbstractVehicle)) signalLoss.clear();
            clearParticleSuppressCache();
            return;
        }
        if (mc.level == null || player == null) {
            clear();
            return;
        }
        if (handheldView && (player.isPassenger() || !player.isAlive() || player.isSpectator())) {
            clear();
            return;
        }
        if (!handheldView && !(player.getVehicle() instanceof AbstractVehicle)) {
            if (++vehicleWaitTicks > VEHICLE_WAIT_TICKS) {
                clear();
                return;
            }
        } else {
            vehicleWaitTicks = 0;
        }

        // 调用会话限定的真实/虚拟显示入口，真实实体移除后电视镜头继续跟随原飞行身份。
        Entity e = resolveActiveMissile(mc);
        RVP_MissileEntity missile = e instanceof RVP_MissileEntity m ? m : null;
        if (missile != null) {
            if (missile.isRemoved()) {
                endFeed(activeMissileId);
                return;
            }
            updateVideoOptics(missile);
            if (!missileEntitySeen) {
                // 虚拟摇杆：偏移量以 0 为基准（直飞），不继承弹体朝向——
                // 导弹出膛后保持沿出膛方向直飞，直到玩家施加转向偏移
                steering.reset();
                RVP_ClientHitlCamera.onMissileAcquired(missile);
                missileEntitySeen = true;
                if (launchTick < 0L && mc.level != null) {
                    launchTick = mc.level.getGameTime();
                }
                if (!videoModeUserSelected) {
                    videoMode = resolveInitialVideoMode(missile);
                }
                if (isDesignateMode() && clientDesignatedPos == null && !dircmJam && noRedesignateTicks <= 0) {
                    redesignateTargetAtCrosshair(mc, missile);
                    initialDesignateSent = true;
                }
            }
            entityWaitTicks = 0;
            // EntityCulling 等 tick 剔除 mod 会把相机前方 2 格以外的弹体当成不可见实体跳过客户端 tick，
            // 导致 HITL 镜头停在发射点；noCulling 是这类 mod 的通用兼容开关，只在本会话期间打开。
            missile.noCulling = true;
            videoMode = videoModeUserSelected
                    ? normalizeVideoMode(missile, videoMode)
                    : resolveInitialVideoMode(missile);
            updateParticleSuppressCache(missile);
        } else if (missileEntitySeen) {
            // 远程会话短暂缺包时保留最后镜头；真实销毁仍由服务端立即结束。
            if (org.ywzj.rvp.client.hitl.RVP_ClientHitlRemoteView.waitForMissile(activeMissileId)) return;
            endFeed(activeMissileId);
            return;
        } else {
            // 导弹实体同步等待窗口：保留 enter() 预激活的发射点抑制球，
            // 覆盖枪口烟 burst；超时仍无实体才整体 clear
            if (++entityWaitTicks > ENTITY_WAIT_TICKS) {
                clear();
                return;
            }
        }

        if (missile != null) tickModeSwitch(missile);
        TVMissileVideoPostHandler.setActive(videoMode == RVP_EnumVideoMode.BW);
        LocalVehiclePlayer.instance.viewType = LocalVehiclePlayer.ViewType.SCOPE;
        boolean thermal = videoMode == RVP_EnumVideoMode.THERMAL;
        LocalVehiclePlayer.instance.thermalImaging = thermal;
        // 弹头画面独立使用热像后处理，宿主武器站可以没有热像仪。
        if (ThermalHandler.isActive() != thermal) ThermalHandler.setActive(thermal);

        if (tickExitClick(mc) && missile != null && missile.rvp$isHitlRightClickDetonate()) {
            // 为本世界内同一次引爆点击保留短保护。
            markRightClickConsumed(mc.level);
            RVP_Network.CHANNEL.sendToServer(C2SHitlDetonate.of(activeMissileId));
            onDetonation(activeMissileId);
            return;
        }
        if (missile != null) {
            RVP_ClientHitlCamera.tickSeekerBody(missile);
            tickScopeAim(mc, missile);
            tickDesignateKey(mc, missile);
        }
        if (controlMode == RVP_EnumHitlControlMode.MOUSE) {
            // 按真实时间回中，不在发送前统一削减本刻的新输入。
            steering.advance(System.nanoTime());
            if (hitlLinkBlocked) {
                // HITL 转向链诊断：链路阻断时转向输入被丢弃（不发 C2S），日志留痕供对照
                if (RVP_DebugFlags.HITL.isEnabled()) {
                    LOGGER.info("[RVP-HITL][C] 链路阻断，未发送 yaw={} pitch={}",
                            steering.yaw(), steering.pitch());
                }
                return;
            }
            controlSeq++;
            RVP_Network.CHANNEL.sendToServer(C2SHitlSteeringInput.of(
                    activeMissileId, steering.yaw(), steering.pitch(), controlSeq));
            if (RVP_DebugFlags.HITL.isEnabled()) {
                LOGGER.info("[RVP-HITL][C] 发送 seq={} yaw={} pitch={}",
                        controlSeq, steering.yaw(), steering.pitch());
            }
        }
    }

    public static void applySteeringDelta(double pYRot, double pXRot) {
        if (hitlLinkBlocked) {
            return;
        }
        // 保留鼠标实际位移与总舵量限制，消除依赖帧数的单帧裁切。
        steering.add(pYRot, pXRot, System.nanoTime());
    }

    /** BF2-style TV: offset crosshair within seeker FOV relative to missile body. */
    public static void applyLookOffsetDelta(double pYRot, double pXRot, float maxOffsetDeg) {
        if (hitlLinkBlocked) {
            return;
        }
        float yawStep = Mth.clamp((float) (pYRot * 0.15f), -4.0f, 4.0f);
        float pitchStep = Mth.clamp((float) (pXRot * 0.15f), -4.0f, 4.0f);
        float limit = Math.max(maxOffsetDeg, 1f);
        lookOffsetYaw = Mth.clamp(lookOffsetYaw + yawStep, -limit, limit);
        lookOffsetPitch = Mth.clamp(lookOffsetPitch + pitchStep, -limit, limit);
    }

    @Nullable
    public static Vec3 getClientDesignatedPos() {
        return clientDesignatedPos;
    }

    @Nullable
    /** HUD 以相同 OBB 身份逐帧取点，不再回到载具中心；骨消失则保留最后一点。 */
    public static Vec3 resolveClientDesignatedPoint(Entity target) {
        if (target instanceof AbstractVehicle vehicle && clientDesignatedObb != null) {
            var box = org.ywzj.rvp.util.RVP_NamedVehicleObbs.resolve(vehicle, clientDesignatedObb);
            if (box != null) clientDesignatedPos = box.center();
            return clientDesignatedPos;
        }
        return org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(target);
    }

    public static Vec3 getClientAimPoint() {
        return clientAimPoint;
    }

    /** Press R in TV SACLOS: designate / re-designate target at current crosshair (never turns guidance off). */
    public static void redesignateTargetAtCrosshair(Minecraft mc, RVP_MissileEntity missile) {
        if (hitlLinkBlocked || dircmJam || noRedesignateTicks > 0) return;
        float aimYaw = RVP_ClientHitlCamera.getAimYaw();
        float aimPitch = RVP_ClientHitlCamera.getAimPitch();
        HitResult hit = RVP_ClientHitlUtil.raycastFromBodyAim(
                mc, missile, aimYaw, aimPitch, DESIGNATE_AIM_RANGE, true);
        if (hit != null && hit.getType() == HitResult.Type.ENTITY && hit instanceof EntityHitResult entityHit
                && entityHit.getEntity() != null) {
            // 非 pickable 的烟体也拦住点选，向服务端请求烟中心点，由服务端一次性取偏移点。
            if (org.ywzj.rvp.countermeasure.RVP_CountermeasureState.isOpticalObstruction(entityHit.getEntity())) {
                RVP_Network.CHANNEL.sendToServer(C2SHitlDesignate.point(activeMissileId,
                        entityHit.getEntity().getBoundingBox().getCenter()));
                return;
            }
            int entityId = entityHit.getEntity().getId();
            // 具名载具优先锁定离轴射线命中的 OBB；无结构模型的实体沿用原选点。
            Vec3 point = org.ywzj.rvp.util.RVP_AimPointResolver
                    .resolveLargestObbCenter(entityHit.getEntity());
            if (entityHit instanceof RVP_HitlVehicleHitResult precise
                    && entityHit.getEntity() instanceof AbstractVehicle vehicle) {
                // 同一载具按 R 可直接改选另一 OBB，不沿用旧的“同目标切回中心点”分支。
                var box = org.ywzj.rvp.util.RVP_NamedVehicleObbs.resolve(vehicle, precise.key());
                if (box != null) {
                    RVP_Network.CHANNEL.sendToServer(C2SHitlDesignate.entity(
                            activeMissileId, entityId, box.center(), precise.key()));
                    return;
                }
            }
            if (clientDesignatedEntityId == entityId) {
                RVP_Network.CHANNEL.sendToServer(C2SHitlDesignate.point(activeMissileId, point));
                return;
            }
            RVP_Network.CHANNEL.sendToServer(C2SHitlDesignate.entity(activeMissileId, entityId, point));
            return;
        }
        // 一次按键只取一次射线。区块同步或镜头插值变化时也沿用这次命中的表面。
        Vec3 point = hit != null ? hit.getLocation() : null;
        if (point == null) {
            return;
        }
        RVP_Network.CHANNEL.sendToServer(hit.getType() == HitResult.Type.MISS
                ? C2SHitlDesignate.rayEnd(activeMissileId, point)
                : C2SHitlDesignate.point(activeMissileId, point));
    }

    @Nullable
    public static Vec3 resolveLiveAimPoint(Minecraft mc, RVP_MissileEntity missile) {
        return RVP_ClientHitlUtil.resolveAimPoint(
                mc, missile,
                RVP_ClientHitlCamera.getAimYaw(),
                RVP_ClientHitlCamera.getAimPitch(),
                DESIGNATE_AIM_RANGE,
                false);
    }

    private static void tickDesignateKey(Minecraft mc, RVP_MissileEntity missile) {
        if (!isDesignateMode()) {
            return;
        }
        while (RVP_Keys.HITL_REDESIGNATE.consumeClick()) {
            // 即使禁锁也消费按键，不能在倒计时结束后补发干扰期积压的指定请求。
            if (!hitlLinkBlocked && !dircmJam && noRedesignateTicks <= 0) {
                redesignatePressedSinceLaunch = true;
                redesignateTargetAtCrosshair(mc, missile);
            }
        }
    }

    private static void tickScopeAim(Minecraft mc, RVP_MissileEntity missile) {
        Vec3 aimPoint = resolveLiveAimPoint(mc, missile);
        if (aimPoint == null) {
            return;
        }
        clientAimPoint = aimPoint;

        LocalVehiclePlayer lvp = LocalVehiclePlayer.instance;
        WeaponUnit weaponUnit = lvp.getWeaponUnit();
        if (weaponUnit != null) {
            weaponUnit.weaponHitPosO = aimPoint;
            weaponUnit.weaponHitPos = aimPoint;
        }
        lvp.aimLocationDistance = missile.position().distanceTo(aimPoint);
        lvp.outOfRangeFinding = false;
    }

    private static void updateParticleSuppressCache(RVP_MissileEntity missile) {
        particleSuppressActive = true;
        particleSuppressX = missile.getX();
        particleSuppressY = missile.getY();
        particleSuppressZ = missile.getZ();
        // 动态抑制半径：尾迹生成点在弹体后（missle_native_trail_offset 默认 3 格），高速弹
        // 单 tick 位移可达数格——固定 4.5 格球会漏抑制尾段，按"弹速 + 偏移 + 余量"扩展
        particleSuppressRadiusSq = Math.max(20.25D,
                Math.pow(missile.getDeltaMovement().length() + 5.5D, 2));
    }

    private static void clearParticleSuppressCache() {
        particleSuppressActive = false;
        particleSuppressRadiusSq = 20.25D;
    }

    /**
     * 进入导弹视角时用<b>发射车位置</b>立即预激活粒子抑制球。
     *
     * <p>时序：服务端先发 {@code S2CEnterHitlView}、后发开火广播包，而导弹实体的
     * AddEntity 同步在 tick 末才到达——期间本体枪口烟/火花 burst
     * （{@code AbstractVehicleWeapon.onClientFire}）已喷出，若屏蔽球未激活则永久漏出
     * （burst 寿命仅 5/10 tick）。出膛点在发射车武器站上，用载具位置 + 放大半径
     * （8 格）覆盖；导弹实体同步后由 {@link #updateParticleSuppressCache} 切回导弹跟随。</p>
     */
    private static void preactivateParticleSuppressFromVehicle() {
        LocalVehiclePlayer lvp = LocalVehiclePlayer.instance;
        if (lvp == null || lvp.vehicle == null) {
            clearParticleSuppressCache();
            return;
        }
        particleSuppressActive = true;
        particleSuppressX = lvp.vehicle.getX();
        particleSuppressY = lvp.vehicle.getY();
        particleSuppressZ = lvp.vehicle.getZ();
        particleSuppressRadiusSq = 64.0D;
    }

    public static void exitView(Minecraft mc) {
        if (!isActive() || mc.level == null) return;
        // 退出后收到的同一次点击不能切换载具倍率。
        markRightClickConsumed(mc.level);
        RVP_Network.CHANNEL.sendToServer(C2SExitHitlView.of(activeMissileId));
        clear();
    }

    private static boolean tickExitClick(Minecraft mc) {
        if (exitClickGuardTicks > 0) {
            exitClickGuardTicks--;
            while (RVP_Keys.HITL_EXIT.consumeClick()) {
                // Swallow delayed clicks from the launch press during the short post-enter guard window.
            }
            return false;
        }
        return RVP_Keys.HITL_EXIT.consumeClick();
    }

    private static void tickModeSwitch(RVP_MissileEntity missile) {
        if (!RVP_Keys.HITL_SWITCH_VIDEO_MODE.consumeClick()) {
            return;
        }
        if (videoMode == RVP_EnumVideoMode.THERMAL && videoThermalIndex + 1 < videoThermalColors.size()) {
            videoThermalIndex++;
        } else {
            videoThermalIndex = 0;
            videoMode = nextVideoMode(missile, videoMode);
        }
        videoModeUserSelected = true;
    }

    /** 查找当前已经建立的电视会话弹体，视觉缓存只提供画面，C2S 仍由服务端校验归属。 */
    @org.jetbrains.annotations.Nullable
    public static RVP_MissileEntity resolveActiveMissile(Minecraft mc) {
        if (mc.level == null || activeMissileId < 0) return null;
        Entity real = mc.level.getEntity(activeMissileId);
        if (real instanceof RVP_MissileEntity missile && missile.isAlive()) return missile;
        // 调用独立显示缓存，代理不入世界，不进入雷达或通用目标枚举。
        return org.ywzj.rvp.client.state.remotevisibility.RVP_ClientVirtualMissileVisualState.controlVisual(
                activeMissileId, mc.getFrameTime());
    }

    private static RVP_EnumVideoMode normalizeVideoMode(RVP_MissileEntity missile, RVP_EnumVideoMode preferred) {
        if (isModeAllowed(missile, preferred)) {
            return preferred;
        }
        return resolveInitialVideoMode(missile);
    }

    private static RVP_EnumVideoMode resolveInitialVideoMode(RVP_MissileEntity missile) {
        int defaultMode = missile.rvp$getDefaultHitlVideoMode();
        if ((defaultMode & RVP_MissileEntity.HITL_MODE_COLOR) != 0 && isModeAllowed(missile, RVP_EnumVideoMode.COLOR)) {
            return RVP_EnumVideoMode.COLOR;
        }
        if ((defaultMode & RVP_MissileEntity.HITL_MODE_BW) != 0 && isModeAllowed(missile, RVP_EnumVideoMode.BW)) {
            return RVP_EnumVideoMode.BW;
        }
        if ((defaultMode & RVP_MissileEntity.HITL_MODE_THERMAL) != 0 && isModeAllowed(missile, RVP_EnumVideoMode.THERMAL)) {
            return RVP_EnumVideoMode.THERMAL;
        }
        if (isModeAllowed(missile, RVP_EnumVideoMode.COLOR)) {
            return RVP_EnumVideoMode.COLOR;
        }
        if (isModeAllowed(missile, RVP_EnumVideoMode.BW)) {
            return RVP_EnumVideoMode.BW;
        }
        return RVP_EnumVideoMode.THERMAL;
    }

    private static RVP_EnumVideoMode nextVideoMode(RVP_MissileEntity missile, RVP_EnumVideoMode current) {
        RVP_EnumVideoMode[] order = RVP_EnumVideoMode.values();
        for (int i = 1; i <= order.length; i++) {
            RVP_EnumVideoMode next = order[(current.ordinal() + i) % order.length];
            if (isModeAllowed(missile, next)) {
                return next;
            }
        }
        return current;
    }

    private static boolean isModeAllowed(RVP_MissileEntity missile, RVP_EnumVideoMode mode) {
        int mask = missile.rvp$getHitlVideoModeMask();
        return switch (mode) {
            case COLOR -> (mask & RVP_MissileEntity.HITL_MODE_COLOR) != 0;
            case BW -> (mask & RVP_MissileEntity.HITL_MODE_BW) != 0;
            case THERMAL -> (mask & RVP_MissileEntity.HITL_MODE_THERMAL) != 0;
        };
    }
}
