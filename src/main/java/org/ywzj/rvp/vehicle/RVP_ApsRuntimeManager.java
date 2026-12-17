package org.ywzj.rvp.vehicle;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.countermeasure.RVP_JammingRuntime;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BombEntity;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.ornament.RVP_OrnamentFireworkManager;
import org.ywzj.rvp.network.S2CApsFlameLink;
import org.ywzj.rvp.network.S2CApsHudSync;
import org.ywzj.rvp.network.S2CApsPowerSync;
import org.ywzj.rvp.supply.api.RVP_VehicleSupplyApi;
import org.ywzj.rvp.supply.api.RVP_VehicleSupplyApi.Reason;
import org.ywzj.rvp.util.RVP_RadarContactHelper;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.damage.RVP_VehicleHitboxFactorManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.network.Channel;
import org.ywzj.vehicle.network.message.ServerVehicleFire;

import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.weapon.VehicleGrenade;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * APS（主动防护系统）服务端运行时（替代被删 {@code AbstractVehicleApsMixin} 的 tick 注入）。
 *
 * <p>APS 为骨骼属性：配置挂载在载具 JSON {@code bone_modules} 的 {@code aps} 子对象上
 * （{@link BoneApsConfig}）。每个<b>传感器骨块</b>（如 {@code aps_sensor_left} / {@code aps_sensor_right}）
 * 各挂一个 APS 模块、各自拥有独立的探测扇区（{@code facing_part} + {@code facing_yaw} + {@code scan_fov}）：
 * 左侧模块只拦截左侧来袭的弹药，右侧模块只拦截右侧来袭的弹药。传感器骨块被击毁（APS 模块失效，由
 * {@link RVP_BoneModuleStateTable} 判定）后该侧扇区失去拦截能力，另一侧仍正常工作；全部失效则 APS 整体禁用。
 * 发射器骨骼（{@code launcher_part}）仅作为拦截弹火焰起始点与开火动画锚点，<b>不参与失效判定</b>。</p>
 *
 * <p>弹药/冷却/动画游标按载具 {@link UUID} 存于独立侧表（载具级共享），由
 * {@code RVP_ApsEventHandler} 每 tick 驱动 {@link #tick(AbstractVehicle)}；经
 * {@link RVP_ApsStateSavedData} 持久化（载具加入世界恢复、离开写回）。</p>
 *
 * <p>补给许可仅限制单发计时。{@link S2CApsHudSync} 将余弹、进度和公开暂停原因交给车内玩家。</p>
 */
public final class RVP_ApsRuntimeManager {

    /** 单载具 APS 运行时状态（弹药/冷却/装填为载具级共享，与模块数量无关）。 */
    public static final class ApsState {
        /** 整车剩余数量。 */ int ammoCurrent;
        /** 当前单发累计的有效刻数。 */ int reloadProgress;
        /** 独立冷却剩余刻数。 */ int cooldownRemaining;
        /** 整车共用的动画序号。 */ int animationCursor;
        /** 待处理实体 ID，负值表示无。 */ int pendingTargetId = -1;
        /** 待处理事件的剩余刻数。 */ int pendingDelayTick = -1;
        /** 是否已初始化或读入存档。 */ boolean initialized;
        /** 上次同步时车辆的年龄刻。 */ int lastHudSyncTick = -999999;
        /** 上次同步的余量。 */ int lastHudAmmoCurrent = -1;
        /** 上次同步的累计进度。 */ int lastHudReloadProgress = -1;
        /** 暂停原因独立于进度变化，不持久化跨局许可。 */ Reason lastHudReason;
        /** 上次发送禁用快照的世界刻。 */ long lastDisabledSyncTick = Long.MIN_VALUE;
        /** 整车 APS 总开关（默认开启）；关闭后所有探测器不扫描、不拦截且不对外辐射。 */
        boolean enabled = true;
    }

    /** APS 全部失效时禁用 HUD 推送节流（tick）。 */
    private static final long APS_DISABLED_NOTIFY_INTERVAL = 100L;

    /** 来袭弹药判定夹角上限（度）：弹体飞行方向与「弹体→APS 探测器」连线夹角不超过该值才视为来袭弹药。 */
    private static final double INCOMING_APPROACH_ANGLE_DEG = 75.0D;

    /** 存活 APS 传感器模块（传感器骨块名 + 配置）。 */
    private record ActiveApsModule(String boneName, BoneApsConfig config) {
    }

    /** 扫描结果：目标弹体 + 负责拦截它的存活模块。 */
    private record ApsTarget(Projectile projectile, ActiveApsModule module) {
    }

    private static final Map<UUID, ApsState> STATES = new HashMap<>();

    private RVP_ApsRuntimeManager() {
    }

    /* ==================== 生命周期 ==================== */

    /** 载具加入世界：从独立存档恢复 APS 状态（若无记录则不初始化，tick 时懒初始化）。 */
    public static void onVehicleJoin(AbstractVehicle vehicle, ServerLevel level) {
        int[] saved = RVP_ApsStateSavedData.get(level).readEntry(vehicle.getUUID());
        if (saved == null) {
            return;
        }
        ApsState state = getOrCreate(vehicle.getUUID());
        state.ammoCurrent = Math.max(0, saved[0]);
        state.reloadProgress = Math.max(0, saved[1]);
        state.cooldownRemaining = Math.max(0, saved[2]);
        state.animationCursor = Math.max(0, saved[3]);
        // 旧存档（4 项）没有开关位，默认恢复为开启；新存档第 5 项 0=关闭、1=开启。
        state.enabled = saved.length <= 4 || saved[4] != 0;
        state.initialized = true;
    }

    /** 载具离开世界：写回存档并清理内存。 */
    public static void onVehicleLeave(AbstractVehicle vehicle, ServerLevel level) {
        ApsState state = STATES.remove(vehicle.getUUID());
        if (state != null && state.initialized) {
            RVP_ApsStateSavedData.get(level).writeEntry(vehicle.getUUID(), new int[]{
                    state.ammoCurrent,
                    state.reloadProgress,
                    state.cooldownRemaining,
                    state.animationCursor,
                    state.enabled ? 1 : 0
            });
        } else {
            RVP_ApsStateSavedData.get(level).writeEntry(vehicle.getUUID(), null);
        }
    }

    /* ==================== 整车开关（全部探测器统一） ==================== */

    /** 载具是否配置了至少一个启用的 APS 探测器（不区分完好状态）。 */
    public static boolean hasApsDevices(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return false;
        }
        Map<String, BoneApsConfig> devices = RVP_VehicleHitboxFactorManager.INSTANCE.resolveApsDevices(vehicle);
        return devices != null && !devices.isEmpty();
    }

    /** 服务端权威 APS 总开关；状态尚未创建的新载具默认开启。 */
    public static boolean isEnabled(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return false;
        }
        ApsState state = STATES.get(vehicle.getUUID());
        return state == null || state.enabled;
    }

    /** 是否存在至少一个完好的 APS 探测器（骨块未被击毁）。 */
    public static boolean hasIntactApsModule(AbstractVehicle vehicle) {
        if (vehicle == null) {
            return false;
        }
        Map<String, BoneApsConfig> devices = RVP_VehicleHitboxFactorManager.INSTANCE.resolveApsDevices(vehicle);
        if (devices == null || devices.isEmpty()) {
            return false;
        }
        for (String boneName : devices.keySet()) {
            // 调用骨骼模块失效表：APS 模块未失效即该侧探测器完好。
            if (RVP_BoneModuleStateTable.isModuleActive(vehicle.getUUID(), boneName, BoneModuleType.APS)) {
                return true;
            }
        }
        return false;
    }

    /** APS 是否正在对外辐射：载具存活、开关开启且至少一个探测器完好。 */
    public static boolean hasEmittingAps(AbstractVehicle vehicle) {
        return vehicle != null && !vehicle.isRemoved() && !vehicle.isDestroyed()
                && isEnabled(vehicle) && hasIntactApsModule(vehicle);
    }

    /**
     * 设置整车 APS 总开关（全部探测器同一时刻开或关）。
     * 关闭时清空待处理拦截目标并广播状态；服务端权威入口。
     */
    public static void setEnabled(AbstractVehicle vehicle, boolean enabled) {
        if (vehicle == null || vehicle.level().isClientSide() || !hasApsDevices(vehicle)) {
            return;
        }
        ApsState state = getOrCreate(vehicle.getUUID());
        if (state.enabled == enabled) {
            return;
        }
        state.enabled = enabled;
        if (!enabled) {
            // 关闭瞬间撤销延迟中的拦截，避免残余待处理目标继续出弹。
            clearPendingTarget(state);
        }
        // 同步给所有追踪该载具的客户端（反辐射 HUD 需要知道 APS 是否辐射）。
        RVP_Network.CHANNEL.send(
                PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> vehicle),
                new S2CApsPowerSync(vehicle.getId(), enabled));
    }

    /** 玩家开始追踪载具时补发一次当前总开关，避免关闭态的既有载具首次接触显示错误。 */
    public static void sendPowerSync(AbstractVehicle vehicle, ServerPlayer player) {
        if (vehicle == null || player == null || !hasApsDevices(vehicle)) {
            return;
        }
        RVP_Network.CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> player),
                new S2CApsPowerSync(vehicle.getId(), isEnabled(vehicle)));
    }

    /* ==================== 服务端 tick（替代原 mixin rvp$tickAps） ==================== */

    public static void tick(AbstractVehicle vehicle) {
        if (vehicle.level().isClientSide() || vehicle.isRemoved() || vehicle.isDestroyed()) {
            return;
        }

        Map<String, BoneApsConfig> devices = RVP_VehicleHitboxFactorManager.INSTANCE.resolveApsDevices(vehicle);
        if (devices == null || devices.isEmpty()) {
            return;
        }
        List<ActiveApsModule> activeModules = collectActiveModules(vehicle, devices);
        if (activeModules.isEmpty()) {
            maybeNotifyDisabled(vehicle); // 全部 APS 模块失效（发射器骨块被击毁），APS 整体禁用，HUD 隐藏
            return;
        }
        // 系统参数取第一个存活模块（按骨块声明顺序），弹药/冷却/装填载具级共享
        BoneApsConfig config = activeModules.get(0).config();

        ApsState state = getOrCreate(vehicle.getUUID());
        ensureApsState(state, config);
        if (state.cooldownRemaining > 0) {
            state.cooldownRemaining--;
        }
        // 只暂停补给计时，继续处理余量、独立冷却和 HUD。
        Reason reason = tickReload(vehicle, state, config);
        maybeSyncHud(vehicle, state, config, reason);

        // 整车 APS 关闭：立即清空待处理目标，不扫描、不发射拦截弹；装填/冷却/HUD 保持原节奏。
        if (!state.enabled) {
            clearPendingTarget(state);
            return;
        }
        if (state.ammoCurrent <= 0 || !vehicle.hasPower()) {
            clearPendingTarget(state);
            return;
        }
        if (state.cooldownRemaining > 0) {
            clearPendingTarget(state);
            return;
        }

        Projectile pendingTarget = getPendingTarget(vehicle, state, config);
        if (pendingTarget != null) {
            if (state.pendingDelayTick > 0) {
                state.pendingDelayTick--;
                if (state.pendingDelayTick > 0) {
                    return;
                }
            }
            // 延迟到点后重新做扇区归属：期间该扇区模块可能已失效，失效则放弃本次拦截
            ActiveApsModule module = resolveTargetModule(vehicle, activeModules, pendingTarget.position());
            if (module == null
                    || !isIncomingProjectile(pendingTarget, moduleOrigin(vehicle, module.boneName()))) {
                clearPendingTarget(state);
                return;
            }
            aimLauncherAt(vehicle, module.config().launcherPart(), pendingTarget.position());
            if (fireInterceptor(vehicle, state, module, pendingTarget)) {
                // 成功消耗后即使在点外也重置进度。
                onConsumed(vehicle, state, config);
                return;
            }
            clearPendingTarget(state);
            return;
        }

        if (vehicle.tickCount % config.scanIntervalTick() != 0) {
            return;
        }

        ApsTarget target = findTarget(vehicle, activeModules, config);
        if (target == null) {
            return;
        }
        // 探测到目标后让发射器转向目标方向（复用本体 WeaponUnit 瞄准旋转，视觉跟随）
        aimLauncherAt(vehicle, target.module().config().launcherPart(), target.projectile().position());

        if (config.interceptDelayTick() <= 0) {
            if (fireInterceptor(vehicle, state, target.module(), target.projectile())) {
                // 两个成功分支共用同一套余量和进度结算。
                onConsumed(vehicle, state, config);
            }
            return;
        }

        state.pendingTargetId = target.projectile().getId();
        state.pendingDelayTick = config.interceptDelayTick();
    }

    static void onConsumed(AbstractVehicle vehicle, ApsState state, BoneApsConfig config) {
        // 读取车辆冷却配置，清除本次已经结算的待处理状态。
        state.ammoCurrent--;
        state.cooldownRemaining = config.cooldownTick();
        state.reloadProgress = 0;
        clearPendingTarget(state);
        // 满仓时不查许可，首次缺弹也要立即显示准确状态，不额外推进一刻。
        var decision = RVP_VehicleSupplyApi.query(vehicle, RVP_VehicleSupplyApi.Type.APS);
        maybeSyncHud(vehicle, state, config, decision.reason());
    }

    /* ==================== HUD 同步 ==================== */

    /**
     * APS 全部模块失效时推送禁用快照（ammoMax=0）给客户端，HUD 据此隐藏；
     * 节流推送，避免每 tick 刷包。
     */
    private static void maybeNotifyDisabled(AbstractVehicle vehicle) {
        ApsState state = getOrCreate(vehicle.getUUID());
        long now = vehicle.level().getGameTime();
        if (state.lastDisabledSyncTick >= 0 && now - state.lastDisabledSyncTick < APS_DISABLED_NOTIFY_INTERVAL) {
            return;
        }
        state.lastDisabledSyncTick = now;
        // 恢复可用后应立即同步，即使余量与失效前一致。
        state.lastHudReason = null;
        sendHud(vehicle, new S2CApsHudSync(vehicle.getId(), 0, 0, 1, 0, Reason.NONE));
    }

    private static void maybeSyncHud(AbstractVehicle vehicle, ApsState state, BoneApsConfig config, Reason reason) {
        state.lastDisabledSyncTick = Long.MIN_VALUE;
        int now = vehicle.tickCount;
        boolean timeDue = now - state.lastHudSyncTick >= 10;
        boolean changed = state.lastHudAmmoCurrent != state.ammoCurrent
                || state.lastHudReloadProgress != state.reloadProgress
                || state.lastHudReason != reason;
        if (!timeDue && !changed) {
            return;
        }
        state.lastHudSyncTick = now;
        state.lastHudAmmoCurrent = state.ammoCurrent;
        state.lastHudReloadProgress = state.reloadProgress;
        state.lastHudReason = reason;
        // 同步本车上限与时长，客户端无需读取地图或猜测资格。
        sendHud(vehicle, new S2CApsHudSync(vehicle.getId(), state.ammoCurrent, config.ammoMax(),
                config.reloadOneTick(), state.reloadProgress, reason));
    }

    private static void sendHud(AbstractVehicle vehicle, S2CApsHudSync message) {
        // 暂停原因可能反映据点争夺状态，只发送给实际乘员。
        for (Entity passenger : vehicle.getPassengers()) {
            if (passenger instanceof ServerPlayer player) {
                RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), message);
            }
        }
    }

    /* ==================== 状态维护 ==================== */

    private static void ensureApsState(ApsState state, BoneApsConfig config) {
        if (!state.initialized) {
            state.ammoCurrent = config.ammoMax();
            state.reloadProgress = 0;
            state.cooldownRemaining = 0;
            state.animationCursor = 0;
            clearPendingTarget(state);
            state.initialized = true;
        }
        if (state.ammoCurrent > config.ammoMax()) {
            state.ammoCurrent = config.ammoMax();
        }
    }

    static Reason tickReload(AbstractVehicle vehicle, ApsState state, BoneApsConfig config) {
        // 满仓保持原清零规则，避免空耗对局查询。
        if (state.ammoCurrent >= config.ammoMax()) {
            state.reloadProgress = 0;
            return Reason.NONE;
        }
        // 逐刻按实际控制方和位置判断，跨点续补不需要保存据点 ID。
        var decision = RVP_VehicleSupplyApi.query(vehicle, RVP_VehicleSupplyApi.Type.APS);
        if (decision.result() == RVP_VehicleSupplyApi.Result.DENY) return decision.reason();
        state.reloadProgress++;
        // 沿用本车每发所需的有效刻数。
        if (state.reloadProgress >= config.reloadOneTick()) {
            state.ammoCurrent++;
            state.reloadProgress = 0;
        }
        return Reason.NONE;
    }

    /* ==================== 存活模块 / 扇区归属 ==================== */

    /** 过滤出存活（未被击毁）的 APS 模块：骨块在侧表中无 APS 失效记录即视为存活。 */
    private static List<ActiveApsModule> collectActiveModules(AbstractVehicle vehicle, Map<String, BoneApsConfig> devices) {
        List<ActiveApsModule> out = new ArrayList<>();
        for (Map.Entry<String, BoneApsConfig> entry : devices.entrySet()) {
            if (RVP_BoneModuleStateTable.isModuleActive(vehicle.getUUID(), entry.getKey(), BoneModuleType.APS)) {
                out.add(new ActiveApsModule(entry.getKey(), entry.getValue()));
            }
        }
        return out;
    }

    /**
     * 判定目标弹体归属哪个存活模块的探测扇区：
     * 以传感器骨块 cube 中心（无部件时回退车体原点）为探测起点，
     * 目标落在模块前向（{@code facing_part} + {@code facing_yaw}）的
     * 圆锥或独立水平/俯仰范围内，且距离 ≤ {@code detect_radius}。
     * 按骨块声明顺序返回第一个命中的模块；无命中扇区返回 null（左侧模块不拦右侧目标）。
     */
    private static @org.jetbrains.annotations.Nullable ActiveApsModule resolveTargetModule(
            AbstractVehicle vehicle, List<ActiveApsModule> activeModules, Vec3 targetPos) {
        if (targetPos == null) {
            return null;
        }
        for (ActiveApsModule module : activeModules) {
            BoneApsConfig cfg = module.config();
            Vec3 origin = moduleOrigin(vehicle, module.boneName());
            Vec3 toTarget = targetPos.subtract(origin);
            Vec3 front = RVP_JammingRuntime.resolveHorizontalFacing(vehicle, cfg.facingPart(), cfg.facingYawDeg());
            if (front == null || front.lengthSqr() <= 1.0E-8) {
                continue;
            }
            if (cfg.covers(front, toTarget)) {
                return module;
            }
        }
        return null;
    }

    /**
     * APS 探测器原点：优先取传感器部件最大 cube 的实时 OBB 中心；
     * 结构未就绪或没有对应部件时回退该部件枢轴，最后回退载具原点。
     * 与本体 {@code structure_bone + "_barrel"} 自动取 cube 的思路一致，但只用于 APS 传感器。
     */
    public static Vec3 moduleOrigin(AbstractVehicle vehicle, String boneName) {
        PartUnit<?> partUnit = vehicle.getPartUnit(boneName).orElse(null);
        if (partUnit != null) {
            VehicleCubeOBB cube = partUnit.getLargestCube();
            if (cube != null) {
                var center = cube.obb().center();
                return new Vec3(center.x, center.y, center.z);
            }
            return partUnit.worldPivotPosition();
        }
        return vehicle.position();
    }

    /* ==================== 目标发现与拦截 ==================== */

    /**
     * 让发射器部件瞄准目标世界坐标。复用本体 {@link WeaponUnit#aim(Vec3)} 的瞄准旋转逻辑
     * （受部件 {@code rot_info} 转速限制平滑转向）；服务端调用仅设置瞄准旋转字段，不会发包。
     */
    private static void aimLauncherAt(AbstractVehicle vehicle, @Nullable String launcherPart, Vec3 worldTarget) {
        if (launcherPart == null || launcherPart.isBlank() || worldTarget == null || vehicle.level().isClientSide()) {
            return;
        }
        WeaponUnit weaponUnit = getWeaponUnit(vehicle, launcherPart);
        if (weaponUnit != null) {
            weaponUnit.aim(worldTarget);
        }
    }

    private static ApsTarget findTarget(AbstractVehicle vehicle, List<ActiveApsModule> activeModules, BoneApsConfig config) {
        AABB box = vehicle.getBoundingBox().inflate(config.detectRadius());
        // 调用虚拟目标补筛，APS（主动防护系统）沿用原速度、所有者和探测盒规则。
        List<Entity> candidates = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.merge(
                vehicle.level(), box, vehicle.level().getEntities(vehicle, box, entity -> isValidTarget(vehicle, config, entity)),
                entity -> isValidTarget(vehicle, config, entity));
        if (candidates.isEmpty()) {
            return null;
        }
        candidates.sort(
                Comparator.comparingDouble((Entity entity) -> -entity.getDeltaMovement().lengthSqr())
                        .thenComparingDouble(vehicle::distanceToSqr)
        );
        for (Entity entity : candidates) {
            Projectile projectile = (Projectile) entity;
            ActiveApsModule module = resolveTargetModule(vehicle, activeModules,
                    projectile.position());
            if (module == null) {
                continue;
            }
            // 来袭角判定按该目标归属的 APS 探测器位置（随炮塔旋转）计算「弹体→探测器」夹角。
            if (!isIncomingProjectile(projectile, moduleOrigin(vehicle, module.boneName()))) {
                continue;
            }
            return new ApsTarget(projectile, module);
        }
        return null;
    }

    private static boolean isValidTarget(AbstractVehicle vehicle, BoneApsConfig config, Entity entity) {
        if (!(entity instanceof Projectile projectile) || !entity.isAlive() || entity == vehicle) {
            return false;
        }
        // 已部署（待发）炸弹停在方块/载具上，不再参与 APS 探测、延迟拦截与爆炸范围拦截。
        if (projectile instanceof RVP_BombEntity bomb && bomb.rvp$isDeployed()) {
            return false;
        }
        // 探测、等待拦截及爆炸范围内的弹药使用同一实际口径门槛。
        if (!isSupportedProjectileCaliber(projectile)) {
            return false;
        }
        double speed = projectile.getDeltaMovement().length();
        if (speed < config.projectileSpeedMin() || speed > config.projectileSpeedMax()) {
            return false;
        }
        // 调用共用弹药敌我识别，保留 APS 自身弹药的配置开关。
        return !RVP_EcmIff.isFriendlyProjectile(vehicle, projectile)
                || !config.excludeOwnerProjectile() && RVP_EcmIff.isOwnProjectile(vehicle, projectile);
    }

    /** 来袭弹药判定：弹体飞行方向须指向该 APS 探测器（与「弹体→探测器」连线夹角 ≤ 75°），侧向飞过或远离的弹药不算来袭。 */
    static boolean isIncomingProjectile(Projectile projectile, Vec3 detectorOrigin) {
        Vec3 flightDir = projectile.getDeltaMovement();
        Vec3 toDetector = detectorOrigin.subtract(projectile.position());
        if (flightDir.lengthSqr() <= 1.0E-8D || toDetector.lengthSqr() <= 1.0E-8D) {
            return false;
        }
        double dot = flightDir.normalize().dot(toDetector.normalize());
        double approachAngle = Math.toDegrees(Math.acos(Math.max(-1.0D, Math.min(1.0D, dot))));
        return approachAngle <= INCOMING_APPROACH_ANGLE_DEG;
    }

    /** 机枪弹按真实口径参与 APS 探测与拦截，40 毫米起生效。 */
    public static boolean isSupportedProjectileCaliber(Projectile projectile) {
        return !(projectile instanceof RVP_BaseBullet bullet)
                || bullet.getWeaponKind() != RVP_EnumWeaponKind.MACHINEGUN || bullet.getCaliber() >= 40.0f;
    }

    private static Projectile getPendingTarget(AbstractVehicle vehicle, ApsState state, BoneApsConfig config) {
        if (state.pendingTargetId < 0) {
            return null;
        }
        // 调用统一目标查询，延迟拦截不会因目标切入虚拟中段而丢失。
        Entity entity = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.resolve(vehicle.level(), state.pendingTargetId);
        if (!(entity instanceof Projectile projectile)) {
            clearPendingTarget(state);
            return null;
        }
        if (!isValidPendingTarget(vehicle, config, projectile)) {
            clearPendingTarget(state);
            return null;
        }
        return projectile;
    }

    private static boolean isValidPendingTarget(AbstractVehicle vehicle, BoneApsConfig config, Projectile projectile) {
        if (!isValidTarget(vehicle, config, projectile)) {
            return false;
        }
        AABB detectBox = vehicle.getBoundingBox().inflate(config.detectRadius());
        return detectBox.intersects(projectile.getBoundingBox());
    }

    private static void clearPendingTarget(ApsState state) {
        state.pendingTargetId = -1;
        state.pendingDelayTick = -1;
    }

    private static boolean fireInterceptor(AbstractVehicle vehicle, ApsState state, ActiveApsModule module, Projectile target) {
        BoneApsConfig config = module.config();
        WeaponUnit spawnWeaponUnit = getWeaponUnit(vehicle, config.launcherPart());
        VehicleGrenade grenadeWeapon = getGrenadeWeapon(spawnWeaponUnit);
        if (spawnWeaponUnit == null || grenadeWeapon == null) {
            return false;
        }

        // 本体 worldCurrentBoltPosition() 不判空 xTurnGroup；结构未就绪的发射站会 NPE，退回枢轴。
        Vec3 spawnPos = spawnWeaponUnit.xTurnGroup != null
                ? spawnWeaponUnit.worldCurrentBoltPosition()
                : spawnWeaponUnit.worldPivotPosition();
        Vec3 interceptCenter = target.position();
        boolean intercepted = interceptProjectiles(vehicle, config, interceptCenter,
                moduleOrigin(vehicle, module.boneName()));
        if (!intercepted) {
            return false;
        }
        // 调用饰品烟花管理器：APS 成功拦截来袭弹药，为防守载具广播一枚小烟花。
        RVP_OrnamentFireworkManager.trigger(vehicle);

        // 服务端广播拦截火焰粒子（无玩家参数 = 全服广播、无距离过滤）——对齐 effect_data 的
        // broadcastTrailParticles：保证远处玩家也能收到拦截火焰粒子包
        if (vehicle.level() instanceof ServerLevel serverLevel) {
            Vec3 dir = interceptCenter.subtract(spawnPos);
            double len = dir.length();
            if (len > 1.0E-4) {
                Vec3 unit = dir.scale(1.0 / len);
                int points = Math.max(4, Math.min(24, (int) Math.ceil(len)));
                for (int i = 0; i <= points; i++) {
                    Vec3 p = spawnPos.add(unit.scale(len * i / points));
                    serverLevel.sendParticles(ParticleTypes.FLAME, p.x, p.y, p.z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
                }
            }
            serverLevel.sendParticles(ParticleTypes.FLAME,
                    interceptCenter.x, interceptCenter.y, interceptCenter.z,
                    6, 0.2D, 0.2D, 0.2D, 0.02D);
        }

        RVP_Network.CHANNEL.send(
                PacketDistributor.TRACKING_ENTITY.with(() -> vehicle),
                new S2CApsFlameLink(vehicle.getId(), spawnPos, interceptCenter)
        );

        // 拦截动画固定使用归属模块自己的发射器（左侧模块只动左侧发射器）
        AbstractVehicleWeapon<?> animationWeapon = spawnWeaponUnit.indexedWeapons.get(0);
        Channel.CHANNEL.send(
                PacketDistributor.TRACKING_ENTITY.with(() -> vehicle),
                new ServerVehicleFire(vehicle.getId(), -1, spawnWeaponUnit.getIndex(), animationWeapon.getIndex())
        );
        return true;
    }

    private static boolean interceptProjectiles(AbstractVehicle vehicle, BoneApsConfig config, Vec3 center,
                                                @Nullable Vec3 detectorOrigin) {
        double radius = config.interceptRadius();
        double radiusSq = radius * radius;
        AABB box = new AABB(
                center.x - radius, center.y - radius, center.z - radius,
                center.x + radius, center.y + radius, center.z + radius
        );
        // 调用虚拟目标补筛，拦截结算与探测阶段使用同一批来袭弹；有探测器原点时同样只结算来袭角内的弹药。
        List<Entity> candidates = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets.merge(
                vehicle.level(), box, vehicle.level().getEntities(vehicle, box,
                        entity -> isValidTarget(vehicle, config, entity)
                                && (detectorOrigin == null || entity instanceof Projectile projectile
                                        && isIncomingProjectile(projectile, detectorOrigin))),
                entity -> isValidTarget(vehicle, config, entity)
                        && (detectorOrigin == null || entity instanceof Projectile projectile
                                && isIncomingProjectile(projectile, detectorOrigin)));
        if (candidates.isEmpty()) {
            return false;
        }

        boolean intercepted = false;
        for (Entity entity : candidates) {
            if (!(entity instanceof Projectile projectile) || !projectile.isAlive()) {
                continue;
            }
            if (projectile.position().distanceToSqr(center) > radiusSq) {
                continue;
            }
            neutralizeProjectile(projectile);
            intercepted = true;
        }
        return intercepted;
    }

    private static void neutralizeProjectile(Projectile projectile) {
        if (projectile instanceof RVP_BaseBullet bullet) {
            bullet.rvp$detonateByAps();
        } else if (RVP_RadarContactHelper.neutralizeHbmMissile(projectile)) {
            // HBM missiles recurse inside their own damage/explosion chain when hard-killed by damage.
        } else {
            projectile.discard();
        }
        if (projectile.getOwner() instanceof ServerPlayer player) {
            player.displayClientMessage(Component.translatable("tips.active_protection_system_intercept"), true);
        }
    }

    /* ==================== 武器/挂架解析 ==================== */

    private static WeaponUnit getWeaponUnit(AbstractVehicle vehicle, String partId) {
        if (partId == null || partId.isBlank()) {
            return null;
        }
        PartUnit<?> partUnit = vehicle.getPartUnit(partId).orElse(null);
        return partUnit instanceof WeaponUnit weaponUnit ? weaponUnit : null;
    }

    private static VehicleGrenade getGrenadeWeapon(WeaponUnit weaponUnit) {
        if (weaponUnit == null || weaponUnit.indexedWeapons.isEmpty()) {
            return null;
        }
        AbstractVehicleWeapon<?> weapon = weaponUnit.indexedWeapons.get(0);
        if (weapon instanceof VehicleGrenade grenadeWeapon && "aps".equals(grenadeWeapon.getData().getGrenade())) {
            return grenadeWeapon;
        }
        return null;
    }

    private static ApsState getOrCreate(UUID vehicleId) {
        return STATES.computeIfAbsent(vehicleId, ignored -> new ApsState());
    }
}
