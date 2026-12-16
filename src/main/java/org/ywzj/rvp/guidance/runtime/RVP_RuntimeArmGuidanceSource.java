package org.ywzj.rvp.guidance.runtime;

import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_GuidanceIntent;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeContext;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeGeometry;
import org.ywzj.rvp.guidance.RVP_RuntimeGuidanceSource;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.rvp.weapon.AntiRadiationSeekerHelper;
import org.ywzj.rvp.weapon.RVP_ArmIff;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.ArrayList;
import java.util.List;

public final class RVP_RuntimeArmGuidanceSource implements RVP_RuntimeGuidanceSource {

    @Override
    public RVP_EnumGuidanceType type() {
        return RVP_EnumGuidanceType.ARM;
    }

    @Override
    public RVP_GuidanceIntent evaluate(RVP_GuidanceRuntimeContext context) {
        RVP_BaseBullet projectile = context.projectile();
        if (projectile.getFlightTickCount() == 0) {
            copyPreselectedEmitter(projectile);
        }
        // 敌我识别：预选目标若已确认非敌对（友方改判/被夺车等），清除预选与旧制导记忆，不再追踪。
        validatePreselectedTarget(projectile);
        if (projectile.getFlightTickCount() == 0 && projectile.getPreselectedVehicleId() >= 0) {
            // [RVP] 目的：预选独占窗口初始化——发射带预选时，窗口内仅预选辐射源（与 ECM 干扰机）
            // 可参与制导选择，防止"锁 A 打 B"（正在锁人的其它雷达恒可见，抢占间歇可见的预选目标）。
            // 时长与信号记忆同源：JSON arm_memory_tick 优先，兜底 20 tick（与无雷达实例兜底一致）。
            int exclusiveTicks = context.active().armMemoryTick() > 0
                    ? context.active().armMemoryTick()
                    : 20;
            projectile.setArmPreselectExclusiveLeftTick(exclusiveTicks);
        }
        // [RVP] 目的：独占窗口每 tick 递减（纯服务端），耗尽后恢复现有自主捕获逻辑
        boolean exclusive = projectile.getArmPreselectExclusiveLeftTick() > 0;
        if (exclusive) {
            projectile.setArmPreselectExclusiveLeftTick(projectile.getArmPreselectExclusiveLeftTick() - 1);
        }

        AntiRadiationSeekerHelper.AntiRadiationEmitter best = null;
        // 先取本段常规间隔，预选目标沿用下方的逐刻搜索。
        int interval = context.active().resolveScanIntervalTick();
        // [RVP] 目的：独占窗口内（或预选未截获时）保持每 tick 急扫描，避免错过预选雷达
        // 间歇性波束扫过的短窗口
        if (exclusive || (!projectile.hasAntiRadiationSignalAcquired() && projectile.getPreselectedVehicleId() >= 0)) {
            interval = 1;
        }
        if (projectile.getFlightTickCount() >= projectile.getAntiRadiationNextScanTick()) {
            projectile.setAntiRadiationNextScanTick(projectile.getFlightTickCount() + interval);
            // [RVP] 目的（2026-09-14 定版）：捕获门控 = 离轴圈（max_off_axis_lock_angle，
            // 弹轴为中心）——仅弹轴周围离轴圈内的辐射源可被捕获，离轴圈外（含侧后方）一律不抓；
            // 与武器站轴无关（飞行中转武器站不影响导弹捕获）。
            float fov = context.active().phase() == org.ywzj.rvp.guidance.RVP_GuidancePhase.TERMINAL
                    ? context.active().maxLockHalfAngle()
                    : Math.max(projectile.getRvpData() == null ? 0f
                    : projectile.getRvpData().resolveLaunchOffAxisLockAngle(), 0.5f);
            float range = (float) RVP_GuidanceRuntimeGeometry.resolveScanRadius(
                    RVP_GuidanceRuntimeGeometry.resolveAcquireDistanceRange(projectile, context.active()));
            List<AntiRadiationSeekerHelper.AntiRadiationEmitter> scanned =
                    AntiRadiationSeekerHelper.scanVisibleEmitters(
                            projectile.level(),
                            projectile.position(),
                            projectile.getLookAngle(),
                            fov,
                            range,
                            projectile.getShooterVehicle(),
                            projectile.getFlightTickCount(),
                            projectile.getRadiationPulseTickMap(),
                            context.active().radiationPulseMemoryTick(),
                            // 调用本体/本项目反辐射运载机：APS 弱辐射要求运载机位于 APS 探测锥与距离内
                            projectile.getShooterVehicle()
                    );
            // 统一 ARM 敌我识别：对局内仅 HOSTILE 可攻击，局外排除己方/友方；被滤除的源不进入预选或自主捕获。
            List<AntiRadiationSeekerHelper.AntiRadiationEmitter> emitters = new ArrayList<>(scanned.size());
            for (AntiRadiationSeekerHelper.AntiRadiationEmitter emitter : scanned) {
                if (RVP_ArmIff.allowsTarget(projectile, emitter.vehicle())) {
                    emitters.add(emitter);
                }
            }
            best = selectEmitter(projectile, emitters, fov, range, context.active().armLockedEmitterBonus(), exclusive);
        }

        if (best != null) {
            projectile.setAntiRadiationLostPermanent(false);
            projectile.setAntiRadiationSignalAcquired(true);
            int memory = context.active().armMemoryTick() > 0
                    ? context.active().armMemoryTick()
                    : AntiRadiationSeekerHelper.getDefaultMemoryTick(best.radarUnit());
            projectile.setAntiRadiationMemoryLeftTick(memory);
            Vec3 aimPoint = resolveEmitterAimPoint(projectile, best);
            projectile.setTargetPos(aimPoint);
            projectile.rememberGuidancePos(aimPoint);
            // [RVP] 目的：咬住预选雷达时刷新"预选最后已知位置"，供独占窗口内预选不可见时追踪；
            // ECM 伪脉冲（radarIndex=-1）与其它源不更新，防污染
            // 调用本项目预选匹配：ECM(-1) 通配，APS(-2) 与真实雷达索引精确匹配
            if (best.vehicleId() == projectile.getPreselectedVehicleId()
                    && AntiRadiationSeekerHelper.matchesPreselectedRadar(
                            best.radarIndex(), projectile.getPreselectedRadarIndex())) {
                projectile.setArmPreselectLastPos(aimPoint);
            }
            return RVP_GuidanceIntent.point(aimPoint, false, 1.0, RVP_EnumGuidanceType.ARM);
        }

        // 等待末段接管时，预选快照/信号记忆不能冒充本刻辐射源捕获，失败交回主制导。
        if (projectile.isTerminalSeekerHandoffPending()) return RVP_GuidanceIntent.failed(RVP_EnumGuidanceType.ARM);

        // [RVP] 预选追踪分支（改造）：独占窗口内预选不可见 → 朝预选最后已知位置飞，
        // 不改选其它辐射源（窗口内本就不选）；非窗口期保留现有行为
        // （从未截获信号 + 有预选 → 朝预选快照位置飞）
        if (projectile.getPreselectedVehicleId() >= 0) {
            Vec3 preselectPos = projectile.getArmPreselectLastPos();
            if (exclusive && preselectPos != null) {
                projectile.setTargetPos(preselectPos);
                return RVP_GuidanceIntent.point(preselectPos, false, 1.0, RVP_EnumGuidanceType.ARM);
            }
            if (!projectile.hasAntiRadiationSignalAcquired() && projectile.getLastGuidancePos() != null) {
                Vec3 snapshot = projectile.getLastGuidancePos();
                projectile.setTargetPos(snapshot);
                return RVP_GuidanceIntent.point(snapshot, false, 1.0, RVP_EnumGuidanceType.ARM);
            }
        }

        if (projectile.getAntiRadiationMemoryLeftTick() > 0 && projectile.getLastGuidancePos() != null) {
            projectile.setAntiRadiationMemoryLeftTick(projectile.getAntiRadiationMemoryLeftTick() - 1);
            Vec3 memory = projectile.getLastGuidancePos();
            // 主动ECM记忆抖动（R8）：被干扰期间每次记忆落点随机 ±7m 偏移（不污染 lastGuidancePos）
            if (projectile.ecmActiveJamRemainTick > 0) {
                double jitter = 7.0;
                // 若能取到干扰源配置则用其 armMemoryJitterMeters，否则用默认 7
                // 尝试从最近的活动 ECM 获取（简化：固定 7，P6 可细化为按干扰源配置）
                double angle = projectile.level().random.nextDouble() * Math.PI * 2.0D;
                double r = Math.sqrt(projectile.level().random.nextDouble()) * jitter;
                Vec3 offset = new Vec3(Math.cos(angle) * r, 0.0D, Math.sin(angle) * r);
                memory = memory.add(offset);
            }
            projectile.setTargetPos(memory);
            return RVP_GuidanceIntent.point(memory, false, 1.0, RVP_EnumGuidanceType.ARM);
        }
        projectile.clearTarget();
        return RVP_GuidanceIntent.failed(RVP_EnumGuidanceType.ARM);
    }

