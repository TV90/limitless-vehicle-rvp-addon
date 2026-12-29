package org.ywzj.rvp.weapon.core;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.config.LauncherDeployRuntimeManager;
import org.ywzj.rvp.config.RVP_LauncherDeployConfig;
import org.ywzj.rvp.config.RVP_LauncherDeployConfigCache;
import org.ywzj.rvp.debug.RVP_WeaponOriginDebug;
import org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess;
import org.ywzj.rvp.client.state.RVP_ClientHmdState;
import org.ywzj.rvp.client.state.RVP_ClientGPSUtil;
import org.ywzj.rvp.guidance.RVP_IrLockHelper;
import org.ywzj.rvp.guidance.RVP_MissileDatalinks;
import org.ywzj.rvp.radar.RVP_ExternalRadarLinkHelper;
import org.ywzj.rvp.weapon.damage.RVP_VehicleHitboxFactorManager;
import org.ywzj.rvp.weapon.data.RVP_EnumFireMode;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.api.custom.sync.SyncDataSerializers;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.vehicle.BaseDisplay;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.sync.PartUnitSyncData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.util.VectorUtil;

import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.pojo.AimContext;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Shared runtime base for the seven public RVP weapon types.
 */
public abstract class RVP_WeaponBase extends AbstractVehicleWeapon<RVP_WeaponData> {

    /** 弹架状态只在服务端推进，切换同槽弹种时随弹膛整体交接。 */
    private RVP_ReadyRack rack;
    /** 本体注册同步字段可能重复进入，单个同步表只登记一次。 */
    private PartUnitSyncData rackSync;
    /** 客户端只使用服务器发布的读数；-1 表示本枪不用弹架。 */
    private int rackDisplay = -1;
    /** 当前库存读数；-1 为无限。 */
    private int rackReserve;

    public int rackDisplay() { return rackDisplay; }
    public int rackReserve() { return rackReserve; }

    protected int chargeTick;
    private final RVP_WeaponFireController fireController = new RVP_WeaponFireController(this);
    /** 本体可能先注册子弹种，再经多弹种槽递归注册一次。每个同步表只追加一次计数。 */
    private PartUnitSyncData datalinkSync;
    /** 当前弹种最近收到的服务端剩余数。-1 表示未配置限额或尚未同步，0 表示已用完。 */
    private int syncedRemainingDatalinks = -1;

    protected RVP_WeaponBase(AbstractVehicle vehicle, WeaponUnit weaponUnit, int index, RVP_WeaponData data, String serializeId) {
        super(vehicle, weaponUnit, index, data, serializeId);
    }

    @Override
    public void defineSyncData(PartUnitSyncData syncData) {
        // 保留本体的弹药、装填字段，计数随同一批变更和首次追踪快照同步。
        super.defineSyncData(syncData);
        // 由本体跟踪快照传递，双端固定顺序，不依赖配置包与实体生成包的先后。
        if (rackSync != syncData) {
            rackSync = syncData;
            syncData.define(SyncDataSerializers.INT, value -> rackDisplay = value, this::rackDisplay, -1);
            syncData.define(SyncDataSerializers.INT, value -> rackReserve = value, this::rackReserve, 0);
        }
        if (syncData == datalinkSync || getData().getGuidanceData().getDatalinkLimit() <= 0) return;
        datalinkSync = syncData;
        syncedRemainingDatalinks = -1;
        syncData.define(SyncDataSerializers.INT, value -> syncedRemainingDatalinks = value,
                this::getRemainingDatalinks, -1);
    }

    /** 客户端只读当前叶子武器的同步值，切换车或弹种不会继承上一项的读数。 */
    public int getRemainingDatalinks() {
        if (vehicle.level() instanceof ServerLevel level) {
            // 服务端按本体分配的载具 UUID 和武器数据查询现有计数。
            return RVP_MissileDatalinks.remaining(level, vehicle.getUUID(), getData());
        }
        return syncedRemainingDatalinks;
    }

    public RVP_WeaponFireController getFireController() {
        return fireController;
    }

    /**
     * 服务端射击调试追踪（替代被删 {@code WeaponUnitShootDebugMixin}）。
     * 各具体武器在 {@code shoot()} 入口调用一次，记录本次射击请求的上下文。
     */
    protected void noteServerShootInvocation(List<AimContext> aimContexts, LivingEntity shooter) {
        RVP_WeaponOriginDebug.noteShootInvocation(getWeaponUnit(), getIndex(), this, aimContexts, shooter);
    }

    protected int getChargeTick() {
        return chargeTick;
    }

    protected void setChargeTick(int chargeTick) {
        this.chargeTick = Math.max(chargeTick, 0);
    }

    /**
     * 取消当前装填倒计时。
     * 供载具生成时“瞬间补满弹药”使用：直接清零 reloadTime，避免残留装填状态。
     */
    public void ywzj_rvp$clearReloadState() {
        reloadTime = 0;
    }

    /** 同步倒计时，只有客户端已看到一次装填后收到完成状态才播放。 */
    @Override
    protected void setReloadTime(int ticks) {
        boolean completed = reloadTime > 0 && ticks == 0;
        reloadTime = ticks;
        if (completed && vehicle.level().isClientSide()) {
            // 经双端桥播放真实武器站位置的声音，初始化和服务端状态更新保持静默。
            RVP_ClientActionsAccess.playVehicleReloadSound(this);
        }
    }

