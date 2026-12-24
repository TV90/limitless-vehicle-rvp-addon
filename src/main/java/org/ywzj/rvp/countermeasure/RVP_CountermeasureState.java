package org.ywzj.rvp.countermeasure;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.debug.RVP_DebugFlags;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_GuidanceActiveConfig;
import org.ywzj.rvp.guidance.RVP_GuidanceRuntimeGeometry;
import org.ywzj.rvp.vehicle.RVP_ApsRuntimeManager;
import org.ywzj.vehicle.api.entity.SightObstruction;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.weapon.ActiveProtectionGrenadeEntity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;

/**
 * Read-only view of target countermeasures for seeker and guidance decisions.
 *
 * <p>Concrete vehicle skills can later feed this service from part units or
 * capabilities. Keeping the query centralized prevents guidance sources from
 * depending on specific aircraft/tank classes.</p>
 */
public final class RVP_CountermeasureState {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 干扰检测日志节流间隔（tick）：检测每 tick 跑，只在有干扰物计数或触发脱锁时按该间隔输出，避免刷屏。 */
    private static final int JAM_LOG_INTERVAL_TICKS = 20;

    /** 导引头的干扰物计数记忆：seekerId → (decoyId → 最近一次探测到的 tick)。 */
    private static final Map<Integer, Map<Integer, Integer>> SEEK_DECOY_MEMORY = new ConcurrentHashMap<>();
    /** 热焰弹与箔条最后一次被探测后可计入的时长，单位 tick。 */
    private static final int DECOY_MEMORY_TICKS = 20;

    /** 干扰物扫描距离上限（格）：封顶走廊长度，避免按 guidanceTargetDistanceRange（可达上千格）
     * 做超大 getEntities 箱子扫描导致 TPS 掉刻；干扰物/导弹交战集中在末段，256 格足够覆盖。 */
    private static final double DECOY_SCAN_MAX_DIST = 256.0;

    /** 以目标（机体）为中心的检测球基础半径（格）：与导引头锥形检测取并集——干扰物由目标抛撒、
     * 拖在机体附近，快速/机动目标抛撒的干扰物会偏离导引头窄锥（预测制导的弹头指向目标前方），
     * 但仍在机体周围，靠该球兜住，避免快速目标几乎无法干扰。 */
    private static final double TARGET_DECOY_RADIUS = 30.0;

    private RVP_CountermeasureState() {}

    /** 导引头关闭时只清理该弹的干扰物计数，下一次搜索重新累积。 */
    public static void clearSeekerDecoyMemory(Entity seeker) {
        if (!seeker.level().isClientSide()) {
            SEEK_DECOY_MEMORY.remove(seeker.getId());
        }
    }

    public static Result query(
            Entity seeker,
            Entity target,
            RVP_EnumGuidanceType guidanceType,
            RVP_GuidanceActiveConfig config
    ) {
        if (seeker != null && hasInterceptorNear(seeker, 8.0)) {
            return new Result(false, false, false, true);
        }
        if (target == null || config == null) {
            return Result.CLEAR;
        }
        if (usesOpticalLineOfSight(guidanceType)
                && (hasSightObstruction(seeker, target) || isTargetInsideSmoke(target))) {
            return new Result(true, true, false, false);
        }
        boolean flareSensitive = (guidanceType == RVP_EnumGuidanceType.IR
                || guidanceType == RVP_EnumGuidanceType.AIR) && !config.ignoreFlares();
        boolean chaffSensitive = (guidanceType == RVP_EnumGuidanceType.ARH
                || guidanceType == RVP_EnumGuidanceType.SARH) && !config.ignoreChaff();
        RVP_EnumCountermeasureType decoyType = flareSensitive ? RVP_EnumCountermeasureType.FLARE
                : chaffSensitive ? RVP_EnumCountermeasureType.CHAFF : null;
        // 按 RVP_InterferenceData：跟踪期间以弹体指向为轴、maxLockAngle*seekerFovShrinkFactor 为 FOV、
        // guidanceTargetDistanceRange 为距离检测对应干扰物；视场内干扰物数超过 seekerJamLimit 时脱锁
        if (decoyType != null && hasJamInSeekerCone(seeker, target, decoyType, config)) {
            return new Result(false, true, true, false);
        }
        return Result.CLEAR;
    }

    public static Result queryPoint(
            Entity seeker,
            Vec3 targetPos,
            RVP_EnumGuidanceType guidanceType,
            RVP_GuidanceActiveConfig config
    ) {
        if (seeker != null && hasInterceptorNear(seeker, 8.0)) {
            return new Result(false, false, false, true);
        }
        if (seeker == null || targetPos == null || config == null) {
            return Result.CLEAR;
        }
        if (usesOpticalLineOfSight(guidanceType)
                && (hasSightObstruction(seeker, targetPos) || isPointInsideSmoke(targetPos, seeker))) {
            return new Result(true, true, false, false);
        }
        return Result.CLEAR;
    }

