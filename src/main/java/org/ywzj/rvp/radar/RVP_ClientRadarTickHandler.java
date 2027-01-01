package org.ywzj.rvp.radar;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.state.RVP_ClientBoneModuleState;
import org.ywzj.rvp.client.state.RVP_ClientRadarOcclusion;
import org.ywzj.rvp.countermeasure.RVP_ChaffJamHelper;
import org.ywzj.rvp.countermeasure.RVP_ChaffJamState;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureSystemData;
import org.ywzj.rvp.countermeasure.RVP_EnumCountermeasureType;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BulletEntity;
import org.ywzj.rvp.ext.RadarUnitDataExt;
import org.ywzj.rvp.network.C2SRadarPowerToggle;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.vehicle.BoneModuleType;
import org.ywzj.vehicle.all.AllConfigs;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.weapon.BulletEntity;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.rvp.client.state.RVP_ClientRadarTargetHeights;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.seeker.Radar;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * 客户端玩家雷达探测近似（替代被删 {@code RadarUnitMixin#ywzj_rvp$tickDetect} 与
 * {@code RadarUnitMixin#ywzj_rvp$tickTargets}）。
 *
 * <p>本体 {@link RadarUnit#tickDetect()}（vanilla）对所有雷达一律使用
 * {@link Radar#detectTargets}，要求目标 yaw 与雷达扫描线（{@code yRot}）偏差
 * 在 {@code yRotSpeed/2} 内——对相控阵雷达（{@code scan_animation_mode == "phase"}，
 * 无机械旋转跟踪线）几乎探测不到目标。本类对 phase 雷达改用
 * {@link Radar#scanTargets} 语义的全扇区探测（只要求 yaw 在 [yRotMin,yRotMax] 内、
 * xRot 在扇区内，不要求跟踪线）并补入 RVP 弹体（本体按 {@code getBoundingBox().getSize() < 1}
 * 过滤掉小体积弹体）。2026-09-06 起未配置 phase 的雷达（mechanical/默认）RVP
 * <b>完全不干预</b>，保持纯本体行为（vanilla tickDetect/tickTargets）。</p>
 *
 * <p>原 mixin 还 HEAD-cancel 了 {@code tickTargets}，用自己的接触保持寿命
 * （contactHoldTick / scanPeriodTick / 扫描周期）并清理出扇区/高度、死亡、
 * 不可探测的目标。本类以客户端 tick 事件复刻等价语义：每 tick
 * 在本体清理前及扫描后刷新仍在扫描范围内目标的接触时间戳（保活），
 * 移除出扇区/高度/死亡/不可探测目标——目标在扫描间隙不会瞬间消失。</p>
 *
 * <p>实体 {@code RadarUnit} 为纯 Forge 服务端启动的"带毒"目标不可再 mixin，本类以
 * 客户端 tick 事件在玩家驾驶载具上执行等价逻辑；本体 vanilla {@code tickDetect} 无法
 * 取消，仍会每 tick 执行（其 DETECT 网络包回写循环会带上本类 detect 的目标，延迟一
 * tick）。非 phase 雷达本类完全不干预（纯本体行为）。</p>
 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_ClientRadarTickHandler {

    private static final Map<String, Integer> SCAN_SKIP_COUNTER = new HashMap<>();
    private static int lastVehicleId = Integer.MIN_VALUE;
    /** 锁定目标烧穿宽限（tick）：出有效发现距离后跟踪保持 5 秒，仍在外才脱锁。 */
    private static final long LOCKED_TRACK_GRACE_TICKS = 100L;
    /** 锁定目标离开烧穿范围的起始时刻（目标实体 id → gameTime），回到范围内即清除。 */
    private static final Map<Integer, Long> LOCKED_OUT_OF_BURN_THROUGH_SINCE = new HashMap<>();
    /** 雷达开关状态快照：key = 车辆ID + ":" + 雷达ID，value = isOn()。 */
    private static final Map<String, Boolean> RADAR_POWER_SNAPSHOT = new HashMap<>();
    /** 广播克隆允许参与实体接管的最大样本年龄倍数，基准为本体广播间隔。 */
    private static final int BROADCAST_HANDOVER_FRESHNESS_MULTIPLIER = 2;

    private RVP_ClientRadarTickHandler() {
    }

    /** 原生实体卸载时立即交接；不能等到 END，否则本体可能已经清掉硬锁。 */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide()
                && (event.getEntity().getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK
                || org.ywzj.rvp.client.state.RVP_ClientVirtualMissileState.target(event.getEntity().getId()) != null)) {
            // 调用本项目统一交接入口，仅迁移仍有新鲜广播样本的已有接触与硬锁。
            reconcilePlayerRadarTargets(false);
        }
    }

    /** 在世界实体开始更新前统一引用并保活；最后执行，覆盖其它 START 监听器的首次加载耗时。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onClientTickStart(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            // 先补齐本体新建的远距副本，避免接管航迹时用默认朝向判断。
            RVP_ClientRadarTargetHeights.refreshBroadcasts();
            // 调用本项目交接与保活入口：本体先 tickTargets 再 tickLock，不能等 END 才续期。
            reconcilePlayerRadarTargets(true);
        }
    }

    /** 只处理当前玩家拥有且开启的雷达，不重新建立已经解除的锁定。 */
    private static void reconcilePlayerRadarTargets(boolean holdPhaseContacts) {
        LocalVehiclePlayer player = LocalVehiclePlayer.instance;
        if (player == null || player.getPlayer() == null || player.vehicle == null
                || !(player.vehicle.level() instanceof net.minecraft.client.multiplayer.ClientLevel level)) {
            return;
        }
        // 调用统一清理，先移除旧版本遗留的自身航迹/硬锁，再进行本地与广播对象接管。
        RVP_RadarSelfFilter.purgeVehicle(player.vehicle);
        // 调用本体武器站入口，确认当前玩家拥有火控权限。
        WeaponUnit weapon = player.getWeaponUnit();
        if (weapon == null || weapon.getOwner() != player.getPlayer()) {
            return;
        }
        // 调用本体动力/损毁与驾驶员接口，只为当前玩家实际工作的雷达续期。
        boolean canHold = holdPhaseContacts && !player.vehicle.isDestroyed() && player.vehicle.hasPower()
                && !(player.vehicle.getDriver() instanceof GunnerEntity);
        // 调用本体部件列表，只向启用中的雷达迁移同 ID 对象。
        for (PartUnit<?> part : player.vehicle.getPartUnits()) {
            if (part instanceof RadarUnit radar && radar.isOn()) {
                // 调用既有接管逻辑，保留新鲜度校验及本地实体优先规则。
                reconcileTrackedEntityRepresentations(radar, weapon, level);
                // 调用本体数据与本项目模块状态，只接管 phase 雷达，机械雷达仍沿用本体寿命。
                if (canHold && radar.getData() instanceof RadarUnitDataExt ext
                        && "phase".equalsIgnoreCase(ext.ywzj_rvp$getScanAnimationMode())
                        && RVP_ClientBoneModuleState.isModuleActive(
                                player.vehicle.getId(), radar.getId(), BoneModuleType.RADAR)) {
                    // 调用完整几何/存活/广播新鲜度检查后续期，不扫描新目标、不恢复已解除的锁定。
                    tickContactHold(radar, level);
                    // 调用隐身距离过滤，提前保活也不能延续已超出有效发现距离的航迹。
                    applyAspectRcsFilter(radar, level.getGameTime());
                }
            }
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (LocalVehiclePlayer.instance == null) {
            return;
        }
        // 退出世界/回到主菜单时玩家实体被清空，getWeaponUnit() 内部会调用
        // getPlayer().getVehicle()，缺少此防护会 NPE 崩溃
        if (LocalVehiclePlayer.instance.getPlayer() == null) {
            return;
        }
        AbstractVehicle vehicle = LocalVehiclePlayer.instance.vehicle;
        if (vehicle == null || vehicle.level().isClientSide() == false) {
            return;
        }
        // [RVP] 雷达骨骼部件（2026-09-27）：客户端侧强制关闭——失效雷达骨对应的客户端
        // RadarUnit.on 若仍为 true（销毁只发生在服务端，单机双端 on 字段分叉），客户端
        // tickDetect/tickLock 会照常扫描锁定，玩家体感"雷达被摧毁后依旧能用"。
        // 与服务端 RVP_RadarModuleEnforcer 巡检对称：查客户端失效侧表（S2C 已推送），
        // on=true 且模块失效 → toggle(false) 压回。此压回同时让 syncRadarPowerStates
        // 的快照比对捕获到变化，向服务端补发 off 包，两端状态自然合拢。
        // 调用统一清理，覆盖本体本 tick 扫描后留下的自身条目，避免 phase 保活延续错误接触。
        RVP_RadarSelfFilter.purgeVehicle(vehicle);
        enforceDisabledRadars(vehicle);
        if (vehicle.isDestroyed() || !vehicle.hasPower()) {
            return;
        }
        // 炮手驾驶的载具由服务端 RVP_RadarScanService 扫描，本类只管玩家驾驶
        if (vehicle.getDriver() instanceof GunnerEntity) {
            return;
        }
        if (vehicle.getId() != lastVehicleId) {
            lastVehicleId = vehicle.getId();
            SCAN_SKIP_COUNTER.clear();
            RADAR_POWER_SNAPSHOT.clear();
            LOCKED_OUT_OF_BURN_THROUGH_SINCE.clear();
        }
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (weaponUnit == null) {
            return;
        }
        if (LocalVehiclePlayer.instance.getPlayer() != weaponUnit.getOwner()) {
            return;
        }
        // 雷达开关状态同步：客户端 toggle 是本地方法，服务端 isOn() 恒为 true，需把
        // 实际开关状态补发给服务端（外置雷达共享、RADAR_SEARCH 告警等随开关停用）
        syncRadarPowerStates(vehicle);
        for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
            if (!(partUnit instanceof RadarUnit radar) || !radar.isOn()) {
                continue;
            }
            // 调用本项目边界接管逻辑，在接触死亡清理前把同 ID 的近距实体/广播克隆
            // 统一到当前有效对象，避免本体先按对象引用判失锁、后按实体 ID 迁移的顺序缺陷。
            reconcileTrackedEntityRepresentations(
                    radar,
                    weaponUnit,
                    (net.minecraft.client.multiplayer.ClientLevel) vehicle.level()
            );
            RadarUnitData data = radar.getData();
            RadarUnitDataExt ext = data instanceof RadarUnitDataExt radarExt ? radarExt : null;
            boolean phaseMode = ext != null && "phase".equalsIgnoreCase(ext.ywzj_rvp$getScanAnimationMode());
            if (phaseMode) {
                // 调用同一保活检查，补验本 tick 移动后的目标；START 已先阻止本体按现实耗时误删。
                tickContactHold(radar, (net.minecraft.client.multiplayer.ClientLevel) vehicle.level());
                if (shouldSkipScan(radar, ext)) {
                    applyAspectRcsFilter(radar, vehicle.level().getGameTime());
                    continue;
                }
                scanPhaseRadar(radar);
                applyAspectRcsFilter(radar, vehicle.level().getGameTime());
            } else {
                // 未配置 phase 的雷达（mechanical/默认）= 纯本体行为：vanilla tickDetect/tickTargets 自行
                // 探测，RVP 不再补 RVP 弹体/接触保活（2026-09-06 用户决定删除 RVP 机械扫描支持，
                // 本体包/其他载具包的雷达不受 RVP 干预；scan_animation_mode 仅保留 phase 可选值）。
                // [RVP] 分角度 RCS（2026-09-16）：本体重填探测表后，把"距离 > max_scan_distance ×
                // 综合隐身因子（分角度插值 × 开启弹舱增幅）"的载具条目移除——仅裁剪距离，不改探测行为。
                applyAspectRcsFilter(radar, vehicle.level().getGameTime());
            }
            // 雷达箔条判定（客户端）：锁定目标周围箔条超阈值 → 脱锁 + 目标禁锁期（phase/非 phase 雷达都生效）
            Entity locked = radar.getLockedEntity();
            if (locked != null && locked.isAlive()) {
                RVP_ChaffJamHelper.tryJamLock(vehicle, radar, locked, vehicle.level().getGameTime());
            }
        }
        // 外置雷达（中继雷达）锁定箔条干扰：外置锁定的目标被箔条遮蔽时清除外置锁定
        tickExternalLockChaffJam(vehicle, weaponUnit);
    }

    /**
     * 在 512 格原生跟踪边界迁移雷达接触和硬锁引用。
     *
     * <p>同一服务端实体在客户端会先后表现为 {@code ClientLevel} 实体和
     * {@code serverEntities} 广播克隆。两者实体 ID 相同但对象引用不同；本体锁定检查先按
     * 对象引用判定、后按 ID 迁移，因此必须在下一次本体检查前完成统一。</p>
     */
    private static void reconcileTrackedEntityRepresentations(
            RadarUnit radar,
            WeaponUnit weaponUnit,
            net.minecraft.client.multiplayer.ClientLevel clientLevel
    ) {
        Entity radarLocked = radar.getLockedEntity();
        if (radarLocked != null) {
            Entity canonicalLocked = resolveCanonicalTrackedEntity(radarLocked.getId(), clientLevel);
            if (canonicalLocked != null && canonicalLocked != radarLocked
                    && RVP_RadarSelfFilter.passesPhaseHeight(radar, canonicalLocked)
                    && !isClientOccluded(radar, canonicalLocked)) {
                // 调用本体雷达探测写入接口，先把同 ID 接触切到新对象并刷新接触时间。
                radar.detect(canonicalLocked);
                // 调用本体雷达锁定接口，把硬锁从失效的近距实体/旧广播克隆迁移到新对象。
                radar.setLockedEntity(canonicalLocked);
                Entity weaponLocked = weaponUnit.getLockedEntity();
                if (weaponLocked != null
                        && weaponLocked.getId() == canonicalLocked.getId()
                        && weaponLocked != canonicalLocked) {
                    // 调用本体武器站锁定接口，让火控目标与已迁移的 RadarUnit 硬锁保持同一对象。
                    weaponUnit.setLockedEntity(canonicalLocked);
                }
            }
        }

        for (RadarUnit.DetectedObject detectedObject : radar.getDetectedEntities().values()) {
            Entity current = detectedObject.entity;
            if (current == null) {
                continue;
            }
            Entity canonical = resolveCanonicalTrackedEntity(current.getId(), clientLevel);
            if (canonical == null || canonical == current || !RVP_RadarSelfFilter.passesPhaseHeight(radar, canonical)) {
                continue;
            }
            detectedObject.entity = canonical;
            detectedObject.detectedPosition = canonical.getBoundingBox().getCenter();
            detectedObject.detectedTime = System.currentTimeMillis();
        }
    }

    /** 按“存活本地实体优先、仍新鲜广播克隆兜底”的顺序解析同 ID 目标对象。 */
    @Nullable
    private static Entity resolveCanonicalTrackedEntity(
            int entityId,
            net.minecraft.client.multiplayer.ClientLevel clientLevel
    ) {
        // 调用虚拟快照查询，转换期间即使旧真实对象尚存活也优先使用权威虚拟表示。
        Entity virtual = org.ywzj.rvp.client.state.RVP_ClientVirtualMissileState.target(entityId);
        if (virtual != null) return virtual;
        // 调用原版客户端世界按 ID 取实体，优先使用仍受原生网络跟踪的对象。
        Entity localEntity = clientLevel.getEntity(entityId);
        LocalVehiclePlayer.ServerEntity serverEntity = LocalVehiclePlayer.instance.serverEntities.get(entityId);
        Entity broadcastEntity = serverEntity == null ? null : serverEntity.entity;
        boolean localAlive = localEntity != null && localEntity.isAlive();
        boolean broadcastUsable = broadcastEntity != null
                && broadcastEntity.isAlive()
                && broadcastEntity.level() == clientLevel
                && isFreshBroadcastSample(
                        LocalVehiclePlayer.instance.getPlayer().tickCount,
                        serverEntity.updateTick,
                        AllConfigs.server.serverBroadcastEntitiesInterval.get()
                );
        return switch (chooseRepresentationSource(localAlive, broadcastUsable)) {
            case LOCAL -> localEntity;
            case BROADCAST -> broadcastEntity;
            case NONE -> null;
        };
    }

    /** 纯状态决策入口，供自动化测试覆盖近→远、远→近及无替代对象场景。 */
    static EntityRepresentationSource chooseRepresentationSource(boolean localAlive, boolean broadcastUsable) {
        if (localAlive) {
            return EntityRepresentationSource.LOCAL;
        }
        if (broadcastUsable) {
            return EntityRepresentationSource.BROADCAST;
        }
        return EntityRepresentationSource.NONE;
    }

    /** 判断广播样本是否仍足够新鲜，可安全承担 512 格边界的实体接管。 */
    static boolean isFreshBroadcastSample(int nowTick, @Nullable Integer updateTick, int intervalTicks) {
        if (updateTick == null) {
            return false;
        }
        long age = (long) nowTick - updateTick;
        long maxAge = (long) Math.max(intervalTicks, 1) * BROADCAST_HANDOVER_FRESHNESS_MULTIPLIER;
        return age >= 0L && age <= maxAge;
    }

    /** 客户端同 ID 目标当前应采用的实体表示来源。 */
    enum EntityRepresentationSource {
        /** 使用 ClientLevel 中的原生跟踪实体。 */
        LOCAL,
        /** 使用本体 serverEntities 中仍新鲜的广播克隆。 */
        BROADCAST,
        /** 当前没有可安全接管的实体对象。 */
        NONE
    }

    /**
     * [RVP] 分角度 RCS 后过滤（2026-09-16，phase/非 phase 通用）：把"距离 > 雷达
     * max_scan_distance × 综合隐身因子（rvp_radar_rcs_factor 分角度插值 × 开启弹舱增幅，
     * 见 {@link RVP_AspectRcs#detectionFactor}，封顶 1.0）"的<b>载具</b>条目从探测表移除。
     * 豁免：当前锁定目标（探测难、跟踪易——对标本体 MCHR 隐身机语义）与 RVP 弹体
     * （有自己的信号尺寸机制）。本体每 tick 重填探测表，本过滤在其后每 tick 执行，
     * 保证渲染与锁定候选拿到的表已裁剪。
     */
    private static void applyAspectRcsFilter(RadarUnit radar, long gameTime) {
        Entity locked = radar.getLockedEntity();
        Vec3 radarPos = radar.worldRadarPosition();
        double maxScan = radar.getMaxScanDistance();
        Iterator<Map.Entry<Integer, RadarUnit.DetectedObject>> it = radar.getDetectedEntities().entrySet().iterator();
        while (it.hasNext()) {
            RadarUnit.DetectedObject detectedObject = it.next().getValue();
            Entity target = detectedObject.entity;
            if (target == null) {
                continue;
            }
            if (isClientOccluded(radar, target)) {
                if (locked != null && locked.getId() == target.getId()) {
                    RVP_RadarOcclusion.breakLockForOccluded(radar, target);
                }
                it.remove();
                continue;
            }
            if (!(target instanceof AbstractVehicle targetVehicle) || !target.isAlive()) {
                continue;
            }
            // 广播副本尚未收到姿态时不能按默认后向猜测可见性，已有硬锁沿用原宽限。
            boolean known = !targetVehicle.remote || !RVP_AspectRcs.needsRadarState(targetVehicle)
                    || RVP_ClientRadarTargetHeights.hasAspect(targetVehicle);
            double factor = known ? RVP_AspectRcs.detectionFactor(targetVehicle, radarPos) : 0.0D;
            double effectiveRange = maxScan * factor;
            // 新目标与锁定宽限共用实时隐身距离。
            boolean withinBurnThrough = known && RVP_AspectRcs.radarDistanceSqr(target, radarPos, target.position())
                    <= effectiveRange * effectiveRange;
            boolean isLockedTarget = locked != null && target.getId() == locked.getId();
            if (!isLockedTarget) {
                // 非锁定目标：出烧穿范围（综合隐身因子压缩后的有效发现距离）即移除
                if (!withinBurnThrough) {
                    it.remove();
                }
                continue;
            }
            // 目的：锁定目标烧穿语义（2026-09-16 用户定版）——出烧穿范围后跟踪保持 5 秒
            //（期间回到烧穿范围内即恢复计时清除）；5 秒后仍在范围外 → 移出探测表并清除锁定。
            if (withinBurnThrough) {
                LOCKED_OUT_OF_BURN_THROUGH_SINCE.remove(target.getId());
                continue;
            }
            long since = LOCKED_OUT_OF_BURN_THROUGH_SINCE.getOrDefault(target.getId(), -1L);
            if (since < 0) {
                LOCKED_OUT_OF_BURN_THROUGH_SINCE.put(target.getId(), gameTime);
                continue;
            }
            if (gameTime - since >= LOCKED_TRACK_GRACE_TICKS) {
                LOCKED_OUT_OF_BURN_THROUGH_SINCE.remove(target.getId());
                it.remove();
                radar.setLockedEntity(null);
            }
        }
    }

    /** 外置雷达锁定箔条判定（客户端）：外置锁定目标周围箔条超阈值 → 清除外置锁定请求并同步服务端。 */
    private static void tickExternalLockChaffJam(AbstractVehicle vehicle, WeaponUnit weaponUnit) {
        if (weaponUnit == null) {
            return;
        }
        Entity extLocked = RVP_ExternalRadarLinkHelper.getClientLockedEntity(
                vehicle, vehicle.level().dimension().location());
        if (extLocked == null || !extLocked.isAlive()) {
            return;
        }
        RVP_CountermeasureSystemData chaff = RVP_ChaffJamHelper.resolveChaffConfig(extLocked);
        if (chaff == null) {
            return;
        }
        int count = RVP_ChaffJamHelper.countDecoysNear(
                vehicle, extLocked, chaff.getRadarJamRadius(), org.ywzj.rvp.countermeasure.RVP_EnumCountermeasureType.CHAFF);
        if (count < chaff.getRadarJamCount()) {
            return;
        }
        // 清除客户端外置锁定请求与本地侧表，并发送 C2SClearExternalRadarLock 让服务端清除
        RVP_ExternalRadarLinkHelper.clearClientLockRequest(weaponUnit);
        org.ywzj.rvp.countermeasure.RVP_ChaffJamState.setCooldown(
                extLocked.getUUID(), vehicle.level().getGameTime(), chaff.getRadarJamCooldownTick());
    }

    /**
     * 扫描后保活 + 过期清理（替代被删 {@code RadarUnitMixin#ywzj_rvp$tickTargets} 的
     * 客户端部分）：目标仍在扫描范围内（高度/方位限位/扇区）→ {@link RadarUnit#detect}
     * 刷新接触时间戳，即使扫描节流间隙也不消失；出范围/死亡/不可探测 → 移除。
     */
    private static void tickContactHold(RadarUnit radar, net.minecraft.client.multiplayer.ClientLevel clientLevel) {
        float yMin = radar.getYRotMin();
        float yMax = radar.getYRotMax();
        float xRot = radar.getXRot();
        float sectorHalf = radar.getScanSectorAngle() / 2.0f;
        Vec3 radarPos = radar.worldRadarPosition();
        double maxDistSq = radar.getMaxScanDistance() * radar.getMaxScanDistance();
        Iterator<Map.Entry<Integer, RadarUnit.DetectedObject>> it = radar.getDetectedEntities().entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, RadarUnit.DetectedObject> entry = it.next();
            RadarUnit.DetectedObject detectedObject = entry.getValue();
            Entity targetEntity = detectedObject.entity;
            if (targetEntity == null || !targetEntity.isAlive()) {
                it.remove();
                continue;
            }
            // 广播对象从未加入 ClientLevel，服务端停止广播后其 isAlive() 仍会保持 true。
            // 调用本项目表示有效性检查，以本地实体身份或新鲜广播样本证明接触仍有效；
            // 车辆与弹体统一执行，防止为 512 格硬锁接管保留克隆后重新引入静止鬼影。
            if (!isCurrentTrackedRepresentation(targetEntity, clientLevel)) {
                it.remove();
                continue;
            }
            if (isClientOccluded(radar, targetEntity)) {
                RVP_RadarOcclusion.breakLockForOccluded(radar, targetEntity);
                it.remove();
                continue;
            }
            if (targetEntity instanceof BulletEntity || targetEntity instanceof RVP_BulletEntity
                    || targetEntity instanceof RVP_BaseBullet bullet && !bullet.isRadarDetectableAmmo()) {
                it.remove();
                continue;
            }
            // scan_vehicle_only：非载具目标（弹药/干扰物等）不保活，立即移除
            if (RVP_RadarScanHelper.isVehicleOnly(radar) && !(targetEntity instanceof AbstractVehicle)) {
                it.remove();
                continue;
            }
            detectedObject.detectedPosition = targetEntity.getBoundingBox().getCenter();
            if (!RVP_RadarScanHelper.isWithinScanHeight(radar, targetEntity, detectedObject.detectedPosition)) {
                it.remove();
                continue;
            }
            // 超出最大扫描距离：移除（否则保活会令飞出雷达范围的敌机持续显示/保持锁定）
            // 保活的标称量程与首次发现按同一种距离判断，避免高空目标反复消失。
            if (RVP_AspectRcs.radarDistanceSqr(targetEntity, radarPos, detectedObject.detectedPosition) > maxDistSq) {
                it.remove();
                continue;
            }
            Vec2 aimRot = radar.aimRot(detectedObject.detectedPosition);
            float y = RVP_RadarScanHelper.normalizeYawForLimits((float) aimRot.y, yMin, yMax);
            if (!RVP_RadarScanHelper.isYawWithin(y, yMin, yMax)
                    || Math.abs(aimRot.x - xRot) > sectorHalf) {
                it.remove();
                continue;
            }
            // 仍在扫描范围内：刷新接触时间戳保活
            radar.detect(targetEntity);
        }
    }

    /** 判断接触对象是否仍是本地世界实体，或仍由新鲜广播样本持有。 */
    private static boolean isCurrentTrackedRepresentation(
            Entity entity,
            net.minecraft.client.multiplayer.ClientLevel clientLevel
    ) {
        // 调用原版客户端世界按 ID 取实体，并要求对象引用一致，排除已经被同 ID 新实体取代的旧对象。
        Entity localEntity = clientLevel.getEntity(entity.getId());
        if (localEntity == entity && localEntity.isAlive()) {
            return true;
        }
        LocalVehiclePlayer.ServerEntity serverEntity = LocalVehiclePlayer.instance.serverEntities.get(entity.getId());
        return serverEntity != null
                && serverEntity.entity == entity
                && entity.level() == clientLevel
                && isFreshBroadcastSample(
                        LocalVehiclePlayer.instance.getPlayer().tickCount,
                        serverEntity.updateTick,
                        AllConfigs.server.serverBroadcastEntitiesInterval.get()
                );
    }

    /** phase 雷达全扇区扫描（替代原 mixin phase 分支，scanTargets 不要求跟踪线）。 */
    private static void scanPhaseRadar(RadarUnit radar) {
        if (!(radar.getVehicle().level() instanceof net.minecraft.client.multiplayer.ClientLevel clientLevel)) {
            return;
        }
        // 与本体 Radar.getClientLevelEntities 一致：客户端扫描必须合并 serverEntities（超视距远程实体），
        // 否则 entitiesForRendering() 只含本地跟踪实体，视距外目标扫不到 → 雷达点/锁框消失
        Iterable<Entity> allEntities = mergedClientEntities(clientLevel);
        Vec3 radarPos = radar.worldRadarPosition();
        float yMin = radar.getYRotMin();
        float yMax = radar.getYRotMax();
        float sectorHalf = radar.getScanSectorAngle() / 2.0f;
        List<Entity> entities = RVP_RadarScanHelper.scanRadarArea(allEntities, radar.getVehicle(), radarPos,
                radar.getMaxScanDistance(), (entity, entityPos) -> {
            if (isClientOccluded(radar, entity)) {
                return false;
            }
            if (!RVP_RadarScanHelper.isWithinScanHeight(radar, entity, entityPos)) {
                return false;
            }
            Vec2 aimRot = radar.aimRot(entityPos);
            // 方位角必须归一化后判定：vecToRot 的 yaw 是 [-180,180]，
            // 搜索雷达常配 y_rot_min=0 / y_rot_max=360，原始负 yaw 会被误排（后半球丢失）。
            // 与 tickContactHold / RVP_RadarScanService 服务端扫描保持同一归一化语义。
            float y = RVP_RadarScanHelper.normalizeYawForLimits((float) aimRot.y, yMin, yMax);
            return RVP_RadarScanHelper.isYawWithin(y, yMin, yMax)
                    && !(Math.abs(aimRot.x - radar.getXRot()) > sectorHalf);
        });
        RVP_RadarScanHelper.filterUndetectableRvpAmmo(entities);
        // scan_vehicle_only：仅保留载具目标，跳过弹药/干扰物补入（它们都不是载具）
        if (RVP_RadarScanHelper.isVehicleOnly(radar)) {
            entities.removeIf(entity -> !(entity instanceof AbstractVehicle));
        } else {
            RVP_RadarScanHelper.appendRvpAmmoTargets(radar, entities, allEntities, false);
            // 干扰物雷达可扫描性：热焰弹不入表、箔条入表
            RVP_RadarScanHelper.filterRadarInvisibleDecoys(entities);
            RVP_RadarScanHelper.appendRadarVisibleChaffDecoys(radar, entities, allEntities);
        }
        // radarammo 诊断（默认关）：BVR 弹药探测回归排查——记录本地/克隆弹药计数、
        // 每弹距离/因子/过门结果，一次开火测试即可定位探测半径被什么钳住
        if (RVP_RadarAmmoDebug.isEnabled()) {
            java.util.Set<Integer> detectedIds = new java.util.HashSet<>();
            for (Entity entity : entities) {
                detectedIds.add(entity.getId());
            }
            java.util.Set<Integer> localIds = new java.util.HashSet<>();
            for (Entity entity : clientLevel.entitiesForRendering()) {
                localIds.add(entity.getId());
            }
            RVP_RadarAmmoDebug.logScan(radar.getVehicle(), radar.getId(),
                    radar.getMaxScanDistance(), allEntities, localIds, detectedIds);
        }
        RVP_RadarScanHelper.publishScanContacts(radar, entities);
    }

    /** 客户端已加载实体 = 本地跟踪实体 ∪ 新鲜 serverEntities（去重），复刻本体 getClientLevelEntities 语义。 */
    private static Iterable<Entity> mergedClientEntities(net.minecraft.client.multiplayer.ClientLevel clientLevel) {
        List<Entity> merged = new ArrayList<>();
        java.util.Set<Integer> ids = new java.util.HashSet<>();
        for (Entity entity : clientLevel.entitiesForRendering()) {
            // 调用虚拟目标查询，避免真实对象移除包到达前按同 ID 去重漏掉新表示。
            Entity virtual = org.ywzj.rvp.client.state.RVP_ClientVirtualMissileState.target(entity.getId());
            merged.add(virtual == null ? entity : virtual);
            ids.add(entity.getId());
            // 保留广播待命对象；下方按 ID 去重和样本年龄过滤，既不重复扫描，
            // 也不因本帧刚锁定或下一帧卸载而必须等待下一次服务端广播。
        }
        int nowTick = LocalVehiclePlayer.instance.getPlayer().tickCount;
        int intervalTicks = AllConfigs.server.serverBroadcastEntitiesInterval.get();
        for (LocalVehiclePlayer.ServerEntity serverEntity : LocalVehiclePlayer.instance.serverEntities.values()) {
            if (serverEntity == null
                    || serverEntity.entity == null
                    || !serverEntity.entity.isAlive()
                    || serverEntity.entity.level() != clientLevel
                    || !isFreshBroadcastSample(nowTick, serverEntity.updateTick, intervalTicks)
                    || !ids.add(serverEntity.entity.getId())) {
                continue;
            }
            merged.add(serverEntity.entity);
        }
        return merged;
    }

    /** 客户端按服务端下发的遮挡名单判断本车雷达目标是否被方块挡住。 */
    private static boolean isClientOccluded(RadarUnit radar, Entity target) {
        if (radar == null || target == null) {
            return false;
        }
        AbstractVehicle vehicle = radar.getVehicle();
        return vehicle != null && RVP_ClientRadarOcclusion.isOccluded(
                vehicle.level(), vehicle.getId(), radar.getId(), target.getId());
    }

    /** 复刻原 mixin {@code shouldSkipScan}：phase 雷达按 scanPeriodTick 节流扫描。 */
    private static boolean shouldSkipScan(RadarUnit radar, RadarUnitDataExt ext) {
        int period = 1;
        int p = ext.ywzj_rvp$getScanPeriodTick();
        if (p > 0) {
            period = p;
        }
        String key = radar.getId();
        int counter = SCAN_SKIP_COUNTER.merge(key, 1, Integer::sum);
        if (counter < period) {
            return true;
        }
        SCAN_SKIP_COUNTER.put(key, 0);
        return false;
    }

    /**
     * 将客户端雷达实际开关状态同步到服务端。
     *
     * <p>本体 {@link RadarUnit#toggle(Boolean)} 是纯客户端本地方法（只改客户端 {@code on} 字段，
     * 不发网络包），服务端 {@code isOn()} 恒为 true：关闭雷达后服务端仍认为雷达在扫描，
     * 外置雷达共享、RADAR_SEARCH 告警等链路不会随开关停用。此处每 tick 比对快照，状态
     * 变化时补发 {@link C2SRadarPowerToggle}，服务端对对应雷达执行同样的开关。非 mixin
     * 实现：不触碰本体字节码，覆盖所有客户端 toggle 入口（TOGGLE_RADAR 键、HMD 雷达模式等）。</p>
     */
    private static void syncRadarPowerStates(AbstractVehicle vehicle) {
        for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
            if (!(partUnit instanceof RadarUnit radar)) {
                continue;
            }
            String key = vehicle.getId() + ":" + radar.getId();
            boolean on = radar.isOn();
            Boolean cached = RADAR_POWER_SNAPSHOT.put(key, on);
            if (cached == null || cached == on) {
                continue;
            }
            RVP_Network.CHANNEL.sendToServer(new C2SRadarPowerToggle(vehicle.getId(), radar.getId(), on));
        }
    }

    /**
     * [RVP] 雷达骨骼部件客户端强压（2026-09-27）：客户端雷达 on 与服务端分叉（on 不进
     * 同步，销毁只发生在服务端），客户端 on=true 的失效雷达仍会 tickDetect/tickLock。
     * 查客户端失效侧表 {@link RVP_ClientBoneModuleState}，模块失效且客户端 on=true 时
     * toggle(false) 压回（清客户端锁定目标，与服务端巡检对称）。
     */
    private static void enforceDisabledRadars(AbstractVehicle vehicle) {
        for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
            if (partUnit instanceof RadarUnit radarUnit && radarUnit.isOn()
                    && !RVP_ClientBoneModuleState.isModuleActive(
                            vehicle.getId(), radarUnit.getId(), BoneModuleType.RADAR)) {
                radarUnit.toggle(false);
            }
        }
    }
}