    /**
     * 设置装填倒计时（tick）。
     * 替代被删 {@code GunnerWeaponAccessorMixin} 的 setReloadTime invoker：炮手 AI
     * 对 RVP 武器直接调用本方法，本体武器仍由 {@code GunnerBrain} 反射兜底。
     */
    public void ywzj_rvp$setReloadTime(int reloadTime) {
        setReloadTime(Math.max(reloadTime, 0));
    }

    public int getChargeTickValue() {
        return chargeTick;
    }

    public SoundEvent getChargeSound() {
        var displayOptional = ClientAssetsManager.INSTANCE.getWeaponDisplay(getData().getWeaponId());
        return displayOptional.map(display -> display.getSoundEvents().get("charge")).orElse(null);
    }

    @OnlyIn(Dist.CLIENT)
    public void queueProgrammaticShot() {
        fireController.queueProgrammaticShot();
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public boolean doClientShoot() {
        if (getVehicle().level().isClientSide()) {
            fireController.syncClientInput();
            if (!fireController.shouldAttemptClientShot()) {
                return false;
            }
        }
        if (!passesFireModeChargeGate()) {
            return false;
        }
        if (!passesBarrelDamageGateClient()) {
            return false;
        }
        if (!passesOffAxisShootGate()) {
            return false;
        }
        if (!passesShootLockGates()) {
            return false;
        }
        // [RVP] GPS FAST 模式接管（2026-10-02，继承覆写方案，无 Mixin）：射手处于 FAST 模式
        // 且本武器就是其当前操作武器站的选中 GPS 武器时，开火 = 观瞄射线命中方块处写入
        // 装订点（fastSet，保持 FAST 模式）后按原流程发射；射线落空 → 拒止发射并提示。
        // 全部常规门控（冷却/弹药/弹舱/锁定）通过后才写点，避免写点后被门控拒发。
        if (RVP_ClientGPSUtil.isFastActiveFor(this) && !RVP_ClientGPSUtil.tryFastGPSMark()) {
            return false;
        }
        // [RVP] 同一帧内"切武器 + 开火"时，tick 末尾的批量出弹队列同步尚未执行，
        // 开火前补一次，保证 aimContexts 取自当前武器自己的出弹点
        org.ywzj.rvp.mount.RVP_ShootBoltWeaponSync.applyStation(getWeaponUnit());
        boolean fired = super.doClientShoot();
        return fired;
    }

    /**
     * 射击前锁定类门控（require_lock 语义）：ARM 预选、IR/HMD/外部雷达锁定检查与锁定传递。
     * 从 {@link #doClientShoot()} 提取，供二选一武器组（{@code VehicleMultiWeapons}）等
     * 本体发射路径复用——否则经 Multi 包装的武器会绕过锁定门控直接发射。
     * 仅客户端调用。
     *
     * @return true = 允许继续射击流程
     */
    @OnlyIn(Dist.CLIENT)
    public boolean passesShootLockGates() {
        RVP_WeaponData data = getData();
        if (data.getGuidanceData().getGuidanceType() == org.ywzj.rvp.guidance.RVP_EnumGuidanceType.ATV)
            return org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.readyAtv(getVehicle());
        WeaponUnit unit = getWeaponUnit().getRootParentWeaponUnit();
        if (data.getWeaponKind() == RVP_EnumWeaponKind.MISSILE
                && data.isAntiRadiationMissile()
                && data.isRequireLock()
                && !hasArmPreselectedTarget(unit)) {
            LocalVehiclePlayer.instance.sendMessage("ui.need_lock_entity");
            return false;
        }
        // AIR的独立红外授权不依赖RF站级锁；硬锁/有效雷达支持仍走原雷达发射通道。
        if (data.getGuidanceData().getGuidanceType() == org.ywzj.rvp.guidance.RVP_EnumGuidanceType.AIR
                && requiresEntityLock(data)) {
            Entity radarTarget = org.ywzj.rvp.radar.RVP_RadarRoleHelper.getEffectiveRfLockedEntity(unit);
            if (!org.ywzj.rvp.guidance.runtime.RVP_AirSeekerRelaySupport.isAvailable(unit, radarTarget)) {
                Entity armed = org.ywzj.rvp.client.state.RVP_IrSeekerStateTable.getArmedEntity(unit, data.getWeaponId());
                if (armed != null && RVP_IrLockHelper.isTargetWithinHoldLimits(getWeaponUnit(), armed, data)) {
                    unit.setLockedEntity(armed);
                    return true;
                }
            }
        }
        boolean isIrLaunchWeapon = RVP_IrLockHelper.isIrLaunchWeapon(data);
        if (requiresEntityLock(data)) {
            boolean isIrHmdManaged = data.getWeaponKind() == RVP_EnumWeaponKind.MISSILE
                    && !data.isRadarHoming()
                    && !data.isAntiRadiationMissile()
                    && !data.isGPSMissile()
                    && data.isEnableIrHmd();

            // ===== IR 反泄漏收口（2026-10-21，方案 §6 L2）：IR 弹只认本通道 armed 状态 =====
            // 站级 lockedEntity（EO/RF/HMD cue 写入）与外置雷达锁对 IR 只是候选提示，
            // 不再构成发射授权；armed 之前的任何"站级锁"都拒射（宁可拒射不可放行）。
            if (isIrLaunchWeapon) {
                Entity irArmed = org.ywzj.rvp.client.state.RVP_IrSeekerStateTable
                        .getArmedEntity(unit, data.getWeaponId());
                if (irArmed == null) {
                    LocalVehiclePlayer.instance.sendMessage("ui.need_lock_entity");
                    return false;
                }
                // 离轴角发射终检（2026-09-20 bug A/B 统一收口，保留）：以中立安装轴
                //（或按配置叠加站旋转）为基准复验，超锥拒射。入参换成 armed 目标。
                if (!RVP_IrLockHelper.isLaunchTargetWithinOffAxis(unit, irArmed, data, 1.0f)) {
                    LocalVehiclePlayer.instance.sendMessage("ui.ir_target_off_axis");
                    return false;
                }
                // 反舰导引头发射终检（2026-10-05 用户需求，保留）：anti_ship_seeker 弹只打
                // RCS 综合值 ≥ SCAN_SEA_RCS_THRESHOLD 的大型目标，入参换成 armed 目标。
                if (data.getGuidanceData().isAntiShipSeeker()) {
                    boolean rcsQualified = irArmed instanceof org.ywzj.vehicle.entity.vehicle.AbstractVehicle antiShipTarget
                            && org.ywzj.rvp.radar.RVP_AspectRcs.combinedFactor(antiShipTarget,
                            net.minecraft.client.Minecraft.getInstance().player.position())
                            >= org.ywzj.rvp.radar.RVP_RadarScanHelper.SCAN_SEA_RCS_THRESHOLD;
                    if (!rcsQualified) {
                        LocalVehiclePlayer.instance.sendMessage("ui.rvp.target_rcs_below_sea_threshold");
                        return false;
                    }
                }
                // armed 目标幂等写回站级锁（导弹 target/同步链路消费；tracker arm 时已写）。
                unit.setLockedEntity(irArmed);
                return true;
            }

            Entity externalLocked = null;
            int externalLockedId = Integer.MIN_VALUE;
            if (!isIrHmdManaged
                    && RVP_WeaponSensorHelper.effectiveSensorType(unit) == WeaponUnitData.FireControlSensorType.RF
                    && net.minecraft.client.Minecraft.getInstance().level != null) {
                externalLockedId = RVP_ExternalRadarLinkHelper.getClientLockedEntityId(
                        unit.getVehicle(),
                        net.minecraft.client.Minecraft.getInstance().level.dimension().location()
                );
                externalLocked = RVP_ExternalRadarLinkHelper.getClientLockedEntity(
                        unit.getVehicle(),
                        net.minecraft.client.Minecraft.getInstance().level.dimension().location()
                );
            }

            Entity validatedIrLock = isIrHmdManaged
                    ? RVP_ClientHmdState.getInstance().getLockedEntity()
                    : (isIrLaunchWeapon
                    ? RVP_IrLockHelper.resolveUsableIrLaunchTarget(unit, unit.getLockedEntity(), externalLocked, data)
                    : null);

            boolean hasLock = isIrHmdManaged
                    ? RVP_ClientHmdState.getInstance().hasLock()
                    : (isIrLaunchWeapon
                    ? validatedIrLock != null
                    : unit.getLockedEntity() != null || externalLocked != null || externalLockedId != Integer.MIN_VALUE);

            if (!hasLock) {
                boolean eoExempt = !isIrHmdManaged
                        && !isIrLaunchWeapon
                        && RVP_WeaponSensorHelper.effectiveSensorType(unit) == WeaponUnitData.FireControlSensorType.EO;
                if (!eoExempt) {
                    LocalVehiclePlayer.instance.sendMessage("ui.need_lock_entity");
                    return false;
                }
            }

            if (hasLock) {
                Entity hmdEntity = RVP_ClientHmdState.getInstance().getLockedEntity();
                if (isIrHmdManaged && hmdEntity != null) {
                    unit.setLockedEntity(hmdEntity);
                } else if (isIrLaunchWeapon && validatedIrLock != null) {
                    unit.setLockedEntity(validatedIrLock);
                } else if (externalLocked != null && unit.getLockedEntity() == null) {
                    unit.setLockedEntity(externalLocked);
                }
            }

            // 离轴角发射终检（2026-09-20 离轴角 bug 修复，bug A/B 统一收口）：
            // "锁存在"不等于"目标在离轴角内"——HMD 20t 保活、EO/RF 传感器直锁都会造成
            // 超锥锁残留。以中立安装轴（或按配置叠加站旋转）为基准复验，超锥拒射。
            if (isIrLaunchWeapon && requiresEntityLock(data)) {
                Entity finalLock = isIrHmdManaged
                        ? RVP_ClientHmdState.getInstance().getLockedEntity()
                        : unit.getLockedEntity() != null ? unit.getLockedEntity() : externalLocked;
                if (!RVP_IrLockHelper.isLaunchTargetWithinOffAxis(unit, finalLock, data, 1.0f)) {
                    LocalVehiclePlayer.instance.sendMessage("ui.ir_target_off_axis");
                    return false;
                }
            }

            // 反舰导引头发射终检（2026-10-05 用户需求）：anti_ship_seeker 弹只允许攻击
            // RCS 综合值 ≥500（SCAN_SEA_RCS_THRESHOLD，与 scan_sea 海面搜索同门限）的大型
            // 目标——锁定目标不足（含非载具）或无锁定直接拒射，防雷达/RF 硬锁强行发射。
            if (data.getGuidanceData().isAntiShipSeeker() && requiresEntityLock(data)) {
                Entity antiShipLock = RVP_ClientHmdState.getInstance().getLockedEntity();
                if (antiShipLock == null) {
                    antiShipLock = unit.getLockedEntity() != null ? unit.getLockedEntity() : externalLocked;
                }
                boolean rcsQualified = antiShipLock instanceof org.ywzj.vehicle.entity.vehicle.AbstractVehicle antiShipTarget
                        && org.ywzj.rvp.radar.RVP_AspectRcs.combinedFactor(antiShipTarget,
                        net.minecraft.client.Minecraft.getInstance().player.position())
                        >= org.ywzj.rvp.radar.RVP_RadarScanHelper.SCAN_SEA_RCS_THRESHOLD;
                if (!rcsQualified) {
                    LocalVehiclePlayer.instance.sendMessage("ui.rvp.target_rcs_below_sea_threshold");
                    return false;
                }
            }
        }
        return true;
    }

    @Override
    @OnlyIn(Dist.CLIENT)
    public void onClientFire() {
        // 客户端实体上 PartUnit.ownerId 不同步（仅服务端在乘客变更事件中设置），
        // 此处 owner 检查在客户端恒为 false，会拦截服务器回包（VehicleFireEvent.Post）
        // 的加热回调，导致热系统完全不工作。移除检查：热状态仅为本端模拟，无跨端副作用。
        // 单机（integrated server）时，服务端武器与本端武器是同一对象、共享同一热状态：
        // 服务端 shoot() 已计热一次，回包路径再计热会导致每发双倍（2x）。
        // 仅在连接独立服务器/局域网时由回包计热，驱动客户端 HUD 显示。
        boolean singlePlayer = net.minecraft.client.Minecraft.getInstance().hasSingleplayerServer();
        if (!singlePlayer) {
            fireController.onShotFired();
        }
        super.onClientFire();
    }

    protected boolean passesFireModeChargeGate() {
        RVP_EnumFireMode mode = getData().getFireData().getFireMode();
        if (mode == RVP_EnumFireMode.FULL_AUTO || mode == RVP_EnumFireMode.SEMI_AUTO) {
            return true;
        }
        if (mode == RVP_EnumFireMode.BURST) {
            return fireController.canStartBurstRound(getData().getFireData());
        }
        return fireController.canShootNow();
    }

    protected boolean canShootOnServer() {
        return canShootOnServer(null);
    }

    /**
     * 服务端射击最终门控：发热 / 离轴 + 发射架部署门控。
     *
     * <p>发射架门控替代被删 {@code WeaponUnitLauncherDeployGateMixin}：按
     * {@link LauncherDeployRuntimeManager} 快照判定展开状态与车速，不满足时拒绝射击
     * 并向操作者提示（{@code operator} 为空时回退到载具乘客中的玩家）。</p>
     */
    protected boolean canShootOnServer(@Nullable LivingEntity operator) {
        if (!fireController.canShootNowAfterPrime() || !passesOffAxisShootGate()) {
            return false;
        }
        if (!passesBarrelDamageGate(operator)) {
            return false;
        }
        return passesLauncherDeployGate(operator);
    }

    /**
     * [RVP] 炮管损坏门控（2026-09-28，用户定版"站级禁射"；2026-09-28 两档扩展）：本武器站
     * 炮管骨 BARREL 模块失效 → 彻底损坏禁止射击；两档配置（threshold_light）下进入受损档
     * → 每次射击三选一：1/3 正常但固定扩散+5（barrelDamageSpreadExtra 标记，出弹消费；
     *   2026-09-29 由 ×10 改固定+5，用户定版）、
     * 1/3 哑火、1/3 炸膛（炮管处爆炸特效 + 升级彻底损坏 + 战果通知）。站级判定，同武器站
     * 全部武器/弹种在服务端都必经本方法，切弹种无法绕过；gunner AI 同链路被拦。未配置
     * BARREL 部件恒放行。导弹类武器（MISSILE）不炸膛：受损档只会成功或失败（2026-11-14 用户定版）。
     */
    protected boolean passesBarrelDamageGate(@Nullable LivingEntity operator) {
        AbstractVehicle vehicle = getVehicle();
        if (vehicle == null || vehicle.level().isClientSide()) {
            return true;
        }
        WeaponUnit weaponUnit = getWeaponUnit();
        if (weaponUnit == null) {
            return true;
        }
        // 每次进入先清散布标记（上一次射击残留防误放大）
        this.barrelDamageSpreadExtra = 0f;
        String barrelBone = RVP_VehicleHitboxFactorManager.INSTANCE.resolveBarrelBone(vehicle, weaponUnit);
        if (barrelBone == null) {
            return true;
        }
        // 二档：彻底损坏（BARREL 失效）→ 站级禁射
        if (RVP_VehicleHitboxFactorManager.INSTANCE.isBarrelDestroyed(vehicle, weaponUnit)) {
            denyBarrelFire(operator, "ui.rvp.barrel_destroyed");
            return false;
        }
        // 受损档（两档中间态）：1/3 正常（散布×10）/ 1/3 哑火（+30t 封锁）/ 1/3 炸膛升级
        if (RVP_VehicleHitboxFactorManager.INSTANCE.isBarrelDamagedStage(vehicle, barrelBone)) {
            long gameTime = vehicle.level().getGameTime();
            // [RVP] 哑火封锁（2026-09-28 用户定版）：哑火后 30t 内禁止再次射击（不 roll 不出弹）
            long misfireRemain = RVP_VehicleHitboxFactorManager.INSTANCE
                    .getBarrelMisfireRemain(vehicle, barrelBone, gameTime);
            if (misfireRemain >= 0) {
                denyBarrelFire(operator, "ui.rvp.barrel_damaged_misfire");
                return false;
            }
            boolean missileWeapon = getData().getWeaponKind() == RVP_EnumWeaponKind.MISSILE;
            int roll = vehicle.level().random.nextInt(3);
            org.ywzj.rvp.debug.RVP_BarrelDebug.log("受损射击 roll=" + roll
                    + (missileWeapon ? "（0=正常散大 1=哑火 2=哑火（导弹不炸膛））" : "（0=正常散大 1=哑火 2=炸膛）")
                    + "武器=" + getData().getWeaponId() + " 骨=" + barrelBone);
            if (roll == 0) {
                // 正常射击但精度下降（2026-09-29 用户定版改法）：固定扩散 +5（extraSpread=5，
                // 出弹时与原散布相加——原 ×10 放大对小散布武器惩罚过轻、大散布武器过重，
                // 固定增量对全武器一致）。导弹类只分成功/失败，成功按正常发射不再加散布。
                if (!missileWeapon) {
                    this.barrelDamageSpreadExtra = 5f;
                }
                return true;
            }
            if (roll == 1) {
                // 哑火：不出弹 + 30t 射击封锁（防连射窗口连续 roll/哑火接炸膛）
                RVP_VehicleHitboxFactorManager.INSTANCE.markBarrelMisfire(vehicle, barrelBone, gameTime, 30);
                denyBarrelFire(operator, "ui.rvp.barrel_damaged_misfire");
                return false;
            }
            // 导弹类不炸膛（2026-11-14 用户定版）：第三档改判为哑火失败，炮管不升级损坏，
            // 结果只有“发射成功 / 发射失败”两种。
            if (missileWeapon) {
                RVP_VehicleHitboxFactorManager.INSTANCE.markBarrelMisfire(vehicle, barrelBone, gameTime, 30);
                denyBarrelFire(operator, "ui.rvp.barrel_damaged_misfire");
                return false;
            }
            // 炸膛：不出弹 + 炮管处爆炸特效 + 升级彻底损坏（BARREL 进失效表 + 战果通知）
            RVP_VehicleHitboxFactorManager.INSTANCE.burstBarrel(vehicle, barrelBone, operator);
            denyBarrelFire(operator, "ui.rvp.barrel_burst");
            return false;
        }
        return true;
    }

    /** 本次射击的炮管受损额外散布（度；gate 受损 roll 成功时 = 原散布 ×9）。 */
    private float barrelDamageSpreadExtra;

    /** 本次射击的炮管受损额外散布（出弹时消费，×10 总散布语义）。 */
    protected float getBarrelDamageSpreadExtra() {
        return barrelDamageSpreadExtra;
    }

    /** 炮管拒绝提示（动作栏 translatable；operator 为空回退载具乘客玩家，仿发射架 deny 先例）。 */
    private void denyBarrelFire(@Nullable LivingEntity operator, String langKey) {
        Player player = operator instanceof Player p ? p : null;
        if (player == null) {
            AbstractVehicle vehicle = getVehicle();
            if (vehicle != null) {
                for (Entity passenger : vehicle.getPassengers()) {
                    if (passenger instanceof Player p) {
                        player = p;
                        break;
                    }
                }
            }
        }
        if (player != null) {
            player.displayClientMessage(Component.translatable(langKey), true);
        }
    }

    /**
     * [RVP] 炮管损坏客户端预检（体验优化）：客户端失效侧表判定本武器站炮管骨损坏时
     * 直接阻止发包并动作栏提示——专用服下服务端静态表不可见，客户端读
     * {@code RVP_ClientBoneModuleState}（S2C 已推送）；服务端
     * {@code canShootOnServer} 仍权威兜底。仅客户端调用（doClientShoot 链）。
     */
    @OnlyIn(Dist.CLIENT)
    protected boolean passesBarrelDamageGateClient() {
        AbstractVehicle vehicle = getVehicle();
        if (vehicle == null || !vehicle.level().isClientSide()) {
            return true;
        }
        WeaponUnit weaponUnit = getWeaponUnit();
        if (weaponUnit == null) {
            return true;
        }
        String barrelBone = RVP_VehicleHitboxFactorManager.INSTANCE.resolveBarrelBone(vehicle, weaponUnit);
        if (barrelBone == null || org.ywzj.rvp.client.state.RVP_ClientBoneModuleState.isModuleActive(
                vehicle.getId(), barrelBone, org.ywzj.rvp.vehicle.BoneModuleType.BARREL)) {
            return true;
        }
        LocalVehiclePlayer.instance.sendMessage("ui.rvp.barrel_destroyed");
        return false;
    }

    private boolean passesLauncherDeployGate(@Nullable LivingEntity operator) {
        AbstractVehicle vehicle = getVehicle();
        if (vehicle == null || vehicle.level().isClientSide()) {
            return true;
        }
        RVP_LauncherDeployConfig config = findLauncherDeployConfig();
        if (config == null) {
            return true;
        }
        LauncherDeployRuntimeManager.Snapshot snapshot = LauncherDeployRuntimeManager.get(
                vehicle.getId(), config.id(), vehicle.level().isClientSide());
        LauncherDeployRuntimeManager.State state = snapshot == null
                ? LauncherDeployRuntimeManager.State.CLOSED
                : snapshot.state();
        double speedKph = snapshot == null
                ? vehicle.getDeltaMovement().length() * 20.0 * 3.6
                : snapshot.speedKph();

        if (state == LauncherDeployRuntimeManager.State.CLOSED && config.blockFireWhenClosed()) {
            denyLauncherDeployFire(operator, "message.ywzj_rvp.launcher.not_deployed");
            return false;
        }
        if (state == LauncherDeployRuntimeManager.State.DEPLOYING && config.blockFireWhenDeploying()) {
            denyLauncherDeployFire(operator, "message.ywzj_rvp.launcher.deploying");
            return false;
        }
        if (state == LauncherDeployRuntimeManager.State.RETRACTING && config.blockFireWhenRetracting()) {
            denyLauncherDeployFire(operator, "message.ywzj_rvp.launcher.retracting");
            return false;
        }
        if (config.blockFireWhenSpeeding() && speedKph >= config.retractSpeedMin()) {
            denyLauncherDeployFire(operator, "message.ywzj_rvp.launcher.too_fast");
            return false;
        }
        return true;
    }

    @Nullable
    private RVP_LauncherDeployConfig findLauncherDeployConfig() {
        AbstractVehicle vehicle = getVehicle();
        if (vehicle == null || vehicle.getVehicleId() == null) {
            return null;
        }
        Set<String> candidateUnitIds = new LinkedHashSet<>();
        collectWeaponUnitIds(candidateUnitIds, getWeaponUnit());
        for (RVP_LauncherDeployConfig config : RVP_LauncherDeployConfigCache.get(vehicle.getVehicleId())) {
            if (candidateUnitIds.stream().anyMatch(config::appliesToWeaponUnit)
                    || candidateUnitIds.contains(config.pitchPartUnitId())) {
                return config;
            }
        }
        return null;
    }

    private static void collectWeaponUnitIds(Set<String> out, @Nullable WeaponUnit weaponUnit) {
        WeaponUnit current = weaponUnit;
        while (current != null) {
            out.add(current.getId());
            current = current.getParentWeaponUnit();
        }
        if (weaponUnit != null) {
            for (WeaponUnit sub : weaponUnit.getSubWeaponUnits()) {
                out.add(sub.getId());
            }
        }
    }

    private void denyLauncherDeployFire(@Nullable LivingEntity operator, String message) {
        Player player = operator instanceof Player p ? p : null;
        if (player == null) {
            AbstractVehicle vehicle = getVehicle();
            if (vehicle != null) {
                for (Entity passenger : vehicle.getPassengers()) {
                    if (passenger instanceof Player p) {
                        player = p;
                        break;
                    }
                }
            }
        }
        if (player != null) {
            // [RVP] translatable：服务端发 key，客户端按自身语言本地化
            player.displayClientMessage(Component.translatable(message), true);
        }
    }

    /**
     * [RVP] 武器显示名语言感知（2026-09-28 数据文件双语名机制）：中文环境（zh_*）且武器
     * JSON 配置了 {@code name_CN} 时返回 CN 名，其它环境返回原 name（translatable 包装）。
     * 本体右下角弹药 HUD（{@code VehicleWeaponOverlay}）、切枪动作栏提示、选弹界面全部经
     * 本虚方法取名——覆写一处全链路生效；服务端（专用服）恒走原 name。
     */
    @Override
    public net.minecraft.network.chat.Component getDisplayName() {
        String cn = getData().getNameCn();
        if (cn != null && !cn.isBlank() && org.ywzj.rvp.client.util.RVP_LangHelper.isChineseUi()) {
            return net.minecraft.network.chat.Component.literal(cn);
        }
        return super.getDisplayName();
    }

    @Override
    public boolean withSeeker() {
        RVP_EnumWeaponKind kind = getData().getWeaponKind();
        if (kind != RVP_EnumWeaponKind.MISSILE && kind != RVP_EnumWeaponKind.BOMB) {
            return false;
        }
        RVP_WeaponData data = getData();
        // 调用主阶段能力出口；末段IR只能由飞行中时序自行启动。
        return data.hasLaunchSeeker();
    }

    /** 只有单发弹膛使用快速弹架，武器独立配置可被挂载槽覆盖。 */
    public org.ywzj.rvp.config.RVP_ReadyRackConfig rackSpec() {
        if (getData() == null || getWeaponUnit() == null || getMaxCapacity() != 1) return null;
        var spec = org.ywzj.rvp.config.RVP_VehicleWeaponHeatConfigCache.readyRack(this);
        return spec != null && spec.capacity() > 0 ? spec : null;
    }

    private RVP_ReadyRack ensureRack(org.ywzj.rvp.config.RVP_ReadyRackConfig spec) {
        // 本体整车满弹生成时同时配满弹架；空车不会凭空生成储备。
        if (rack == null) rack = new RVP_ReadyRack(remainAmmo > 0 ? spec.capacity() : 0);
        return rack;
    }

    /** 显式整车补满入口，日常装填不调用。 */
    public void fillReadyRack() {
        var spec = rackSpec();
        if (spec != null && !vehicle.level().isClientSide()) {
            rack = new RVP_ReadyRack(spec.capacity());
            rackReserve = countReserve();
            updateRackDisplay(spec);
        }
    }

    private int countReserve() {
        // 辅助载具沿用已有的无限备弹。普通车按本体库存中兼容的实际弹药计数。
        if (org.ywzj.rvp.uav.RVP_LinkedUavStateTable.isDeployableUavInstance(vehicle)) return -1;
        int count = 0;
        for (var stack : vehicle.getItemStacks()) {
            if (stack.isEmpty()) continue;
            if (stack.is(org.ywzj.vehicle.all.AllItems.AMMO_CREATIVE.get())) return -1;
            if (isAmmoForWeapon(stack)) count += stack.getCount();
        }
        return count;
    }

    private boolean takeReserve() {
        if (rackReserve == RVP_ReadyRack.UNLIMITED) return true;
        for (var stack : vehicle.getItemStacks()) {
            if (!stack.isEmpty() && isAmmoForWeapon(stack)) {
                stack.shrink(1);
                rackReserve--;
                return true;
            }
        }
        return false;
    }

    private boolean tickRack() {
        if (vehicle.level().isClientSide()) return false;
        var spec = rackSpec();
        if (spec == null) {
            rackDisplay = -1;
            return false;
        }
        var state = ensureRack(spec);
        rackReserve = countReserve();
        if (state.step(spec, vehicle.level().getGameTime(), remainAmmo > 0, rackReserve != 0, this::takeReserve)) {
            remainAmmo = 1;
        }
        updateRackDisplay(spec);
        return true;
    }

    private void updateRackDisplay(org.ywzj.rvp.config.RVP_ReadyRackConfig spec) {
        reloadTime = rack.remaining(spec, remainAmmo > 0, rackReserve != 0);
        rackDisplay = rack.display(spec, remainAmmo > 0);
    }

    @Override
    public boolean consumeAmmo(List<AimContext> shots) {
        // 仅在已绑定服务端世界时更新弹架。未挂载的武器仍由本体处理扣弹与失败回滚。
        var spec = !shots.isEmpty() && vehicle != null && vehicle.level() instanceof ServerLevel ? rackSpec() : null;
        if (spec != null) ensureRack(spec);
        if (!super.consumeAmmo(shots)) return false;
        if (spec != null) {
            rack.fired(vehicle.level().getGameTime());
            rackReserve = countReserve();
            updateRackDisplay(spec);
        }
        return true;
    }

    /** 同槽切弹只改变所选弹种。不能通过切弹重置快速架、膛室或装填倒计时。 */
    public boolean handOffRack(RVP_WeaponBase next) {
        if (vehicle.level().isClientSide()) return rackDisplay >= 0;
        var spec = rackSpec();
        if (spec == null || next == this || next.getMaxCapacity() != 1) return false;
        next.rack = ensureRack(spec);
        next.remainAmmo = remainAmmo;
        next.reloadTime = reloadTime;
        next.rackDisplay = rackDisplay;
        next.rackReserve = rackReserve;
        rack = null;
        remainAmmo = reloadTime = 0;
        rackDisplay = -1;
        return true;
    }

    @Override
    public net.minecraft.nbt.CompoundTag serializeNBT() {
        var tag = super.serializeNBT();
        if (rack != null) tag.put("RvpReadyRack", rack.save());
        return tag;
    }

    @Override
    public void deserializeNBT(net.minecraft.nbt.CompoundTag tag) {
        super.deserializeNBT(tag);
        rack = tag.contains("RvpReadyRack") ? RVP_ReadyRack.load(tag.getCompound("RvpReadyRack")) : null;
    }

    @Override
    public void startReload() {
        if (rackSpec() == null) super.startReload();
    }

    @Override
    public void reload() {
        if (rackSpec() == null) super.reload();
    }

    @Override
    public boolean canReload() {
        if (rackSpec() != null) return !isReloading() && remainAmmo == 0
                && ((rack != null && rack.rounds() > 0) || hasStorageAmmo());
        // 先保留本体的乘员和自动站判定，仅为空座的遥控母车补足操作者资格。
        if (super.canReload()) return true;
        var parent = getVehicle();
        if (parent.level().isClientSide() || isReloading()) return false;
        var lock = org.ywzj.rvp.uav.RVP_DeployableUavService.getSeatLock(parent);
        if (lock == null) return false;
        // 从双向关联取真实驾驶员，子发射站按所属操作站核对座位，库存和计时仍由本体处理。
        var child = org.ywzj.rvp.uav.RVP_DeployableUavService.getLinkedChild(parent).orElse(null);
        return child != null && child.getDriver() instanceof net.minecraft.server.level.ServerPlayer pilot
                && org.ywzj.rvp.uav.RVP_DeployableUavService.activeParent(pilot) == parent
                && parent.seats.get(lock.seatIndex()).partUnit == getWeaponUnit().getRootParentWeaponUnit()
                && hasStorageAmmo();
    }

    @Override
    public void tick() {
        // [B2] 替代被删 WeaponUnitSetWeaponMixin / WeaponUnitSwitchWeaponMixin /
        // WeaponUnitFollowParentRotationMixin：武器 tick 在本体 super.tick()（含 updateRot）之后执行
        WeaponUnit unit = getWeaponUnit();
        org.ywzj.rvp.event.RVP_TurretTraverseHandler.constrain(unit);
        // 弹架负责全部入膛，避免本体并行扣第二次库存。
        if (!tickRack()) super.tick();
        // 弹舱映射建立在父武器站（sighting_system）的 weaponBayUnits 上；
        // 若武器挂在子武器部件（如 SU-57 的 kh_38/kh_58），直接传子部件会因
        // weaponBayUnits 为空而跳过弹舱自动开关，故统一传根父武器站。
        RVP_WeaponSwitchSyncHelper.tick(unit.getRootParentWeaponUnit());
        RVP_FollowParentRotationHelper.tick(unit);
        boolean fireDown = !getVehicle().level().isClientSide() && isServerOperatorFiring();
        fireController.tick(fireDown);
    }

    protected boolean isServerOperatorFiring() {
        return false;
    }

    @Override
    public void onSwitchFrom() {
        fireController.reset();
    }

    protected boolean isCharged() {
        if (getData().getFireData().getChargeTick() <= 0) {
            return true;
        }
        return fireController.canShootNow();
    }

    protected float consumeChargeScale() {
        RVP_EnumFireMode mode = getData().getFireData().getFireMode();
        float scale = getData().getFireData().getChargePowerScale();
        if (getData().getFireData().getChargeTick() <= 0 || scale <= 1f) {
            return 1f;
        }
        float ratio = fireController.chargeRatio();
        if (!fireController.useContinuousChargeScale()) {
            setChargeTick(0);
        }
        return 1f + (scale - 1f) * ratio;
    }

    protected boolean requiresEntityLock(RVP_WeaponData data) {
        // 制导炸弹也使用同一锁定门，避免 GB-3 等 BOMB 在客户端绕过 IR armed 检查。
        // 只有发射段需要导引头接管的弹（IR/AIR/ARH/SARH）才要求实体锁定；
        // GPS（含末端 ARH）、激光、指令与反辐射预选都不在此列，不按 GPS 写特判。
        return (data.getWeaponKind() == RVP_EnumWeaponKind.MISSILE
                || data.getWeaponKind() == RVP_EnumWeaponKind.BOMB && data.isHomingProjectile())
                && data.isRequireLock()
                && data.launchPhaseRequiresSeekerLock();
    }

    protected boolean hasArmPreselectedTarget(WeaponUnit unit) {
        return unit != null && RVP_WeaponLockStateTable.getArmPreselectedVehicleId(unit) >= 0;
    }

    protected boolean passesOffAxisShootGate() {
        Integer maxOffAxisShootAngle = getData().getFireData().getMaxOffAxisShootAngle();
        if (maxOffAxisShootAngle == null) {
            return true;
        }
        Vec3 axis = resolveOffAxisReferenceDirection();
        Vec3 launch = resolveCurrentLaunchDirection();
        if (axis == null || launch == null || axis.lengthSqr() < 1.0E-6 || launch.lengthSqr() < 1.0E-6) {
            return true;
        }
        double angleDeg = Math.toDegrees(VectorUtil.angleBetween(axis.normalize(), launch.normalize()));
        return Double.isNaN(angleDeg) || angleDeg <= maxOffAxisShootAngle + 1.0E-4;
    }

    protected Vec3 resolveOffAxisReferenceDirection() {
        AbstractVehicle vehicle = getVehicle();
        if (vehicle instanceof FixedWingVehicle || vehicle instanceof RotaryWingVehicle) {
            return vehicle.getLookAngle();
        }
        WeaponUnit root = getWeaponUnit().getRootParentWeaponUnit();
        if (root != null) {
            Vec3 rootVec = root.worldVec();
            if (rootVec.lengthSqr() >= 1.0E-6) {
                return rootVec;
            }
        }
        return vehicle.getLookAngle();
    }

    protected Vec3 resolveCurrentLaunchDirection() {
        WeaponUnit launchUnit = getWeaponUnit();
        Vec3 aimed = launchUnit.worldVec(launchUnit.getXAimRot(), launchUnit.getYAimRot());
        if (aimed.lengthSqr() >= 1.0E-6) {
            return aimed;
        }
        Vec3 current = launchUnit.worldVec();
        if (current.lengthSqr() >= 1.0E-6) {
            return current;
        }
        return getVehicle().getLookAngle();
    }
}