    private static boolean usesOpticalLineOfSight(RVP_EnumGuidanceType type) {
        return type == RVP_EnumGuidanceType.IR
                || type == RVP_EnumGuidanceType.AIR
                || type == RVP_EnumGuidanceType.LH
                || type == RVP_EnumGuidanceType.SALH
                || type == RVP_EnumGuidanceType.SACLOS
                || type == RVP_EnumGuidanceType.HITL_TV
                || type == RVP_EnumGuidanceType.LBR;
    }

    /** 按制导类型返回其对应干扰物类型（IR/AIR → 热焰弹，SARH/ARH → 箔条）。 */
    public static RVP_EnumCountermeasureType decoyTypeFor(RVP_EnumGuidanceType guidanceType) {
        if (guidanceType == RVP_EnumGuidanceType.IR || guidanceType == RVP_EnumGuidanceType.AIR) {
            return RVP_EnumCountermeasureType.FLARE;
        }
        if (guidanceType == RVP_EnumGuidanceType.ARH || guidanceType == RVP_EnumGuidanceType.SARH) {
            return RVP_EnumCountermeasureType.CHAFF;
        }
        return null;
    }

    /**
     * 返回弹体导引头检测区域内指定类型最近的干扰物实体（供脱锁后转锁诱饵）。
     * 检测区域 = 导引头锥（锥轴=弹体→目标指向，半角 = maxLockAngle * seekerFovShrinkFactor / 2）
     * ∪ 目标中心检测球（半径同样乘缩圈倍率）；锥形距离上限 = guidanceTargetDistanceRange。
     */
    public static Optional<Entity> findDecoyInSeekerCone(
            Entity seeker, Entity target, RVP_EnumCountermeasureType decoyType, RVP_GuidanceActiveConfig config) {
        if (seeker == null || target == null || decoyType == null) {
            return Optional.empty();
        }
        double halfAngle = decoyConeHalfAngle(config);
        double maxDist = decoyScanMaxDist(config);
        double targetRadius = targetDecoyRadius(config);
        Vec3 seekerPos = seeker.position();
        Vec3 unitAxis = resolveConeAxis(seeker, target);
        if (unitAxis.lengthSqr() <= 1.0E-6) {
            return Optional.empty();
        }
        // 检测区域 = 导引头锥 ∪ 目标中心球：O(实体) 遍历已加载实体，替代走廊/目标箱子
        // getEntities 的 O(箱子截面) 扫描（干扰判定只在服务端跑）
        Vec3 targetCenter = target.getBoundingBox().getCenter();
        // 追"记忆力最久"的干扰物：取记忆里最近一次进入检测区域时间最早的干扰物（最先抛撒、
        // 漂移最久、离玩家最远），而非最近的干扰物——最近的那枚通常刚抛出、就在玩家脚下，
        // 导弹追它仍会砸向玩家
        Map<Integer, Integer> mem = SEEK_DECOY_MEMORY.getOrDefault(seeker.getId(), Map.of());
        Comparator<Entity> byMemoryAge = Comparator.comparingInt(
                entity -> mem.getOrDefault(entity.getId(), Integer.MAX_VALUE));
        List<Entity> candidates = new ArrayList<>();
        for (Entity entity : allServerEntities(seeker)) {
            if (entity instanceof RVP_Decoy decoy
                    && decoy.rvp$decoyType() == decoyType && entity.isAlive()
                    && !isFriendlyDecoy(seeker, entity)
                    && inDecoyRegion(seekerPos, unitAxis, halfAngle, maxDist, targetCenter, targetRadius, entity)) {
                candidates.add(entity);
            }
        }
        Optional<Entity> found = candidates.stream()
                .min(byMemoryAge.thenComparingDouble(entity -> entity.distanceToSqr(seeker)));
        // 转锁诱饵日志（开关：/rvpdebug flags jam，节流输出）
        if (RVP_DebugFlags.JAM.isEnabled() && seeker.tickCount % JAM_LOG_INTERVAL_TICKS == 0) {
            LOGGER.info("[RVP-Jam] 转锁诱饵 seeker={} 类型={} 结果={}",
                    seeker.getId(), decoyType,
                    found.map(e -> "找到 id=" + e.getId() + " 距离=" + Math.round(seeker.distanceTo(e) * 10) / 10.0)
                            .orElse("未找到"));
        }
        return found;
    }