    /**
     * [RVP] §46（2026-10-01 用户定版）：ARM 锁定点 = 目标雷达骨**体积最大的一块实时 OBB** 的
     * 中心——用户明确"锁其中一块、多块雷达 OBB 不取平均点"。选块按 OBB 尺寸体积（extents
     * 为半尺寸，旋转不改变形状），同一雷达骨的块集合由结构模型决定、顺序稳定 → "最大块"
     * 是确定性结果，每 tick 重选零抖动，无需弹上锁存。
     * <p>无近炸的 ARM（{@code proximity_radius <= 0}）改锁目标**最大机体 OBB** 中心
     * （{@link org.ywzj.rvp.util.RVP_AimPointResolver#resolveLargestObbCenter}）：这类弹
     * 只有直击一条命中路径，瞄雷达骨会因末段偏差从车体上方掠过；有近炸的 ARM 维持锁雷达骨。</p>
     * <p>回退：ECM/APS 伪脉冲（radarUnit=null，radarIndex=-1/-2）无真实雷达骨 / 目标车不可用 /
     * 雷达骨无 OBB 配置 → 维持辐射源位置（{@code emitter.position()}；APS 为命中的探测传感器原点）。</p>
     */
    /**
     * 预选目标敌我校验：预选载具已加载且被 RVP_ArmIff 判为不可攻击（友方/己方/对局未知）时，
     * 清除预选、最后已知位置、独占窗口与旧制导记忆；未加载时保持原有远程快照追踪行为。
     */
    private static void validatePreselectedTarget(RVP_BaseBullet projectile) {
        int vehicleId = projectile.getPreselectedVehicleId();
        if (vehicleId < 0) {
            return;
        }
        if (!(projectile.level().getEntity(vehicleId) instanceof AbstractVehicle target)) {
            return;
        }
        if (RVP_ArmIff.allowsTarget(projectile, target)) {
            return;
        }
        projectile.setPreselectedTarget(-1, -1);
        projectile.setArmPreselectLastPos(null);
        projectile.setArmPreselectExclusiveLeftTick(0);
        projectile.setAntiRadiationMemoryLeftTick(0);
        projectile.setAntiRadiationSignalAcquired(false);
        projectile.clearGuidanceMemory();
    }

