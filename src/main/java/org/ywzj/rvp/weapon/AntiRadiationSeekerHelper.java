package org.ywzj.rvp.weapon;

import org.ywzj.rvp.radar.RVP_RadarOcclusion;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.ext.RadarUnitDataExt;
import org.ywzj.rvp.mixin.PartUnitAccessorMixin;
import org.ywzj.rvp.vehicle.BoneApsConfig;
import org.ywzj.rvp.vehicle.BoneModuleType;
import org.ywzj.rvp.vehicle.RVP_ApsRadiationHelper;
import org.ywzj.rvp.vehicle.RVP_ApsRuntimeManager;
import org.ywzj.rvp.vehicle.RVP_BoneModuleStateTable;
import org.ywzj.rvp.weapon.damage.RVP_VehicleHitboxFactorManager;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.weapon.MissileEntity;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class AntiRadiationSeekerHelper {

    /** 主动 ECM 伪脉冲使用的导引头索引（真实雷达索引 >=0；APS 伪辐射源使用 -2）。 */
    public static final int ECM_EMITTER_INDEX = -1;

    /**
     * 预选辐射源索引匹配：ECM 伪脉冲（-1）沿用通配语义；APS（-2）与真实雷达索引必须精确匹配，
     * 避免同一目标上 APS 与雷达互相冒充预选对象。
     */
    public static boolean matchesPreselectedRadar(int emitterRadarIndex, int preselectedRadarIndex) {
        return preselectedRadarIndex == ECM_EMITTER_INDEX || emitterRadarIndex == preselectedRadarIndex;
    }

    /** 预选/HUD 可选择的辐射源索引：真实雷达索引（>=0）或 APS 伪辐射源（-2）。 */
    public static boolean isSelectableEmitterIndex(int radarIndex) {
        return radarIndex >= 0 || RVP_ApsRadiationHelper.isEmitterIndex(radarIndex);
    }

    private AntiRadiationSeekerHelper() {}

    /** 只在本次视线通过后使用的辐射源快照，不写回武器站。 */
    public record VisibleEmitter(
            /** 目标载具编号。 */ int vehicleId,
            /** 目标雷达或伪辐射源索引。 */ int radarIndex,
            /** 服务端当前观察到的辐射源位置。 */ Vec3 position) {}

    /** 服务端共用的预选复核。一次遮挡只拒绝本次发射，移出掩体后原目标可以立即恢复。 */
    @Nullable
    public static VisibleEmitter visiblePreselection(WeaponUnit root, LivingEntity shooter) {
        int id = RVP_WeaponLockStateTable.getArmPreselectedVehicleId(root);
        if (id < 0) return null;
        AbstractVehicle carrier = root.getVehicle();
        // 重新核对身份与敌我关系，不能沿用预选时的结论。
        if (!(carrier.level().getEntity(id) instanceof AbstractVehicle target)
                || !target.isAlive() || target.isDestroyed()
                || shooter instanceof ServerPlayer && !RVP_WeaponLockStateTable.matchesArmRequest(
                        root, shooter.getUUID(), target.getUUID())
                || !RVP_ArmIff.allowsTarget(shooter, carrier, target)) {
            return null;
        }
        int index = RVP_WeaponLockStateTable.getArmPreselectedRadarIndex(root);
        // 弹体记忆仍取真实信号位置；抬高的点只传给地形射线。
        Vec3 probeEnd;
        Vec3 end;
        if (index >= 0) {
            // 只认指定且开机、完好的雷达，不回退到客户端坐标或另一台雷达。
            RadarUnit radar = findRadar(target, index);
            if (radar == null || !radar.isOn() || !RVP_BoneModuleStateTable.isModuleActive(
                    target.getUUID(), radar.getId(), BoneModuleType.RADAR)) return null;
            end = radar.worldRadarPosition();
            probeEnd = RVP_RadarOcclusion.radarProbe(radar);
        } else if (RVP_ApsRadiationHelper.isEmitterIndex(index)) {
            // APS 的目标点同样由服务端的完好探测器给出，沿用探测扇区和距离限制。
            Vec2 rot = root.worldRot();
            var source = resolveApsSource(target, carrier, root.worldPivotPosition(), VectorUtil.rotToVec(rot.x, rot.y),
                    180f, Float.MAX_VALUE);
            if (source == null) return null;
            end = source.position();
            probeEnd = RVP_RadarOcclusion.boneProbe(target, source.boneName(), end);
        } else {
            // ECM 伪脉冲仅供服务端 AI 自行选取。
            if (shooter instanceof ServerPlayer || index != ECM_EMITTER_INDEX) return null;
            end = RVP_WeaponLockStateTable.getArmPreselectedPos(root);
            probeEnd = RVP_RadarOcclusion.vehicleProbe(target);
        }
        // 与弹上接收器共用透明方块过滤。同步给 HUD 的结果不参与发射授权。
        if (end == null || RVP_RadarOcclusion.isBlockedBetweenCenters(carrier.level(),
                RVP_RadarOcclusion.vehicleProbe(carrier), probeEnd, target)) return null;
        return new VisibleEmitter(id, index, end);
    }

    @Nullable
    private static RadarUnit findRadar(AbstractVehicle target, int index) {
        // 对照本体部件索引定位指定雷达。
        for (PartUnit<?> part : target.getPartUnits()) {
            if (part instanceof RadarUnit radar && radar.getIndex() == index) return radar;
        }
        return null;
    }

    /** 客户端丢失复核：无可用雷达部件时使用最近一次脉冲的遮挡点。 */
    public static boolean isPreselectionBlocked(WeaponUnit root, AbstractVehicle target, int index, @Nullable Vec3 lastPos) {
        RadarUnit radar = index >= 0 ? findRadar(target, index) : null;
        Vec3 end = radar == null ? lastPos : RVP_RadarOcclusion.radarProbe(radar);
        if (end == null) end = RVP_RadarOcclusion.vehicleProbe(target);
        AbstractVehicle carrier = root.getVehicle();
        return RVP_RadarOcclusion.isBlockedBetweenCenters(carrier.level(),
                RVP_RadarOcclusion.vehicleProbe(carrier), end, target);
    }

    @Nullable
    public static AntiRadiationTarget findBestRadiationSource(MissileEntity missile, float seekerFov, float seekRange, int tickCount, Map<Long, Integer> pulseTickMap, int pulseMemoryTick, float lockedBonus) {
        List<AntiRadiationEmitter> emitters = scanVisibleEmitters(missile.level(), missile.position(), missile.getLookAngle(), seekerFov, seekRange, missile.vehicle, tickCount, pulseTickMap, pulseMemoryTick, missile.vehicle);
        AntiRadiationEmitter best = null;
        double bestScore = Double.MAX_VALUE;
        for (AntiRadiationEmitter emitter : emitters) {
            double score = score(missile.position(), missile.getLookAngle(), seekerFov, seekRange, emitter.position(), emitter.locked(), lockedBonus);
            if (score < bestScore) {
                bestScore = score;
                best = emitter;
            }
        }
        if (best == null) {
            return null;
        }
        return new AntiRadiationTarget(best.vehicleId(), best.radarIndex(), best.vehicle(), best.position(), getDefaultMemoryTick(best.radarUnit()));
    }

    public static List<AntiRadiationEmitter> scanVisibleEmitters(net.minecraft.world.level.Level level, Vec3 seekerPos, Vec3 seekerLook, float seekerFov, float seekRange, @Nullable AbstractVehicle excludeVehicle, int tickCount, Map<Long, Integer> pulseTickMap, int pulseMemoryTick, @Nullable AbstractVehicle armCarrier) {
        // 弹上没有载具 OBB，遮挡从弹体实时位置开始。
        return scanVisibleEmitters(level, seekerPos, seekerLook, seekerFov, seekRange, excludeVehicle,
                tickCount, pulseTickMap, pulseMemoryTick, armCarrier, seekerPos);
    }

    /** 遮挡起点独立于导引头测角、测距和弹体瞄准使用的原点。 */
    public static List<AntiRadiationEmitter> scanVisibleEmitters(
            net.minecraft.world.level.Level level, Vec3 seekerPos, Vec3 seekerLook,
            float seekerFov, float seekRange, @Nullable AbstractVehicle excludeVehicle, int tickCount,
            Map<Long, Integer> pulseTickMap, int pulseMemoryTick, @Nullable AbstractVehicle armCarrier,
            Vec3 probeOrigin) {
        List<RVP_RadarPulseDescriptor> pulses = collectPulseDescriptors(level, seekerPos, seekerLook, seekerFov,
                seekRange, excludeVehicle, tickCount, pulseTickMap, pulseMemoryTick, armCarrier, probeOrigin);
        List<AntiRadiationEmitter> out = new ArrayList<>();
        for (RVP_RadarPulseDescriptor pulse : pulses) {
            if (!(level.getEntity(pulse.emitterVehicleId()) instanceof AbstractVehicle vehicle)) {
                continue;
            }
            // 主动ECM/APS 伪辐射源哨兵：索引为负时跳过 radarUnit 解析，构造 radarUnit=null 的 emitter
            if (pulse.emitterRadarIndex() < 0) {
                out.add(new AntiRadiationEmitter(vehicle.getId(), pulse.emitterRadarIndex(), vehicle, null,
                        pulse.emitterPosition(), pulse.lockedEmission(), pulse));
                continue;
            }
            RadarUnit radarUnit = null;
            for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
                if (partUnit instanceof RadarUnit candidate && candidate.getIndex() == pulse.emitterRadarIndex()) {
                    radarUnit = candidate;
                    break;
                }
            }
            if (radarUnit != null) {
                out.add(new AntiRadiationEmitter(vehicle.getId(), radarUnit.getIndex(), vehicle, radarUnit,
                        pulse.emitterPosition(), pulse.lockedEmission(), pulse));
            }
        }
        return out;
    }

        /**
     * 主动ECM伪脉冲可见窗口：仅在 ARM 专用管线内注入，天然只被 ARM 识别（RWR/雷达不经过此函数）。
     * 哨兵 radarIndex=-1，跳过 radarUnit 解析。
     */
    private static void injectActiveEcmPseudoPulses(List<RVP_RadarPulseDescriptor> out, net.minecraft.world.level.Level level, Vec3 seekerPos, Vec3 seekerLook, float seekerFov, float seekRange, @Nullable AbstractVehicle excludeVehicle, int tickCount, Vec3 probeOrigin) {
        if (!(level instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            return;
        }
        // 收集本维度内处于主动干扰状态的 ECM 载具
        for (AbstractVehicle ecmVehicle : org.ywzj.rvp.ecm.RVP_EcmActiveManager.getActiveEcmVehicles(serverLevel)) {
            if (ecmVehicle == excludeVehicle || !ecmVehicle.isAlive()) {
                continue;
            }
            Vec3 jamPos = ecmVehicle.position();
            double dist = jamPos.distanceTo(seekerPos);
            if (dist > seekRange) {
                continue;
            }
            Vec3 toJam = jamPos.subtract(seekerPos);
            double angle = Math.toDegrees(VectorUtil.angleBetween(seekerLook, toJam));
            if (angle > seekerFov) {
                continue;
            }
            // 主动干扰机的伪脉冲同样不能穿过地形。
            if (RVP_RadarOcclusion.isBlockedBetweenCenters(level, probeOrigin,
                    RVP_RadarOcclusion.vehicleProbe(ecmVehicle), ecmVehicle)) continue;
            double rcs = Math.max(ecmVehicle.physicsEngine.physicsInfo.radarCrossSection, 0.1f);
            double amplitude = 4.0 * rcs / (Math.max(dist, 1.0) * Math.max(dist, 1.0));
            out.add(new RVP_RadarPulseDescriptor(
                    tickCount, 4.0, angle, 9000.0 + Math.floorMod(ecmVehicle.getId(), 1000),
                    amplitude, ecmVehicle.getId(), ECM_EMITTER_INDEX, jamPos, true));
        }
    }

    public static List<RVP_RadarPulseDescriptor> collectPulseDescriptors(net.minecraft.world.level.Level level, Vec3 seekerPos, Vec3 seekerLook, float seekerFov, float seekRange, @Nullable AbstractVehicle excludeVehicle, int tickCount, Map<Long, Integer> pulseTickMap, int pulseMemoryTick, @Nullable AbstractVehicle armCarrier) {
        // 弹上没有载具 OBB，遮挡从弹体实时位置开始。
        return collectPulseDescriptors(level, seekerPos, seekerLook, seekerFov, seekRange, excludeVehicle,
                tickCount, pulseTickMap, pulseMemoryTick, armCarrier, seekerPos);
    }

    /** 遮挡起点独立于导引头测角、测距和弹体瞄准使用的原点。 */
    private static List<RVP_RadarPulseDescriptor> collectPulseDescriptors(
            net.minecraft.world.level.Level level, Vec3 seekerPos, Vec3 seekerLook,
            float seekerFov, float seekRange, @Nullable AbstractVehicle excludeVehicle, int tickCount,
            Map<Long, Integer> pulseTickMap, int pulseMemoryTick, @Nullable AbstractVehicle armCarrier,
            Vec3 probeOrigin) {
        // O(实体) 遍历已加载载具，替代 getEntitiesOfClass(±seekRange 立方体) 的 O(箱子截面) 扫描
        // （ARM 射程可达上千格，大箱子每次遍历百万级截面，严重掉 TPS）。ARM 导引头只在服务端跑。
        if (!(level instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            return new ArrayList<>();
        }
        List<RVP_RadarPulseDescriptor> out = new ArrayList<>();
        for (net.minecraft.world.entity.Entity entity : serverLevel.getEntities().getAll()) {
            if (!(entity instanceof AbstractVehicle vehicle) || entity == excludeVehicle) {
                continue;
            }
            for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
                if (!(partUnit instanceof RadarUnit radarUnit)) {
                    continue;
                }
                if (!radarUnit.isOn()) {
                    continue;
                }
                // 雷达骨模块损坏视为雷达失效，不再作为辐射源；APS 等其它源才可补位显示。
                if (!RVP_BoneModuleStateTable.isModuleActive(
                        vehicle.getUUID(), radarUnit.getId(), BoneModuleType.RADAR)) {
                    continue;
                }
                Vec3 radarPos = radarUnit.worldRadarPosition();
                double distance = radarPos.distanceTo(seekerPos);
                if (distance > seekRange) {
                    continue;
                }
                Vec3 toRadar = radarPos.subtract(seekerPos);
                double angle = Math.toDegrees(VectorUtil.angleBetween(seekerLook, toRadar));
                if (angle > seekerFov) {
                    continue;
                }

                boolean locked = radarUnit.getLockedEntity() != null;
                long key = AntiRadiationSeekerHelper.emitterKey(vehicle.getId(), radarUnit.getIndex());
                // 先判定波束和短时脉冲记忆。遮挡时连锁定波束也不能刷新辐射源位置。
                boolean sweep = !locked && isScanRadiatingToSeeker(radarUnit, seekerPos);
                if (!locked && !sweep) {
                    Integer last = pulseTickMap.get(key);
                    if (pulseMemoryTick <= 0 || last == null || tickCount - last > pulseMemoryTick) continue;
                }
                // 跳过透明方块，保留弹上独立的最后已知位置记忆。
                if (RVP_RadarOcclusion.isBlockedBetweenCenters(level, probeOrigin,
                        RVP_RadarOcclusion.radarProbe(radarUnit), vehicle)) {
                    pulseTickMap.remove(key);
                    continue;
                }
                if (sweep) pulseTickMap.put(key, tickCount);
                out.add(createPdw(seekerPos, seekerLook, tickCount, vehicle, radarUnit, radarPos, locked));
            }
        }
        // 主动ECM伪脉冲（ARM-only）：活动中的干扰机作为辐射源（哨兵 radarIndex=-1）
        injectActiveEcmPseudoPulses(out, level, seekerPos, seekerLook, seekerFov, seekRange, excludeVehicle, tickCount, probeOrigin);
        // APS 弱辐射仅在视场内没有常规雷达辐射源时参与：常规雷达出现时反辐射弹优先攻击常规雷达源。
        boolean hasRegularRadarSource = false;
        for (RVP_RadarPulseDescriptor pulse : out) {
            if (pulse.emitterRadarIndex() >= 0) {
                hasRegularRadarSource = true;
                break;
            }
        }
        if (!hasRegularRadarSource) {
            injectApsPseudoPulses(out, serverLevel, seekerPos, seekerLook, seekerFov, seekRange,
                    excludeVehicle, armCarrier, tickCount, probeOrigin);
        }
        return out;
    }

    @Nullable
    private static RVP_ApsRadiationHelper.ApsRadiationSource resolveApsSource(
            AbstractVehicle vehicle, AbstractVehicle armCarrier, Vec3 seekerPos,
            Vec3 seekerLook, float seekerFov, float seekRange) {
        // 调用 APS 运行时开关：关闭的 APS 不辐射，反辐射导弹无法锁定。
        if (!RVP_ApsRuntimeManager.isEnabled(vehicle)) {
            return null;
        }
        // 同目标有开机且完好的雷达时只保留雷达辐射源，不显示/生成 APS 源。
        if (RVP_ApsRadiationHelper.hasWorkingRadarOn(vehicle,
                bone -> RVP_BoneModuleStateTable.isModuleActive(vehicle.getUUID(), bone, BoneModuleType.RADAR))) {
            return null;
        }
        java.util.Map<String, BoneApsConfig> devices =
                RVP_VehicleHitboxFactorManager.INSTANCE.resolveApsDevices(vehicle);
        if (devices == null || devices.isEmpty()) {
            return null;
        }
        // 调用共享 APS 辐射几何：任一完好扇区覆盖运载机 + 辐射源在导引头视场与 20×探测半径内。
        return RVP_ApsRadiationHelper.resolveVisibleEmitter(
                vehicle, devices,
                bone -> RVP_BoneModuleStateTable.isModuleActive(vehicle.getUUID(), bone, BoneModuleType.APS),
                armCarrier, seekerPos, seekerLook, seekerFov, seekRange);
    }

    /**
     * APS 伪辐射源（ARM-only）：APS 开启且存在完好探测器时持续辐射。
     * 目标车有开机完好雷达时不生成 APS 源（辐射源只显示雷达名称）；损坏/关闭雷达后才显示 APS。
     * 导引头距离门 = 20 × APS 探测半径，并要求运载机处于覆盖它的完好 APS 探测锥与距离内。
     */
    private static void injectApsPseudoPulses(List<RVP_RadarPulseDescriptor> out,
                                              net.minecraft.server.level.ServerLevel serverLevel,
                                              Vec3 seekerPos, Vec3 seekerLook,
                                              float seekerFov, float seekRange,
                                              @Nullable AbstractVehicle excludeVehicle,
                                              @Nullable AbstractVehicle armCarrier,
                                              int tickCount, Vec3 probeOrigin) {
        if (armCarrier == null) {
            return;
        }
        for (net.minecraft.world.entity.Entity entity : serverLevel.getEntities().getAll()) {
            if (!(entity instanceof AbstractVehicle vehicle) || vehicle == excludeVehicle) {
                continue;
            }
            if (!vehicle.isAlive() || vehicle.isRemoved() || vehicle.isDestroyed()) {
                continue;
            }
            // 预选复核和弹上扫描共用 APS 状态与几何判定。
            var source = resolveApsSource(vehicle, armCarrier, seekerPos, seekerLook, seekerFov, seekRange);
            if (source == null) {
                continue;
            }
            Vec3 apsPos = source.position();
            // 弱辐射按实际探测器所在位置做遮挡检查。
            if (RVP_RadarOcclusion.isBlockedBetweenCenters(serverLevel, probeOrigin,
                    RVP_RadarOcclusion.boneProbe(vehicle, source.boneName(), apsPos), vehicle)) continue;
            double distance = Math.max(apsPos.distanceTo(seekerPos), 1.0);
            double angle = Math.toDegrees(VectorUtil.angleBetween(seekerLook, apsPos.subtract(seekerPos)));
            double rcs = Math.max(vehicle.physicsEngine.physicsInfo.radarCrossSection, 0.1f);
            // 弱辐射：脉冲幅度显著低于常规雷达（雷达为 1.0/2.0 倍系数），且不作为锁定级强辐射。
            double amplitude = 0.05 * rcs / (distance * distance);
            long key = emitterKey(vehicle.getId(), RVP_ApsRadiationHelper.EMITTER_INDEX);
            out.add(new RVP_RadarPulseDescriptor(tickCount, 0.4, angle,
                    13000.0 + Math.floorMod(key, 3000), amplitude,
                    vehicle.getId(), RVP_ApsRadiationHelper.EMITTER_INDEX, apsPos, false));
        }
    }

    private static RVP_RadarPulseDescriptor createPdw(Vec3 seekerPos, Vec3 seekerLook, int tickCount,
                                                      AbstractVehicle vehicle, RadarUnit radarUnit,
                                                      Vec3 radarPos, boolean locked) {
        double distance = Math.max(radarPos.distanceTo(seekerPos), 1.0);
        double angle = Math.toDegrees(VectorUtil.angleBetween(seekerLook, radarPos.subtract(seekerPos)));
        long key = emitterKey(vehicle.getId(), radarUnit.getIndex());
        double carrierFrequencyMhz = 8000.0 + Math.floorMod(key, 4000);
        double pulseWidthMicroseconds = locked ? 4.0 : 1.2;
        double rcs = Math.max(vehicle.physicsEngine.physicsInfo.radarCrossSection, 0.1f);
        double amplitude = (locked ? 2.0 : 1.0) * rcs / (distance * distance);
        return new RVP_RadarPulseDescriptor(tickCount, pulseWidthMicroseconds, angle,
                carrierFrequencyMhz, amplitude, vehicle.getId(), radarUnit.getIndex(), radarPos, locked);
    }

    public static boolean isScanRadiatingToSeeker(RadarUnit radarUnit, Vec3 seekerPos) {
        int periodTick = 20;
        RadarUnitData data = (RadarUnitData) ((PartUnitAccessorMixin) (Object) radarUnit).ywzj_rvp$getData();
        if (data instanceof RadarUnitDataExt ext) {
            int scanPeriodTick = ext.ywzj_rvp$getScanPeriodTick();
            if (scanPeriodTick > 0) {
                periodTick = scanPeriodTick;
            }
        }

        if (periodTick <= 0) {
            periodTick = 20;
        }

        int phase = Math.abs((radarUnit.getVehicle().getId() * 31) ^ (radarUnit.getIndex() * 131)) % periodTick;
        int t = radarUnit.getVehicle().tickCount;
        if ((t + phase) % periodTick != 0) {
            return false;
        }

        Vec2 aimRot = radarUnit.aimRot(seekerPos);
        if (aimRot.y < radarUnit.getYRotMin() || aimRot.y > radarUnit.getYRotMax()) {
            return false;
        }
        if (Math.abs(aimRot.x - radarUnit.getXRot()) > radarUnit.getScanSectorAngle() / 2.0f) {
            return false;
        }
        return true;
    }

    public static double score(Vec3 seekerPos, Vec3 seekerLook, float seekerFov, float seekRange, Vec3 emitterPos, boolean locked, float lockedBonus) {
        double distance = emitterPos.distanceTo(seekerPos);
        Vec3 toEmitter = emitterPos.subtract(seekerPos);
        double angle = Math.toDegrees(VectorUtil.angleBetween(seekerLook, toEmitter));
        double base = angle / Math.max(seekerFov, 1.0f) + distance / Math.max(seekRange, 1.0f);
        if (locked) {
            base -= lockedBonus;
        }
        return base;
    }

    public static double score(Vec3 seekerPos, Vec3 seekerLook, float seekerFov, float seekRange,
                               RVP_RadarPulseDescriptor pdw, float lockedBonus) {
        double distance = pdw.emitterPosition().distanceTo(seekerPos);
        double base = pdw.angleOfArrivalDegrees() / Math.max(seekerFov, 1.0f)
                + distance / Math.max(seekRange, 1.0f)
                - Math.min(pdw.amplitude() * 128.0, 1.0);
        if (pdw.lockedEmission()) {
            base -= lockedBonus;
        }
        return base;
    }

    public static long emitterKey(int vehicleId, int radarIndex) {
        return (((long) vehicleId) << 32) | (radarIndex & 0xffffffffL);
    }

    public static int getDefaultMemoryTick(@Nullable RadarUnit radarUnit) {
        if (radarUnit == null) {
            return 20;
        }
        RadarUnitData data = (RadarUnitData) ((PartUnitAccessorMixin) (Object) radarUnit).ywzj_rvp$getData();
        if (data instanceof RadarUnitDataExt ext) {
            int contactHoldTick = ext.ywzj_rvp$getContactHoldTick();
            if (contactHoldTick > 0) {
                return Math.max(contactHoldTick / 2, 1);
            }
        }

        float yRotSpeed = radarUnit.getYRotSpeed();
        if (yRotSpeed <= 0) {
            return 10;
        }

        float range = Math.min(360f, radarUnit.getYRotMax() - radarUnit.getYRotMin());
        int scanCycleTick = Math.max((int) ((range / yRotSpeed) * 2f), 1);
        return Math.max(scanCycleTick, 1);
    }

    public record AntiRadiationEmitter(int vehicleId, int radarIndex, AbstractVehicle vehicle, @Nullable RadarUnit radarUnit, Vec3 position, boolean locked, RVP_RadarPulseDescriptor pdw) {
    }

    public record AntiRadiationTarget(int vehicleId, int radarIndex, AbstractVehicle vehicle, Vec3 position, int defaultMemoryTick) {
    }
}
