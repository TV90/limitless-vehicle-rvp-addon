package org.ywzj.rvp.client.state;

import org.ywzj.rvp.radar.RVP_RadarOcclusion;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import org.ywzj.rvp.guidance.RVP_GuidanceActiveConfig;
import org.ywzj.rvp.guidance.RVP_GuidanceModelResolver;
import org.ywzj.rvp.guidance.RVP_GuidancePhase;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeGeometry;
import org.ywzj.rvp.network.C2SSetArmPreselect;
import org.ywzj.rvp.network.S2CRadarOcclusion;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.vehicle.BoneApsConfig;
import org.ywzj.rvp.vehicle.BoneModuleType;
import org.ywzj.rvp.vehicle.RVP_ApsRadiationHelper;
import org.ywzj.rvp.weapon.AntiRadiationSeekerHelper;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.rvp.weapon.damage.RVP_VehicleHitboxFactorManager;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

public class RVP_ClientArmState {

    public record Contact(int vehicleId, int radarIndex, Vec3 position, boolean locked, double score,
                          /** 最近一次脉冲的遮挡终点，与界面和制导使用的位置分开。 */ Vec3 probeEnd) {
    }

    private static final RVP_ClientArmState INSTANCE = new RVP_ClientArmState();

    private boolean active;
    private final List<Contact> contacts = new ArrayList<>();
    private final Map<Long, Integer> pulseTickMap = new HashMap<>();
    private int cursorIndex;
    private int lockedVehicleId = -1;
    private int lockedRadarIndex = -1;
    /** 短时丢失脉冲时复核原遮挡点，不回退到低处的部件枢轴。 */
    private Vec3 lastProbeEnd;
    /** 最近发给服务端的辐射源及发送时间，持续选中时每秒补报一次。 */
    private long lockedKeySent = Long.MIN_VALUE;
    /** 按本地世界游戏刻限流，换武器站或切换目标时立即上报。 */
    private long lastSentTick;
    /** 连续无 contact 的 tick 数，用于去抖动。 */
    private int lostTicks = 0;

    private RVP_ClientArmState() {
    }