    private static Vec3 resolveEmitterAimPoint(RVP_BaseBullet projectile,
                                               AntiRadiationSeekerHelper.AntiRadiationEmitter emitter) {
        if (emitter.vehicle() != null && !emitter.vehicle().isRemoved()) {
            // [RVP] 无近炸 ARM 只有直击一条路：锁最大机体 OBB（全武器统一的 §46 瞄准点），
            // 不再瞄雷达骨——雷达骨偏上时末段会从车体上方掠过且没有近炸兜底。
            // 有近炸 ARM 维持锁雷达骨最大 OBB，由近炸兜住末段偏差并优先毁伤雷达。
            boolean hasProximityFuse = projectile.getRvpData() != null
                    && projectile.getRvpData().getProximityFuseDist() > 0f;
            if (!hasProximityFuse) {
                return org.ywzj.rvp.util.RVP_AimPointResolver
                        .resolveLargestObbCenter(emitter.vehicle(), emitter.position());
            }
        }
        if (emitter.radarUnit() != null && emitter.vehicle() != null
                && !emitter.vehicle().isRemoved()) {
            List<org.ywzj.vehicle.vehicle.structure.OBB> obbs =
                    org.ywzj.rvp.weapon.damage.RVP_VehicleHitboxFactorManager.INSTANCE
                            .resolveBoneObbsForSampling(emitter.vehicle(), emitter.radarUnit().getId());
            if (obbs != null && !obbs.isEmpty()) {
                org.ywzj.vehicle.vehicle.structure.OBB best = null;
                double bestVolume = -1.0;
                for (org.ywzj.vehicle.vehicle.structure.OBB obb : obbs) {
                    if (obb == null) {
                        continue;
                    }
                    org.joml.Vector3f e = obb.extents();
                    double volume = (double) e.x * e.y * e.z;
                    if (volume > bestVolume) {
                        bestVolume = volume;
                        best = obb;
                    }
                }
                if (best != null) {
                    org.joml.Vector3f c = best.center();
                    return new Vec3(c.x, c.y, c.z);
                }
            }
        }
        return emitter.position();
    }