    /**
     * 导引头视场（锥）内对应干扰物数量是否超过 seekerJamLimit。
     * 检测区域 = 导引头锥（锥轴=弹体→目标指向，半角 = maxLockAngle * seekerFovShrinkFactor / 2）
     * ∪ 目标中心检测球：快速/机动目标拖在机体附近的干扰物即使偏离窄锥也被球兜住；
     * 距离上限 = guidanceTargetDistanceRange（封顶 DECOY_SCAN_MAX_DIST）。
     */
    private static boolean hasJamInSeekerCone(
            Entity seeker, Entity target, RVP_EnumCountermeasureType decoyType, RVP_GuidanceActiveConfig config) {
        // 关闭期不采样干扰物，避免其他制导入口重新填入已经清空的计数。
        if (seeker == null || target == null || seeker.level().isClientSide()
                || (seeker instanceof RVP_BaseBullet projectile && projectile.isSeekerShutOff())) {
            return false;
        }
        if (seeker.isRemoved() || !seeker.isAlive()) {
            SEEK_DECOY_MEMORY.remove(seeker.getId());
            return false;
        }
        // 周期性清理：回收已消失/失效弹体的记忆条目，防止静态表长期增长
        if (SEEK_DECOY_MEMORY.size() > 128) {
            SEEK_DECOY_MEMORY.entrySet().removeIf(e -> {
                Entity s = seeker.level().getEntity(e.getKey());
                return s == null || !s.isAlive() || e.getValue().isEmpty();
            });
        }
        double halfAngle = decoyConeHalfAngle(config);
        double maxDist = decoyScanMaxDist(config);
        double targetRadius = targetDecoyRadius(config);
        Vec3 seekerPos = seeker.position();
        Vec3 axis = resolveConeAxis(seeker, target);
        if (axis.lengthSqr() <= 1.0E-6) {
            return false;
        }
        int now = seeker.tickCount;
        // 检测区域 = 导引头锥 ∪ 目标中心球：O(实体) 遍历已加载实体，替代走廊/目标箱子
        // getEntities 的 O(箱子截面) 扫描（干扰判定只在服务端跑）。每次查询更新计数，
        // 配合 20 tick 的记忆累计，避免快速穿过探测区的干扰物被漏判。
        Vec3 targetCenter = target.getBoundingBox().getCenter();
        // 记忆累计：目标机速过快时干扰物会快速离开视场锥，单帧锥内数量不足以触发干扰。
        // 记录每枚干扰物最近一次被探测的时间，离开检测区后在 20 tick 窗口内继续计数。
        Map<Integer, Integer> memory = SEEK_DECOY_MEMORY.computeIfAbsent(seeker.getId(), k -> new ConcurrentHashMap<>());
        int coneCount = 0;
        int nearCount = 0;
        for (Entity entity : allServerEntities(seeker)) {
            if (!(entity instanceof RVP_Decoy decoy)
                    || decoy.rvp$decoyType() != decoyType || !entity.isAlive()) {
                continue;
            }
            if (isFriendlyDecoy(seeker, entity)
                    || !inDecoyRegion(seekerPos, axis, halfAngle, maxDist, targetCenter, targetRadius, entity)) {
                continue;
            }
            memory.put(entity.getId(), now);
            if (inSeekerCone(seekerPos, axis, halfAngle, maxDist, entity)) {
                coneCount++;
            } else {
                nearCount++;
            }
        }
        // 记忆期内仍检查阵营，友方干扰物退出视场后也不能继续计数。
        memory.entrySet().removeIf(seen -> now - seen.getValue() >= DECOY_MEMORY_TICKS
                || isFriendlyDecoy(seeker, seeker.level().getEntity(seen.getKey())));
        int count = memory.size();
        boolean overLimit = count > config.seekerJamLimit();
        // 目的：角度门（2026-12-10 定版）——目标速度沿弹目视线的分量越大（迎头/尾追锥内），
        // 真目标与刚抛撒干扰物的多普勒差越明显，导引头可把干扰物滤掉。门开时记忆照常累计
        // 但不脱锁；几何转为侧向（门关）时按记忆立即结算，干扰物的效果随姿态变化连续生效。
        // 加力角度门：仅固定翼战斗机有动力且油门 > 100%（本体 AfterburnerUnit 同门槛）时替代常规门。
        boolean afterburnerGate = target instanceof FixedWingVehicle wing
                && usesAfterburnerAngleGate(true, wing.hasPower(), wing.getThrottleLevel());
        float headOnGate = afterburnerGate
                ? config.seekerAngleGateAfterburnerHeadOn() : config.seekerAngleGateHeadOn();
        float tailChaseGate = afterburnerGate
                ? config.seekerAngleGateAfterburnerTailChase() : config.seekerAngleGateTailChase();
        boolean gateOpen = angleGateOpen(target.getDeltaMovement(), axis, headOnGate, tailChaseGate);
        boolean jam = overLimit && !gateOpen;
        // 干扰检测节流日志（开关：/rvpdebug flags jam）：有干扰物计数、触发脱锁、或 memory 非空时按间隔输出
        if (RVP_DebugFlags.JAM.isEnabled() && (now % JAM_LOG_INTERVAL_TICKS == 0 || jam)) {
            LOGGER.info("[RVP-Jam] seeker={} target={} type={} 锥内={} 机体{}格内={} 记忆累计={} 阈值={} 角度门={} 脱锁={}",
                    seeker.getId(), target.getId(), decoyType, coneCount,
                    targetRadius, nearCount, count,
                    config.seekerJamLimit(), gateOpen ? "开" : "关", jam);
        }
        if (jam) {
            return true;
        }
        if (memory.isEmpty()) {
            SEEK_DECOY_MEMORY.remove(seeker.getId());
        }
        return false;
    }