    public static RVP_ClientArmState getInstance() {
        return INSTANCE;
    }

    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            clear();
            return;
        }
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (weaponUnit == null) {
            clear();
            return;
        }
        var weaponOpt = weaponUnit.getCurrentWeapon();
        if (weaponOpt.isEmpty()) {
            clear();
            return;
        }
        var weapon = weaponOpt.get();
        if (!(weapon.getData() instanceof RVP_WeaponData rvpData)) {
            clear();
            return;
        }
        if (!rvpData.isAntiRadiationMissile()) {
            clear();
            return;
        }
        if (!weaponUnit.isSeekerOn()) {
            clear();
            return;
        }
        if (!(player.getVehicle() instanceof AbstractVehicle vehicle)) {
            clear();
            return;
        }

        WeaponUnit root = weaponUnit.getRootParentWeaponUnit();
        if (root == null) {
            clear();
            return;
        }

        float seekerFov = 60f;
        float seekRange = 900f;
        int pulseMemoryTick = 25;
        float lockedBonus = 0.5f;

        RVP_GuidanceActiveConfig guidance = RVP_GuidanceModelResolver.resolveActive(
                rvpData, RVP_GuidancePhase.MAIN);
        // [RVP] 目的（2026-09-14 定版）：max_lock_angle = 打出去时的扫描范围——预选锥角直接
        // 用该值（不再减半），与导弹离轴捕获圈（max_off_axis_lock_angle）同口径
        seekerFov = guidance.maxLockAngle();
        seekRange = (float) RVP_GuidanceRuntimeGeometry.resolveScanRadius(guidance.targetDistanceRange());
        pulseMemoryTick = guidance.radiationPulseMemoryTick();
        lockedBonus = guidance.armLockedEmitterBonus();

        // Use weapon mount pivot position + rotation (same as old approach)
        Vec3 seekerPos = root.worldPivotPosition();
        Vec2 rot = root.worldRot();
        Vec3 seekerLook = VectorUtil.rotToVec(rot.x, rot.y);

        // 敌我识别：已锁定目标被确认友方/己方时立即清锁并通知服务端。
        if (lockedVehicleId >= 0 && mc.level != null
                && mc.level.getEntity(lockedVehicleId) instanceof AbstractVehicle lockedVehicle
                && RVP_ClientIff.relation(lockedVehicle).friendly()) {
            clear();
        }

        contacts.clear();
        scanContacts(player, vehicle, seekerPos, seekerLook, seekerFov, seekRange, player.tickCount, pulseMemoryTick, lockedBonus, contacts);
        contacts.sort(Comparator.comparingDouble(Contact::score));
        active = true;
        // 无脉冲时仅保留配置的记忆窗口，不能每刻重置计数让旧预选永久有效。
        if (!contacts.isEmpty()) {
            lostTicks = 0;
        } else if (lockedVehicleId >= 0 && ++lostTicks > pulseMemoryTick) {
            clear();
            return;
        }

        if (cursorIndex >= contacts.size()) {
            cursorIndex = 0;
        }

        if (!contacts.isEmpty()) {
            int lockedIndex = -1;
            // 调用统一可选中索引判定：预选辐射源可以是真实雷达(>=0)或 APS 伪辐射源(-2)
            if (lockedVehicleId >= 0
                    && AntiRadiationSeekerHelper.isSelectableEmitterIndex(lockedRadarIndex)) {
                for (int i = 0; i < contacts.size(); i++) {
                    Contact c = contacts.get(i);
                    if (c.vehicleId() == lockedVehicleId && c.radarIndex() == lockedRadarIndex) {
                        lockedIndex = i;
                        break;
                    }
                }
            }
            if (lockedIndex >= 0) {
                cursorIndex = lockedIndex;
                ensureLocked(contacts.get(cursorIndex), root);
            } else {
                cursorIndex = 0;
                ensureLocked(contacts.get(0), root);
            }
        } else {
            // 间歇性脉冲继续保留。地形挡住原辐射源时清理旧预选并通知服务端。
            if (lockedVehicleId >= 0) {
                var target = player.level().getEntity(lockedVehicleId);
                if (target == null) {
                    var remote = LocalVehiclePlayer.instance.serverEntities.get(lockedVehicleId);
                    if (remote != null) target = remote.entity;
                }
                if (target instanceof AbstractVehicle emitter && AntiRadiationSeekerHelper.isPreselectionBlocked(
                        root, emitter, lockedRadarIndex, lastProbeEnd)) {
                    pulseTickMap.remove(AntiRadiationSeekerHelper.emitterKey(lockedVehicleId, lockedRadarIndex));
                    clear();
                }
            }
        }
    }

    public void selectPrev() {
        if (!active || contacts.isEmpty()) {
            return;
        }
        cursorIndex = (cursorIndex - 1 + contacts.size()) % contacts.size();
        WeaponUnit root = getRoot();
        if (root != null) {
            ensureLocked(contacts.get(cursorIndex), root);
        }
    }

    public void selectNext() {
        if (!active || contacts.isEmpty()) {
            return;
        }
        cursorIndex = (cursorIndex + 1) % contacts.size();
        WeaponUnit root = getRoot();
        if (root != null) {
            ensureLocked(contacts.get(cursorIndex), root);
        }
    }

    private void clear() {
        active = false;
        contacts.clear();
        cursorIndex = 0;
        lostTicks = 0;
        if (lockedVehicleId >= 0 || lockedRadarIndex >= 0 || lockedKeySent != Long.MIN_VALUE) {
            lockedVehicleId = -1;
            lockedRadarIndex = -1;
            lockedKeySent = Long.MIN_VALUE;
            lastProbeEnd = null;
            WeaponUnit root = getRoot();
            if (root != null) {
                RVP_WeaponLockStateTable.setArmPreselected(root, -1, -1, null);
            }
            // [RVP] 目的（2026-09-14 崩溃修复）：退出存档时连接已断开（getConnection()=null），
            // SimpleChannel.sendToServer 会 NPE 崩游戏——本地状态已清空，跳过上报即可。
            if (Minecraft.getInstance().getConnection() != null) {
                RVP_Network.CHANNEL.sendToServer(C2SSetArmPreselect.clear());
            }
        }
    }

    private void ensureLocked(Contact c, WeaponUnit root) {
        lockedVehicleId = c.vehicleId();
        lockedRadarIndex = c.radarIndex();
        lastProbeEnd = c.probeEnd();
        long key = AntiRadiationSeekerHelper.emitterKey(lockedVehicleId, lockedRadarIndex);
        long now = root.getVehicle().level().getGameTime();
        // 首包早于目标加载、换站或服务端清空状态后，相同目标也能重新同步。
        boolean changed = key != lockedKeySent
                || RVP_WeaponLockStateTable.getArmPreselectedVehicleId(root) != lockedVehicleId
                || RVP_WeaponLockStateTable.getArmPreselectedRadarIndex(root) != lockedRadarIndex;
        if (!changed && now >= lastSentTick && now - lastSentTick < 20) return;
        RVP_WeaponLockStateTable.setArmPreselected(root, lockedVehicleId, lockedRadarIndex, c.position());
        if (Minecraft.getInstance().getConnection() != null) {
            RVP_Network.CHANNEL.sendToServer(C2SSetArmPreselect.set(lockedVehicleId, lockedRadarIndex, c.position()));
            lockedKeySent = key;
            lastSentTick = now;
        }
    }

    private static void scanContacts(LocalPlayer player, AbstractVehicle excludeVehicle, Vec3 seekerPos, Vec3 seekerLook, float seekerFov, float seekRange, int tickCount, int pulseMemoryTick, float lockedBonus, List<Contact> out) {
        List<AbstractVehicle> candidates = new ArrayList<>();
        HashSet<Integer> ids = new HashSet<>();
        double range = Math.max(seekRange, 1f);
        double rangeSqr = range * range;
        // O(实体) 遍历已加载载具，替代 ±seekRange（反辐射导弹索敌可达数千格）立方体 getEntitiesOfClass
        for (net.minecraft.world.entity.Entity entity
                : ((net.minecraft.client.multiplayer.ClientLevel) player.level()).entitiesForRendering()) {
            if (!(entity instanceof AbstractVehicle v) || v == excludeVehicle) {
                continue;
            }
            if (entity.getBoundingBox().getCenter().distanceToSqr(seekerPos) > rangeSqr) {
                continue;
            }
            // 敌我识别：只排除已确认己方/友方，未知保留（以服务端判定为准）。
            if (RVP_ClientIff.relation(v).friendly()) {
                continue;
            }
            if (ids.add(v.getId())) {
                candidates.add(v);
            }
        }
        for (LocalVehiclePlayer.ServerEntity serverEntity : LocalVehiclePlayer.instance.serverEntities.values()) {
            if (serverEntity == null || serverEntity.entity == null) continue;
            if (serverEntity.entity instanceof AbstractVehicle v && v != excludeVehicle) {
                if (RVP_ClientIff.relation(v).friendly()) continue;
                if (ids.add(v.getId())) {
                    candidates.add(v);
                }
            }
        }

        // 先收集视场内的常规雷达辐射源（损坏或关闭的雷达不算辐射源）。
        // 只为地形遮挡取本机最大 OBB 顶部，原测距、离轴角和 HUD 信号位置保持不变。
        Vec3 probeOrigin = RVP_RadarOcclusion.vehicleProbe(excludeVehicle);
        List<Contact> radarContacts = new ArrayList<>();
        for (AbstractVehicle vehicle : candidates) {
            for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
                if (!(partUnit instanceof RadarUnit radarUnit)) continue;
                if (!radarUnit.isOn()) continue;
                // 调用客户端骨骼模块状态：RADAR 模块失效视为雷达损坏，不再作为常规辐射源。
                if (!RVP_ClientBoneModuleState.isModuleActive(
                        vehicle.getId(), radarUnit.getId(), BoneModuleType.RADAR)) continue;

                Vec3 radarPos = radarUnit.worldRadarPosition();
                double distance = radarPos.distanceTo(seekerPos);
                if (distance > seekRange) continue;

                Vec3 toRadar = radarPos.subtract(seekerPos);
                double angle = Math.toDegrees(VectorUtil.angleBetween(seekerLook, toRadar));
                if (angle > seekerFov) continue;

                boolean locked = radarUnit.getLockedEntity() != null;
                long key = AntiRadiationSeekerHelper.emitterKey(vehicle.getId(), radarUnit.getIndex());
                // 先判定波束和短时脉冲记忆。遮挡时连锁定波束也不能刷新辐射源位置。
                boolean sweep = !locked && isScanRadiatingToSeekerClient(radarUnit, seekerPos, tickCount);
                if (!locked && !sweep) {
                    Integer last = INSTANCE.pulseTickMap.get(key);
                    if (pulseMemoryTick <= 0 || last == null || tickCount - last > pulseMemoryTick) continue;
                }
                // 跳过透明方块，保留弹上独立的最后已知位置记忆。
                Vec3 probeEnd = RVP_RadarOcclusion.radarProbe(radarUnit);
                if (RVP_RadarOcclusion.isBlockedBetweenCenters(player.level(), probeOrigin, probeEnd, vehicle)) {
                    INSTANCE.pulseTickMap.remove(key);
                    continue;
                }
                if (sweep) INSTANCE.pulseTickMap.put(key, tickCount);
                double score = AntiRadiationSeekerHelper.score(seekerPos, seekerLook, seekerFov, seekRange, radarPos, locked, lockedBonus);
                radarContacts.add(new Contact(vehicle.getId(), radarUnit.getIndex(), radarPos, locked, score, probeEnd));
            }
        }
        out.addAll(radarContacts);
        // APS 是弱辐射：视场内出现任意常规雷达辐射源时只攻击常规雷达，不生成 APS 接触。
        if (!radarContacts.isEmpty()) {
            return;
        }
        // 无常规雷达源时扫描 APS 弱辐射源：整车开启、完好探测器覆盖本机、辐射源在视场与 20×探测半径内。
        for (AbstractVehicle vehicle : candidates) {
            // 调用客户端 APS 总开关镜像：关闭的 APS 不辐射、不显示。
            if (!RVP_ClientApsPowerState.isEnabled(vehicle)) continue;
            // 同目标雷达开机（即使当前扫描脉冲未扫到本机）时辐射源只显示雷达名称，不显示 APS。
            if (RVP_ApsRadiationHelper.hasWorkingRadarOn(vehicle,
                    bone -> RVP_ClientBoneModuleState.isModuleActive(
                            vehicle.getId(), bone, BoneModuleType.RADAR))) continue;
            // 调用本车 APS 配置：无 APS 配置的载具不生成 APS 辐射源。
            Map<String, BoneApsConfig> devices =
                    RVP_VehicleHitboxFactorManager.INSTANCE.resolveApsDevices(vehicle);
            if (devices == null || devices.isEmpty()) continue;
            // 调用共享 APS 辐射几何：excludeVehicle 即本机（反辐射导引头所属载具/运载机）。
            RVP_ApsRadiationHelper.ApsRadiationSource source = RVP_ApsRadiationHelper.resolveVisibleEmitter(
                    vehicle, devices,
                    bone -> RVP_ClientBoneModuleState.isModuleActive(
                            vehicle.getId(), bone, BoneModuleType.APS),
                    excludeVehicle, seekerPos, seekerLook, seekerFov, seekRange);
            if (source == null) continue;
            Vec3 apsPos = source.position();
            // APS 弱辐射沿用与服务端一致的视线过滤。
            Vec3 probeEnd = RVP_RadarOcclusion.boneProbe(vehicle, source.boneName(), apsPos);
            if (RVP_RadarOcclusion.isBlockedBetweenCenters(player.level(), probeOrigin, probeEnd, vehicle)) continue;
            double score = AntiRadiationSeekerHelper.score(
                    seekerPos, seekerLook, seekerFov, seekRange, apsPos, false, lockedBonus);
            out.add(new Contact(vehicle.getId(), RVP_ApsRadiationHelper.EMITTER_INDEX, apsPos, false, score, probeEnd));
        }
    }

    private static boolean isScanRadiatingToSeekerClient(RadarUnit radarUnit, Vec3 seekerPos, int tickCount) {
        // 本体 118 号广播克隆不带载具与部件朝向，克隆雷达朝向恒为零；继续按扇区判定会把
        // 超视距辐射源整段滤掉。克隆目标以雷达开机并处于导引头距离/视场为准。
        if (radarUnit.getVehicle().remote) {
            return true;
        }
        int periodTick = 20;
        if (radarUnit.getData() instanceof org.ywzj.rvp.ext.RadarUnitDataExt ext) {
            int scanPeriodTick = ext.ywzj_rvp$getScanPeriodTick();
            if (scanPeriodTick > 0) {
                periodTick = scanPeriodTick;
            }
        }
        if (periodTick <= 0) {
            periodTick = 20;
        }
        int phase = Math.abs((radarUnit.getVehicle().getId() * 31) ^ (radarUnit.getIndex() * 131)) % periodTick;
        if ((tickCount + phase) % periodTick != 0) {
            return false;
        }
        Vec2 aimRot = radarUnit.aimRot(seekerPos);
        if (aimRot.y < radarUnit.getYRotMin() || aimRot.y > radarUnit.getYRotMax()) {
            return false;
        }
        return !(Math.abs(aimRot.x - radarUnit.getXRot()) > radarUnit.getScanSectorAngle() / 2.0f);
    }

    private static WeaponUnit getRoot() {
        // [RVP] 目的（2026-09-14 崩溃修复）：退出存档时 LocalVehiclePlayer.getPlayer() 已为
        // null，本体 getWeaponUnit() 内部直接解引用玩家坐标（LocalVehiclePlayer.java:656）
        // 会 NPE 崩游戏；玩家离场后预选状态本就无需上报，返回 null 走调用方的清空/跳过分支。
        if (LocalVehiclePlayer.instance.getPlayer() == null) {
            return null;
        }
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (weaponUnit == null) return null;
        return weaponUnit.getRootParentWeaponUnit();
    }

    public boolean isActive() {
        return active;
    }

    public List<Contact> getContacts() {
        return contacts;
    }

    public int getLockedVehicleId() {
        // 远端被遮挡时只显示候选框，不画已锁定双框。保留候选供下一次射击实时复核。
        if (lockedVehicleId >= 0) {
            WeaponUnit root = getRoot();
            if (root != null && RVP_ClientRadarOcclusion.isOccluded(root.getVehicle().level(),
                    root.getVehicle().getId(), S2CRadarOcclusion.armReceiverKey(lockedRadarIndex), lockedVehicleId)) {
                return -1;
            }
        }
        return lockedVehicleId;
    }

    public int getLockedRadarIndex() {
        return lockedRadarIndex;
    }
}
