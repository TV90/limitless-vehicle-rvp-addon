package org.ywzj.rvp.server.remotevisibility;

import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.config.RVP_CommonConfig.VisibilityMode;
import org.ywzj.vehicle.entity.misc.VehiclePart;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.entity.vehicle.VesselVehicle;

import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** 服务端远距载具分类、配置 token 规范化与纯授权筛选策略。 */
public final class RVP_RemoteVehicleVisibilityPolicy {
    /** 雷达模式无需探测即可直接显示的水平距离边界，单位格。 */
    static final double RADAR_DIRECT_VISIBILITY_DISTANCE = 1024.0D;

    /** 工具类不允许实例化。 */
    private RVP_RemoteVehicleVisibilityPolicy() {
    }

    /** 服务端用于类型白名单判定的载具目标类型与观察者类型。 */
    public enum VehicleCategory {
        /** 直升机与其他旋翼航空器。 */
        HELICOPTER("helicopter"),
        /** 固定翼航空器。 */
        AIRCRAFT("aircraft"),
        /** 履带、轮式及其他可同步地面车辆。 */
        GROUND_VEHICLES("ground_vehicles"),
        /** 舰船与其他水面载具。 */
        SHIPS("ships"),
        /** 步行玩家观察者；仅可作为矩阵的观察者键，不会作为载具目标分类。 */
        WALKING_PLAYERS("walking_players");

        /** common 配置中使用的严格小写 token。 */
        private final String token;

        VehicleCategory(String token) {
            this.token = token;
        }

        /** 返回写入 common 配置的严格小写 token。 */
        public String token() {
            return token;
        }

        /** 仅按严格小写 token 解析载具分类，不自动纠正大小写或空白。 */
        public static Optional<VehicleCategory> fromToken(String token) {
            if (token == null) {
                return Optional.empty();
            }
            for (VehicleCategory category : values()) {
                if (category.token.equals(token)) {
                    return Optional.of(category);
                }
            }
            return Optional.empty();
        }

        /** 仅解析可作为远距载具目标的三类 token，排除仅用于观察者矩阵的步行玩家。 */
        public static Optional<VehicleCategory> fromTargetToken(String token) {
            return fromToken(token).filter(VehicleCategory::isTargetCategory);
        }

        /** 返回当前类型是否可以作为远距载具目标。 */
        public boolean isTargetCategory() {
            return this != WALKING_PLAYERS;
        }
    }

    /**
     * 按本体公开实体基类分类完整载具。
     *
     * <p>未命中固定翼、旋翼或舰船的完整载具统一归为地面车辆；拆分出来的 {@link VehiclePart}
     * 不属于可同步目标。此处禁止按车型、display 或模型资源 ID 分类。</p>
     */
    public static Optional<VehicleCategory> classify(@Nullable AbstractVehicle vehicle) {
        if (vehicle == null || vehicle instanceof VehiclePart) {
            return Optional.empty();
        }
        if (vehicle instanceof RotaryWingVehicle) {
            return Optional.of(VehicleCategory.HELICOPTER);
        }
        if (vehicle instanceof FixedWingVehicle) {
            return Optional.of(VehicleCategory.AIRCRAFT);
        }
        if (vehicle instanceof VesselVehicle) {
            return Optional.of(VehicleCategory.SHIPS);
        }
        return Optional.of(VehicleCategory.GROUND_VEHICLES);
    }

    /**
     * 对单名玩家执行纯授权筛选和稳定截断。
     *
     * @param mode 服务端权威可见模式
     * @param observerCategory 观察者类型；步行玩家使用 WALKING_PLAYERS
     * @param observerVehicleId 观察者所乘载具实体 ID；没有载具时为负数
     * @param allowedTargetTypes 观察者载具类型对应的权威目标类型白名单
     * @param maxDistance 最大水平同步距离，单位格
     * @param maxTargets 单份完整快照的最大目标数量
     * @param candidates 同维度已加载目标的纯事实集合
     * @return 按水平距离、实体 ID 稳定排序并截断的授权目标
     */
    public static List<Candidate> selectTargets(
            VisibilityMode mode,
            @Nullable VehicleCategory observerCategory,
            int observerVehicleId,
            Set<VehicleCategory> allowedTargetTypes,
            double maxDistance,
            int maxTargets,
            List<Candidate> candidates) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(allowedTargetTypes, "allowedTargetTypes");
        Objects.requireNonNull(candidates, "candidates");
        if (mode == VisibilityMode.OFF || maxTargets <= 0 || maxDistance <= 0.0D) {
            return List.of();
        }
        if ((mode == VisibilityMode.RADAR_DETECTED || mode == VisibilityMode.VEHICLE_OCCUPANTS)
                && observerCategory == null) {
            return List.of();
        }