    /** 导引头视场锥轴：优先弹体→目标指向（干扰物由目标抛撒、拖在目标后方，必须围绕目标来检测，
     * 而非弹体航向——预测制导（predict_target_pos）的弹体会指向目标前方，快速目标会因此把拖在
     * 后方的干扰物全部排除在锥外，记忆里记不到干扰物，看起来"记忆失效"）；仅弹目共位时退化用航向。 */
    private static Vec3 resolveConeAxis(Entity seeker, Entity target) {
        if (target != null) {
            Vec3 axis = target.getBoundingBox().getCenter().subtract(seeker.position());
            if (axis.lengthSqr() > 1.0E-6) {
                return axis.normalize();
            }
        }
        Vec3 look = seeker.getLookAngle();
        if (look.lengthSqr() > 1.0E-6) {
            return look.normalize();
        }
        return Vec3.ZERO;
    }

    /** 导引头视场锥半角（度）：原始检测 fov = maxLockAngle * seekerFovShrinkFactor / 2（全角折半）。
     * 提前量预测（PIP/比例引导）导弹飞行方向偏目标前方，探测锥放大 1.5 倍，兜住拖后的干扰物。
     * 干扰物检测区域 = 该锥形 ∪ 目标中心球（见 {@link #inDecoyRegion}）。 */
    private static double decoyConeHalfAngle(RVP_GuidanceActiveConfig config) {
        double halfAngle = config.maxLockAngle() * config.seekerFovShrinkFactor() * 0.5;
        if (config.predictTargetPos()) {
            halfAngle *= 1.5;
        }
        return halfAngle;
    }

    private static double targetDecoyRadius(RVP_GuidanceActiveConfig config) {
        return TARGET_DECOY_RADIUS * config.seekerFovShrinkFactor();
    }

    /**
     * 迎头/尾追角度门（纯数学，供干扰判定与单元测试共用）：
     * 目标速度单位向量与弹目视线单位向量的夹角落在对应阈值内时门开——真目标沿视线方向的速度
     * 分量远大于刚抛撒、正在快速减速的干扰物，导引头可按多普勒区分，干扰计数不应触发脱锁。
     * 迎头（目标朝弹体飞，点积为负）与尾追（背离飞，点积为正）各用独立阈值，阈值 0 表示该侧关闭；
     * 目标近似静止（悬停）时不存在多普勒差，门始终关闭。
     */
    /**
     * 战斗机加力角度门切换条件：仅固定翼战斗机（{@link FixedWingVehicle}）、有动力且油门超过
     * 100% 时使用加力角度门（与本体 {@code AfterburnerUnit} 的加力开启门槛一致）。
     */
    static boolean usesAfterburnerAngleGate(boolean fighter, boolean powered, float throttleLevel) {
        return fighter && powered && throttleLevel > 100.0f;
    }