    private static AntiRadiationSeekerHelper.AntiRadiationEmitter selectEmitter(
            RVP_BaseBullet projectile,
            List<AntiRadiationSeekerHelper.AntiRadiationEmitter> emitters,
            float fov,
            float range,
            float lockedBonus,
            boolean exclusive
    ) {
        // R8：ECM 优先级覆盖（5 秒内成为最高优先级，高于任何预选）——独占窗口内同样保留
        // （预选独占仅排除普通外源辐射源，ECM 干扰机仍可抢，用户确认）
        // 收集处于 arm_priority 窗口内的 ECM 伪脉冲/真实辐射源
        AntiRadiationSeekerHelper.AntiRadiationEmitter priorityBest = null;
        double priorityBestScore = Double.MAX_VALUE;
        for (AntiRadiationSeekerHelper.AntiRadiationEmitter emitter : emitters) {
            // APS 弱辐射不参与 ECM 伪脉冲优先窗口，避免同车 APS 抢占主动干扰机诱饵。
            if (org.ywzj.rvp.vehicle.RVP_ApsRadiationHelper.isEmitterIndex(emitter.radarIndex())) {
                continue;
            }
            if (!org.ywzj.rvp.ecm.RVP_EcmActiveManager.isInArmPriority(emitter.vehicleId())) {
                continue;
            }
            // 敌我过滤已在 evaluate 扫描后统一通过 RVP_ArmIff 完成（含 ECM 伪脉冲与 APS/雷达源）。
            double score = AntiRadiationSeekerHelper.score(
                    projectile.position(),
                    projectile.getLookAngle(),
                    fov,
                    range,
                    emitter.pdw(),
                    lockedBonus
            );
            if (score < priorityBestScore) {
                priorityBestScore = score;
                priorityBest = emitter;
            }
        }
        if (priorityBest != null) {
            return priorityBest;
        }

        int preselectedVehicle = projectile.getPreselectedVehicleId();
        int preselectedRadar = projectile.getPreselectedRadarIndex();
        if (preselectedVehicle >= 0) {
            for (AntiRadiationSeekerHelper.AntiRadiationEmitter emitter : emitters) {
                // 调用本项目预选匹配：APS(-2) 必须精确匹配，避免同车雷达与 APS 互相冒充
                if (emitter.vehicleId() == preselectedVehicle
                        && AntiRadiationSeekerHelper.matchesPreselectedRadar(emitter.radarIndex(), preselectedRadar)) {
                    return emitter;
                }
            }
        }

        // APS 弱辐射预选时若视场内出现常规雷达辐射源，允许立刻改选常规雷达（不被独占窗口拦回最后位置）。
        boolean preselectAps = org.ywzj.rvp.vehicle.RVP_ApsRadiationHelper.isEmitterIndex(preselectedRadar);
        boolean hasRegularRadar = false;
        for (AntiRadiationSeekerHelper.AntiRadiationEmitter emitter : emitters) {
            if (emitter.radarIndex() >= 0) {
                hasRegularRadar = true;
                break;
            }
        }
        // [RVP] 独占窗口内：预选不在可见名单时不改选其它辐射源（返回 null，
        // 由 evaluate 的预选追踪分支接管，朝预选最后已知位置飞）；APS 预选遇常规雷达除外。
        if (exclusive && !(preselectAps && hasRegularRadar)) {
            return null;
        }

        AntiRadiationSeekerHelper.AntiRadiationEmitter best = null;
        double bestScore = Double.MAX_VALUE;
        for (AntiRadiationSeekerHelper.AntiRadiationEmitter emitter : emitters) {
            double score = AntiRadiationSeekerHelper.score(
                    projectile.position(),
                    projectile.getLookAngle(),
                    fov,
                    range,
                    emitter.pdw(),
                    lockedBonus
            );
            if (score < bestScore) {
                bestScore = score;
                best = emitter;
            }
        }
        return best;
    }

    private static void copyPreselectedEmitter(RVP_BaseBullet projectile) {
        WeaponUnit unit = projectile.getShooterWeaponUnit();
        if (unit == null) {
            return;
        }
        WeaponUnit root = unit.getRootParentWeaponUnit();
        if (root == null) {
            return;
        }
        int vehicleId = RVP_WeaponLockStateTable.getArmPreselectedVehicleId(root);
        int radarIndex = RVP_WeaponLockStateTable.getArmPreselectedRadarIndex(root);
        projectile.setPreselectedTarget(vehicleId, radarIndex);
        Vec3 position = RVP_WeaponLockStateTable.getArmPreselectedPos(root);
        if (vehicleId >= 0 && position != null) {
            projectile.setAntiRadiationSignalAcquired(false);
            projectile.setTargetPos(position);
            projectile.rememberGuidancePos(position);
        }
    }
}