        double maximumDistanceSq = maxDistance * maxDistance;
        double directRadarDistanceSq = RADAR_DIRECT_VISIBILITY_DISTANCE * RADAR_DIRECT_VISIBILITY_DISTANCE;
        return candidates.stream()
                .filter(candidate -> candidate.entityId() != observerVehicleId)
                // 区块尚未交付时，原生范围内也可能没有实体配对，补画仍需通过下方授权。
                .filter(candidate -> candidate.horizontalDistanceSq() <= maximumDistanceSq
                        && (candidate.missingPairing() || candidate.inRemoteWindow()))
                .filter(candidate -> observerCategory == null
                        || allowedTargetTypes.contains(candidate.category()))
                .filter(candidate -> mode != VisibilityMode.RADAR_DETECTED
                        || candidate.horizontalDistanceSq() <= directRadarDistanceSq
                        || candidate.radarDetected())
                // 未配对目标与远距目标同样需要代理，已配对的备用条目只使用剩余名额。
                .sorted(Comparator.comparing((Candidate candidate) -> !candidate.missingPairing()
                                && candidate.horizontalDistanceSq()
                                <= candidate.handoverDistance() * candidate.handoverDistance())
                        .thenComparingDouble(Candidate::horizontalDistanceSq)
                        .thenComparingInt(Candidate::entityId))
                .limit(Math.max(0, maxTargets))
                .toList();
    }

    /**
     * 规范化服务端白名单 token。
     *
     * @param configuredTokens 配置文件中的原始 token 列表
     * @return 去重后的不可变分类集合与未知 token 集合
     */
    public static NormalizationResult normalizeConfiguredTypes(List<? extends String> configuredTokens) {
        Objects.requireNonNull(configuredTokens, "configuredTokens");
        EnumSet<VehicleCategory> accepted = EnumSet.noneOf(VehicleCategory.class);
        Set<String> unknown = new LinkedHashSet<>();
        for (String token : configuredTokens) {
            VehicleCategory.fromTargetToken(token)
                    .ifPresentOrElse(accepted::add, () -> unknown.add(String.valueOf(token)));
        }
        Set<VehicleCategory> immutableAccepted = accepted.isEmpty()
                ? Set.of()
                : Collections.unmodifiableSet(EnumSet.copyOf(accepted));
        return new NormalizationResult(immutableAccepted, Set.copyOf(unknown));
    }

    /**
     * 同维度已加载候选的纯筛选事实。
     *
     * @param entityId 服务端实体 ID
     * @param category 目标载具分类
     * @param horizontalDistanceSq 观察者到目标的水平距离平方，单位格平方
     * @param radarDetected 本机或授权数据链雷达当前是否发现目标
     * @param handoverDistance 当前玩家的近远交接半径，综合服务端同步范围与客户端视距，单位格
     * @param missingPairing 本次同步时处在原生范围内、尚无实体配对且允许补画
     */
    public record Candidate(
            int entityId,
            VehicleCategory category,
            double horizontalDistanceSq,
            boolean radarDetected,
            double handoverDistance,
            boolean missingPairing) {
        /** 未提供配对信息时保留原有交接边界，不扩大同步范围。 */
        public Candidate(int entityId, VehicleCategory category, double horizontalDistanceSq,
                         boolean radarDetected, double handoverDistance) {
            this(entityId, category, horizontalDistanceSq, radarDetected, handoverDistance, false);
        }

        /** 调用统一交接范围计算，原有预热区和远距区才可参与区块租约。 */
        boolean inRemoteWindow() {
            return horizontalDistanceSq >= RVP_EntityTrackingRange.preparationDistanceSquared(handoverDistance);
        }

        public Candidate {
            Objects.requireNonNull(category, "category");
            if (entityId < 0 || !Double.isFinite(horizontalDistanceSq) || horizontalDistanceSq < 0.0D
                    || !Double.isFinite(handoverDistance) || handoverDistance < 0.0D) {
                throw new IllegalArgumentException("Invalid remote vehicle visibility candidate");
            }
        }
    }

    /** 配置 token 规范化结果。 */
    public record NormalizationResult(Set<VehicleCategory> accepted, Set<String> unknown) {
        public NormalizationResult {
            accepted = Set.copyOf(Objects.requireNonNull(accepted, "accepted"));
            unknown = Set.copyOf(Objects.requireNonNull(unknown, "unknown"));
        }
    }
}