    static boolean angleGateOpen(Vec3 targetVelocity, Vec3 lineOfSightUnit,
                                 float headOnDeg, float tailChaseDeg) {
        if (targetVelocity == null || lineOfSightUnit == null) {
            return false;
        }
        // 阈值钳制到 0～90（NaN 经 max/min 后仍为 NaN，比较恒为假 → 视为关闭）。
        double headOn = Math.max(0.0, Math.min(90.0, headOnDeg));
        double tailChase = Math.max(0.0, Math.min(90.0, tailChaseDeg));
        if (headOn <= 0.0 && tailChase <= 0.0) {
            return false;
        }
        double speedSqr = targetVelocity.lengthSqr();
        double axisSqr = lineOfSightUnit.lengthSqr();
        // 速度或视线退化（悬停目标 / 弹目共位）时没有可用的方向分量。
        if (speedSqr < 1.0E-4 || axisSqr < 1.0E-6) {
            return false;
        }
        double dot = targetVelocity.scale(1.0 / Math.sqrt(speedSqr))
                .dot(lineOfSightUnit.scale(1.0 / Math.sqrt(axisSqr)));
        if (dot < 0.0) {
            // 迎头锥：速度与视线夹角 ≥ 90°；-dot ≥ cos(阈值) 等价于偏离正迎头的角度 ≤ 阈值。
            return headOn > 0.0 && -dot >= Math.cos(Math.toRadians(headOn));
        }
        return tailChase > 0.0 && dot >= Math.cos(Math.toRadians(tailChase));
    }

    /** 干扰物是否落入检测区域：导引头锥内，或距目标中心不超过缩放后的球半径。
     * 后者兜住快速/机动目标拖在机体附近的干扰物，避免窄锥漏检。 */
    private static boolean inDecoyRegion(Vec3 seekerPos, Vec3 axis, double halfAngle, double maxDist,
                                         Vec3 targetCenter, double targetRadius, Entity entity) {
        if (inSeekerCone(seekerPos, axis, halfAngle, maxDist, entity)) {
            return true;
        }
        return entity.getBoundingBox().getCenter().distanceToSqr(targetCenter) <= targetRadius * targetRadius;
    }

    /** 干扰物扫描距离上限：guidanceTargetDistanceRange 上界；未配置用大默认。 */
    private static double resolveDecoyScanRadius(RVP_GuidanceActiveConfig config) {
        if (config.targetDistanceRange() == null) {
            return 512.0;
        }
        return RVP_GuidanceRuntimeGeometry.resolveScanRadius(config.targetDistanceRange());
    }

    /** 干扰物判定有效距离：配置距离范围与封顶 DECOY_SCAN_MAX_DIST 的较小值（锥内距离与扫描走廊共用）。 */
    private static double decoyScanMaxDist(RVP_GuidanceActiveConfig config) {
        return Math.min(resolveDecoyScanRadius(config), DECOY_SCAN_MAX_DIST);
    }

    /** 服务端已加载实体（O(实体)）：替代走廊/目标箱子 getEntities 的 O(箱子截面) 扫描。
     * 干扰/脱锁判定只在服务端跑（导弹制导），非服务端返回空。 */
    private static Iterable<Entity> allServerEntities(Entity owner) {
        if (owner.level() instanceof net.minecraft.server.level.ServerLevel sl) {
            return sl.getEntities().getAll();
        }
        return java.util.List.of();
    }

    /** [RVP-DBG] 临时诊断：返回弹体附近最近干扰物的信息（类型/距离/是否在检测区/记忆值）。 */
    @Nullable
    public static String debugNearestDecoyString(
            Entity seeker, Entity target, RVP_EnumCountermeasureType type, RVP_GuidanceActiveConfig config) {
        if (seeker == null || type == null || config == null) {
            return null;
        }
        try {
            double halfAngle = decoyConeHalfAngle(config);
            double maxDist = decoyScanMaxDist(config);
            double targetRadius = targetDecoyRadius(config);
            Vec3 seekerPos = seeker.position();
            Vec3 axis = resolveConeAxis(seeker, target);
            Map<Integer, Integer> mem = SEEK_DECOY_MEMORY.get(seeker.getId());
            // 找最近存活干扰物
            StringBuilder sb = new StringBuilder();
            sb.append("coneHalfAngle=").append(String.format("%.1f", halfAngle))
              .append(" maxDist=").append(String.format("%.0f", maxDist))
              .append(" targetRadius=").append(String.format("%.2f", targetRadius));
            sb.append(" memory={");
            if (mem != null) {
                for (Map.Entry<Integer, Integer> e : mem.entrySet()) {
                    sb.append(e.getKey()).append(":").append(e.getValue()).append(",");
                }
            }
            sb.append("}");
            sb.append(" | 干扰物列表[");
            int shown = 0;
            for (Entity entity : allServerEntities(seeker)) {
                if (!(entity instanceof RVP_Decoy decoy)
                        || decoy.rvp$decoyType() != type || !entity.isAlive() || isFriendlyDecoy(seeker, entity)) {
                    continue;
                }
                if (shown >= 8) {
                    break;
                }
                double d = entity.distanceTo(seeker);
                Vec3 toDecoy = entity.getBoundingBox().getCenter().subtract(seekerPos);
                double angle = axis.lengthSqr() < 1.0E-6 ? -1 : Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, axis.dot(toDecoy.normalize())))));
                boolean inCone = toDecoy.length() <= maxDist && angle <= halfAngle;
                boolean inSphere = target != null && entity.getBoundingBox().getCenter()
                        .distanceToSqr(target.getBoundingBox().getCenter()) <= targetRadius * targetRadius;
                sb.append(String.format("{id=%d dist=%.0f angle=%.1f cone=%s sphere=%s},",
                        entity.getId(), d, angle, inCone, inSphere));
                shown++;
            }
            sb.append("]");
            return sb.toString();
        } catch (Exception e) {
            return "ERR:" + e.getMessage();
        }
    }

    /** 目标是否落在导引头锥内（角度 ≤ halfAngle 且距离 ≤ maxDist）。 */
    private static boolean inSeekerCone(Vec3 seekerPos, Vec3 axis, double halfAngle, double maxDist, Entity entity) {
        Vec3 toDecoy = entity.getBoundingBox().getCenter().subtract(seekerPos);
        if (toDecoy.lengthSqr() <= 1.0E-6 || toDecoy.length() > maxDist) {
            return false;
        }
        return RVP_GuidanceRuntimeGeometry.withinAngle(axis, toDecoy, halfAngle);
    }

    /** 目标是否处于任一存活烟雾云的 AABB（禁视区）内（按目标中心点判定）→ IR/AIR 脱锁进惯导。 */
    private static boolean isTargetInsideSmoke(Entity target) {
        return target != null && isPointInsideSmoke(target.getBoundingBox().getCenter(), target);
    }

    /** 位置是否处于任一存活烟雾云的 AABB（禁视区）内。 */
    private static boolean isPointInsideSmoke(Vec3 point, @Nullable Entity near) {
        if (point == null || near == null) {
            return false;
        }
        Level level = near.level();
        AABB probe = new AABB(point, point).inflate(1.0);
        return level.getEntities(near, probe, e -> e instanceof RVP_SmokeEntity && isOpticalObstruction(e)).stream()
                .anyMatch(e -> e.getBoundingBox().contains(point));
    }

    /** 返回包含目标中心点的存活烟雾云实体（用于烟雾脱锁时记录 AABB 供惯导落点计算）；无则 null。 */
    @Nullable
    public static RVP_SmokeEntity findSmokeContaining(Entity target) {
        if (target == null) {
            return null;
        }
        Vec3 center = target.getBoundingBox().getCenter();
        Level level = target.level();
        AABB probe = new AABB(center, center).inflate(1.0);
        for (Entity e : level.getEntities(target, probe, x -> x instanceof RVP_SmokeEntity && isOpticalObstruction(x))) {
            if (e.getBoundingBox().contains(center)) {
                return (RVP_SmokeEntity) e;
            }
        }
        return null;
    }

    /** 烟雾脱锁时的固定惯导落点：Y 取最后目标高度（同水平面），X/Z 在烟雾 AABB 内随机且远离最后目标。
     * 脱锁瞬间算一次，之后导弹朝该固定点惯性飞行；烟雾/目标无效则返回 null（回退 lastGuidancePos）。 */
    @Nullable
    public static Vec3 computeSmokeInertialPoint(RVP_SmokeEntity smoke, Entity lastTarget) {
        if (smoke == null || lastTarget == null || !smoke.isAlive()) {
            return null;
        }
        AABB box = smoke.getBoundingBox();
        double xSize = box.getXsize();
        double zSize = box.getZsize();
        if (xSize <= 0.0 || zSize <= 0.0) {
            return null;
        }
        double cx = (box.minX + box.maxX) * 0.5; // 烟雾 AABB 中心 X
        double cz = (box.minZ + box.maxZ) * 0.5; // 烟雾 AABB 中心 Z
        double cy = lastTarget.getBoundingBox().getCenter().y; // 与最后目标同水平面高度
        // 最后目标相对烟雾中心的偏移；落点取相反方向并随机扰动，保证远离目标且仍在 AABB 内
        double ox = lastTarget.getX() - cx;
        double oz = lastTarget.getZ() - cz;
        double baseAng = Math.atan2(oz, ox) + Math.PI; // 反方向（远离目标）
        double ang = baseAng + (RandomSource.create().nextDouble() - 0.5) * Math.PI * 0.8;
        double rMax = Math.min(xSize, zSize) * 0.5 * 0.9; // 限制半径，确保落点在 AABB 内
        double rad = rMax * (0.6 + 0.4 * RandomSource.create().nextDouble());
        double px = cx + Math.cos(ang) * rad;
        double pz = cz + Math.sin(ang) * rad;
        px = Mth.clamp(px, box.minX + 0.1, box.maxX - 0.1);
        pz = Mth.clamp(pz, box.minZ + 0.1, box.maxZ - 0.1);
        return new Vec3(px, cy, pz);
    }

    /** 仅已形成的光学遮挡体参与判定；烟雾弹在展开前不是一堵小型隐形墙。 */
    public static boolean isOpticalObstruction(Entity entity) {
        return entity.isAlive() && entity instanceof SightObstruction
                && (!(entity instanceof RVP_SmokeEntity smoke)
                || smoke.isExploded() && smoke.getCurrentRadius() > 0.0f);
    }

    /** 返回真实视线上的最近遮挡体；包围盒只粗筛，不能把斜线旁边的烟也算作遮挡。 */
    @Nullable
    public static Entity findSightObstruction(Entity seeker, Vec3 start, Vec3 end) {
        Entity closest = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (Entity entity : seeker.level().getEntities(seeker, new AABB(start, end).inflate(0.1),
                RVP_CountermeasureState::isOpticalObstruction)) {
            AABB bounds = entity.getBoundingBox();
            Vec3 entry = bounds.contains(start) ? start : bounds.clip(start, end).orElse(null);
            if (entry != null && start.distanceToSqr(entry) < nearest) {
                nearest = start.distanceToSqr(entry);
                closest = entity;
            }
        }
        return closest;
    }

    /** 搜索候选的只读光学门；不写入脱锁/惯导状态，不让不可见的高分目标堵住自主捕获。 */
    public static boolean isOpticalTargetVisible(Entity seeker, Entity target) {
        return seeker != null && target != null
                && !hasSightObstruction(seeker, target) && !isTargetInsideSmoke(target);
    }

    private static boolean hasSightObstruction(Entity seeker, Entity target) {
        // 调用统一射线判定，实体中心与点指定共用相同遮挡语义。
        return isOpticalObstruction(target) || hasSightObstruction(seeker, target.getBoundingBox().getCenter());
    }

    private static boolean hasSightObstruction(Entity seeker, Vec3 targetPos) {
        return isLineOfSightBlocked(seeker, targetPos)
                || findSightObstruction(seeker, seeker.position(), targetPos) != null;
    }

    /**
     * 弹目间方块视线检测，但绝不进入未加载区块。
     *
     * <p>原版 {@code Level.clip} 每一步都走 {@code Level.getBlockState}，服务端实现内部调用
     * {@code getChunk(..., allowLoading=true)}：射线一旦进入未加载区块就会同步加载该区块，
     * 单人游戏里会因此冻结游戏整个区块生成时长（例如在视距外以 1200 格射线指定目标点）。
     * 因此先按已加载区块边界裁剪射线再 clip；射线起点即未加载时视为视线通畅。</p>
     */
    private static boolean isLineOfSightBlocked(Entity seeker, Vec3 targetPos) {
        Level level = seeker.level();
        // 两种地形查询共用终点容差，避免真实弹转虚拟后把已锁定的地面表面误判成遮挡。
        HitResult hit;
        if (seeker instanceof org.ywzj.rvp.entity.projectile.RVP_BaseBullet bullet
                && bullet.isVirtualMidcourseTarget() && level instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            // 调用虚拟飞行的只读地形视图，保留正式方块遮挡语义，形状访问邻块也不得加载。
            hit = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileWorldAccess.loadedTerrain(serverLevel)
                    .clip(new ClipContext(seeker.position(), targetPos,
                            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, seeker));
        } else {
            Vec3 clampEnd = clampRayToLoadedChunks(level, seeker.position(), targetPos);
            if (clampEnd == null) {
                return false;
            }
            var terrain = level instanceof ServerLevel server
                    ? org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileWorldAccess.loadedTerrain(server) : level;
            hit = terrain.clip(new ClipContext(seeker.position(), clampEnd,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, seeker));
        }
        // 指向可见方块表面属于有效点锁；只有终点前的方块才构成遮挡（容差 1 厘米）。
        return hit.getType() != HitResult.Type.MISS && hit.getLocation().distanceToSqr(targetPos) > 1.0E-4;
    }

    /** 雷达遮挡等只读查询：仅检查已加载区块内的碰撞方块；射线起点未加载时视为无遮挡。 */
    public static boolean isBlockedByLoadedTerrain(net.minecraft.server.level.ServerLevel level, Vec3 start, Vec3 end, Entity context) {
        Vec3 clampEnd = clampRayToLoadedChunks(level, start, end);
        if (clampEnd == null) {
            return false;
        }
        HitResult hit = org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileWorldAccess.loadedTerrain(level)
                .clip(new ClipContext(start, clampEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, context));
        return hit.getType() != HitResult.Type.MISS;
    }

    /** 把射线终点回退到最后一个已加载区块内；起点即未加载时返回 null（不做方块遮挡判定）。 */
    @Nullable
    private static Vec3 clampRayToLoadedChunks(Level level, Vec3 start, Vec3 end) {
        if (level instanceof ServerLevel server) {
            return clampRayToLoadedChunks(start, end, (x, z) -> server.getChunkSource().getChunkNow(x, z) != null);
        }
        return clampRayToLoadedChunks(start, end, level::hasChunk);
    }

    /** 以区块为网格找第一个缺块；末段始终保留真实端点。 */
    static @Nullable Vec3 clampRayToLoadedChunks(Vec3 start, Vec3 end,
            BiPredicate<Integer, Integer> hasChunk) {
        if (start.distanceToSqr(end) <= 1.0E-8 || !hasChunk.test(Mth.floor(start.x) >> 4, Mth.floor(start.z) >> 4)) {
            return null;
        }
        Vec3 from = start.multiply(1.0 / 16, 0, 1.0 / 16);
        Vec3 to = end.multiply(1.0 / 16, 0, 1.0 / 16);
        BlockPos missing = BlockGetter.traverseBlocks(from, to, hasChunk,
                (probe, cell) -> probe.test(cell.getX(), cell.getZ()) ? null : cell.immutable(), probe -> null);
        if (missing == null) return end;
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double xEntry = dx == 0 ? 0 : ((dx > 0 ? missing.getX() : missing.getX() + 1) - from.x) / dx;
        double zEntry = dz == 0 ? 0 : ((dz > 0 ? missing.getZ() : missing.getZ() + 1) - from.z) / dz;
        double entryFraction = Math.max(xEntry, zEntry);
        return start.lerp(end, Mth.clamp(entryFraction - 1.0E-3 / start.distanceTo(end), 0, 1));
    }

    private static boolean hasInterceptorNear(Entity seeker, double radius) {
        if (!(seeker instanceof Projectile projectile) || !RVP_ApsRuntimeManager.isSupportedProjectileCaliber(projectile)) {
            return false;
        }
        AABB box = seeker.getBoundingBox().inflate(radius);
        // 本体拦截弹参与 RVP 兼容判定时，同样跳过友方载具或乘员的弹药。
        return !seeker.level().getEntitiesOfClass(ActiveProtectionGrenadeEntity.class, box,
                grenade -> grenade.distanceTo(seeker) < radius && !isFriendlyInterceptor(projectile, grenade)).isEmpty();
    }

    /** 对兼容拦截弹优先使用部署载具，无载具时检查发射者。 */
    private static boolean isFriendlyInterceptor(Projectile projectile, ActiveProtectionGrenadeEntity interceptor) {
        // 对局内比较两份历史身份，避免空车、缴获或操作者换边后误判。
        var relation = RVP_IffApi.managedRelation(projectile, interceptor);
        if (relation != null) return relation.friendly();
        AbstractVehicle interceptorVehicle = RVP_EcmIff.getProjectileLauncher(interceptor);
        if (interceptorVehicle != null) {
            return RVP_EcmIff.isFriendlyProjectile(interceptorVehicle, projectile);
        }
        AbstractVehicle projectileVehicle = RVP_EcmIff.getProjectileLauncher(projectile);
        if (projectileVehicle != null) {
            return RVP_EcmIff.isFriendlyProjectile(projectileVehicle, interceptor);
        }
        Entity owner = projectile.getOwner();
        Entity interceptorOwner = interceptor.getOwner();
        return owner != null && interceptorOwner != null
                && (owner == interceptorOwner || RVP_EcmIff.areTeamsAllied(owner.getTeam(), interceptorOwner.getTeam()));
    }

    /** 烟雾沿用原遮挡规则，实体箔条和热焰弹筛除友军弹药。 */
    private static boolean isFriendlyDecoy(Entity seeker, @Nullable Entity decoy) {
        return seeker instanceof Projectile projectile && decoy instanceof RVP_DecoyEntity ownedDecoy
                && ownedDecoy.isFriendlyTo(projectile);
    }

    public record Result(boolean lockBlocked, boolean jammedInFlight, boolean decoyed, boolean intercepted) {
        public static final Result CLEAR = new Result(false, false, false, false);

        public boolean isDenied() {
            return lockBlocked || jammedInFlight || decoyed || intercepted;
        }
    }
}
