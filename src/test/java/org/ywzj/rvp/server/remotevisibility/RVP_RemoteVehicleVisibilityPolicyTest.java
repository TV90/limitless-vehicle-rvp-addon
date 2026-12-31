package org.ywzj.rvp.server.remotevisibility;

import net.minecraftforge.common.ForgeConfigSpec;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.config.RVP_CommonConfig;
import org.ywzj.rvp.config.RVP_CommonConfig.VisibilityMode;
import org.ywzj.rvp.server.remotevisibility.RVP_RemoteVehicleVisibilityPolicy.Candidate;
import org.ywzj.rvp.server.remotevisibility.RVP_RemoteVehicleVisibilityPolicy.NormalizationResult;
import org.ywzj.rvp.server.remotevisibility.RVP_RemoteVehicleVisibilityPolicy.VehicleCategory;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RVP_RemoteVehicleVisibilityPolicyTest {
    /** 未交付区块内先补画，配对后撤下近距代理，原有 128 格交接带仍保留备用。 */
    @Test
    void unpairedVehiclesFillGapsWithoutExpandingTheLeaseWindow() {
        var ground = VehicleCategory.GROUND_VEHICLES;
        var gap = new Candidate(1, ground, 250 * 250, false, 512, true);
        var paired = new Candidate(1, ground, 250 * 250, false, 512, false);
        var standby = new Candidate(2, ground, 384 * 384, false, 512, false);
        var remote = new Candidate(3, ground, 600 * 600, false, 512, false);
        // 调用实际筛选与租约边界检查，补画占用已有名额，不额外强加载近处区块。
        assertEquals(List.of(1, 3), ids(select(VisibilityMode.ALL_PLAYERS, null, -1, Set.of(),
                4096, 2, List.of(standby, remote, gap))));
        assertEquals(List.of(3, 2), ids(select(VisibilityMode.ALL_PLAYERS, null, -1, Set.of(),
                4096, 2, List.of(standby, remote, paired))));
        assertTrue(!gap.inRemoteWindow() && standby.inRemoteWindow());
    }

    /** 配对缺口不能绕过自车、类型及最大距离过滤。 */
    @Test
    void unpairedVehiclesStillRequireAuthorization() {
        var aircraft = VehicleCategory.AIRCRAFT;
        var candidates = List.of(new Candidate(1, aircraft, 0, false, 512, true),
                new Candidate(2, VehicleCategory.GROUND_VEHICLES, 16, false, 512, true),
                new Candidate(3, aircraft, 200 * 200, false, 512, true),
                new Candidate(4, aircraft, 300 * 300, false, 512, true));
        // 调用观察者白名单，只有范围内的另一架飞机获准。
        assertEquals(List.of(3), ids(select(VisibilityMode.VEHICLE_OCCUPANTS, aircraft, 1,
                Set.of(aircraft), 250, 32, candidates)));
    }

    @Test
    void fullOverlapRemainsAvailableUntilNativeRenderingTakesOver() {
        var outside = new Candidate(1, VehicleCategory.GROUND_VEHICLES, 127 * 127, false, 256);
        var start = new Candidate(2, VehicleCategory.GROUND_VEHICLES, 128 * 128, false, 256);
        var near = new Candidate(3, VehicleCategory.GROUND_VEHICLES, 160 * 160, false, 256);
        // 调用完整授权策略，已配对目标同样保留全部 128 格重叠区。
        assertEquals(List.of(2, 3), ids(select(VisibilityMode.ALL_PLAYERS, null, -1,
                Set.of(), 512, 32, List.of(outside, start, near))));
    }

    /** 正式配置与首包前的默认名单必须一致，覆盖步行及四类载具观察者。 */
    @Test
    void defaultMatrixMatchesConfiguredAuthority() {
        Set<VehicleCategory> all = Set.of(
                VehicleCategory.HELICOPTER,
                VehicleCategory.AIRCRAFT,
                VehicleCategory.GROUND_VEHICLES,
                VehicleCategory.SHIPS);

        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        // 调用正式配置构造器读取实际生成文件使用的默认值，避免只验证尚未加载配置时的备用名单。
        new RVP_CommonConfig(builder);
        ForgeConfigSpec spec = builder.build();
        for (VehicleCategory observer : VehicleCategory.values()) {
            // 调用当前默认名单入口，覆盖配置尚未加载的状态。
            assertEquals(all, RVP_CommonConfig.getRemoteVehicleVisibleTargetTypes(observer), observer.token());
            ForgeConfigSpec.ConfigValue<List<? extends String>> configuredTypes = spec.getValues().get(
                    List.of("remoteVehicleRendering", "visibilityByObserverVehicleType", observer.token()));
            // 调用生产 token 解析入口，验证正式配置默认值也包含全部四类目标。
            assertEquals(all, RVP_RemoteVehicleVisibilityPolicy
                    .normalizeConfiguredTypes(configuredTypes.getDefault()).accepted(), observer.token());
        }
    }

    @Test
    void duplicateTokensAreDeduplicated() {
        NormalizationResult result = RVP_RemoteVehicleVisibilityPolicy.normalizeConfiguredTypes(
                List.of("helicopter", "helicopter", "aircraft"));

        assertEquals(Set.of(VehicleCategory.HELICOPTER, VehicleCategory.AIRCRAFT), result.accepted());
        assertEquals(Set.of(), result.unknown());
    }

    @Test
    void unknownUppercaseAndWhitespaceTokensAreRejected() {
        NormalizationResult result = RVP_RemoteVehicleVisibilityPolicy.normalizeConfiguredTypes(
                List.of("ground_vehicles", "HELICOPTER", " aircraft", "unknown"));

        assertEquals(Set.of(VehicleCategory.GROUND_VEHICLES), result.accepted());
        assertEquals(Set.of("HELICOPTER", " aircraft", "unknown"), result.unknown());
    }

    /** 步行玩家矩阵键可作为观察者，但不能混入远距载具目标类型。 */
    @Test
    void walkingPlayerTokenIsObserverOnly() {
        NormalizationResult result = RVP_RemoteVehicleVisibilityPolicy.normalizeConfiguredTypes(
                List.of("walking_players", "helicopter", "aircraft"));

        assertEquals(Set.of(VehicleCategory.HELICOPTER, VehicleCategory.AIRCRAFT), result.accepted());
        assertEquals(Set.of("walking_players"), result.unknown());
    }

    @Test
    void emptyListIsLegalAndResultIsImmutable() {
        NormalizationResult result = RVP_RemoteVehicleVisibilityPolicy.normalizeConfiguredTypes(List.of());

        assertEquals(Set.of(), result.accepted());
        assertEquals(Set.of(), result.unknown());
        assertThrows(UnsupportedOperationException.class,
                () -> result.accepted().add(VehicleCategory.HELICOPTER));
    }

    /** OFF 与必须乘载具的两种模式不会向无载具观察者授权。 */
    @Test
    void closedAndVehicleRequiredModesRejectWalkingObserver() {
        List<Candidate> candidates = List.of(candidate(1, VehicleCategory.AIRCRAFT, 600, true));

        assertTrue(select(VisibilityMode.OFF, null, -1, Set.of(), 4096, 32, candidates).isEmpty());
        assertTrue(select(VisibilityMode.VEHICLE_OCCUPANTS, null, -1, Set.of(), 4096, 32, candidates).isEmpty());
        assertTrue(select(VisibilityMode.RADAR_DETECTED, null, -1, Set.of(), 4096, 32, candidates).isEmpty());
        assertEquals(List.of(1), ids(select(
                VisibilityMode.ALL_PLAYERS, null, -1, Set.of(), 4096, 32, candidates)));
    }

    /** 原生接管、雷达直视和服务端最大距离均使用计划规定的开闭边界。 */
    @Test
    void distanceAndRadarBoundariesAreAppliedExactly() {
        List<Candidate> candidates = List.of(
                candidate(1, VehicleCategory.AIRCRAFT, 512, true),
                candidate(2, VehicleCategory.AIRCRAFT, 512.01, false),
                candidate(3, VehicleCategory.AIRCRAFT, 1024, false),
                candidate(4, VehicleCategory.AIRCRAFT, 1024.01, false),
                candidate(5, VehicleCategory.AIRCRAFT, 2048, true),
                candidate(6, VehicleCategory.AIRCRAFT, 4096, true),
                candidate(7, VehicleCategory.AIRCRAFT, 4096.01, true));

        List<Candidate> selected = select(
                VisibilityMode.RADAR_DETECTED,
                VehicleCategory.HELICOPTER,
                99,
                Set.of(VehicleCategory.AIRCRAFT),
                4096,
                32,
                candidates);

        assertEquals(List.of(2, 3, 5, 6, 1), ids(selected));
    }

    /** 边界前已有备用快照，但备用目标不能挤掉当前远距显示的目标。 */
    @Test
    void handoverOverlapIsPreparedWithoutDisplacingRemoteTargets() {
        List<Candidate> candidates = List.of(
                candidate(1, VehicleCategory.AIRCRAFT, 383.99, true),
                candidate(2, VehicleCategory.AIRCRAFT, 384, true),
                candidate(3, VehicleCategory.AIRCRAFT, 500, true),
                candidate(4, VehicleCategory.AIRCRAFT, 600, true));
        // 调用授权策略验证边界前快照与远距优先的数量限制。
        assertEquals(List.of(4, 2, 3), ids(select(
                VisibilityMode.ALL_PLAYERS, null, -1, Set.of(), 4096, 32, candidates)));
        assertEquals(List.of(4), ids(select(
                VisibilityMode.ALL_PLAYERS, null, -1, Set.of(), 4096, 1, candidates)));
    }

    /** 备用快照仍受类型授权约束，不能借预热扩大观察者可见的车型。 */
    @Test
    void handoverOverlapStillRequiresTypeAuthorization() {
        List<Candidate> candidates = List.of(
                candidate(1, VehicleCategory.GROUND_VEHICLES, 400, true),
                candidate(2, VehicleCategory.AIRCRAFT, 400, false));
        // 调用雷达模式策略验证近距直接可见与类型白名单同时生效。
        assertEquals(List.of(2), ids(select(VisibilityMode.RADAR_DETECTED,
                VehicleCategory.HELICOPTER, 99, Set.of(VehicleCategory.AIRCRAFT),
                4096, 32, candidates)));
    }

    /** 服务端仅加载 8 区块时，128 格外的目标已是远距目标，不能继续等到旧的 384/512 格门槛。 */
    @Test
    void lowServerViewDistancePreparesAndPrioritizesTargetsBelow512Blocks() {
        List<Candidate> candidates = List.of(
                new Candidate(1, VehicleCategory.AIRCRAFT, 64 * 64, false, 128),
                new Candidate(2, VehicleCategory.AIRCRAFT, 128 * 128, false, 128),
                new Candidate(3, VehicleCategory.AIRCRAFT, 129 * 129, false, 128),
                new Candidate(4, VehicleCategory.AIRCRAFT, 300 * 300, false, 128));
        // 调用实际授权与预算策略，越过真实边界的目标先于尚未卸载的备用目标。
        assertEquals(List.of(3, 4, 1, 2), ids(select(
                VisibilityMode.ALL_PLAYERS, null, -1, Set.of(), 512, 32, candidates)));
        assertEquals(List.of(3), ids(select(
                VisibilityMode.ALL_PLAYERS, null, -1, Set.of(), 512, 1, candidates)));
    }

    /** 每个目标的加载半径可能因实体类型或乘员而不同，备用门槛和远距优先级必须分别判断。 */
    @Test
    void mixedTrackingRangesUseEachTargetsOwnHandoverBoundary() {
        List<Candidate> candidates = List.of(
                new Candidate(1, VehicleCategory.AIRCRAFT, 255.99 * 255.99, true, 384),
                new Candidate(2, VehicleCategory.AIRCRAFT, 256 * 256, true, 384),
                new Candidate(3, VehicleCategory.AIRCRAFT, 300 * 300, true, 384),
                new Candidate(4, VehicleCategory.AIRCRAFT, 300 * 300, true, 256));
        // 调用实际策略，半径 256 的目标已卸载，优先于半径 384 的备用目标；预热起点包含等号。
        assertEquals(List.of(4, 2, 3), ids(select(
                VisibilityMode.ALL_PLAYERS, null, -1, Set.of(), 4096, 32, candidates)));
    }

    /** 对配置了更长实体半径的目标，不得仍从固定 384 格提前占用远距快照名额。 */
    @Test
    void largerTrackingRangeMovesPreparationWindowOutward() {
        List<Candidate> candidates = List.of(
                new Candidate(1, VehicleCategory.AIRCRAFT, 895.99 * 895.99, true, 1024),
                new Candidate(2, VehicleCategory.AIRCRAFT, 896 * 896, true, 1024),
                new Candidate(3, VehicleCategory.AIRCRAFT, 1024 * 1024, true, 1024),
                new Candidate(4, VehicleCategory.AIRCRAFT, 1025 * 1025, true, 1024));
        // 调用实际策略，沿用 128 格重叠区并将真实边界以外的目标排在前面。
        assertEquals(List.of(4, 2, 3), ids(select(
                VisibilityMode.ALL_PLAYERS, null, -1, Set.of(), 4096, 32, candidates)));
    }

    /** 观察者类型白名单在数量排序前过滤，空白名单合法且不会被绕过。 */
    @Test
    void observerTypeMatrixFiltersBeforeBudget() {
        List<Candidate> candidates = List.of(
                candidate(1, VehicleCategory.GROUND_VEHICLES, 550, true),
                candidate(2, VehicleCategory.HELICOPTER, 600, true),
                candidate(3, VehicleCategory.AIRCRAFT, 650, true));

        assertEquals(List.of(2), ids(select(
                VisibilityMode.VEHICLE_OCCUPANTS,
                VehicleCategory.GROUND_VEHICLES,
                99,
                Set.of(VehicleCategory.HELICOPTER, VehicleCategory.AIRCRAFT),
                4096,
                1,
                candidates)));
        assertTrue(select(
                VisibilityMode.VEHICLE_OCCUPANTS,
                VehicleCategory.GROUND_VEHICLES,
                99,
                Set.of(),
                4096,
                32,
                candidates).isEmpty());
    }

    /** 默认模式下，步行及乘车观察者无需雷达发现也能获准显示全部载具类型。 */
    @Test
    void walkingAndVehicleObserversAuthorizeAllDefaultTargetTypes() {
        List<Candidate> candidates = List.of(
                candidate(1, VehicleCategory.AIRCRAFT, 600, false),
                candidate(2, VehicleCategory.HELICOPTER, 700, false),
                candidate(3, VehicleCategory.GROUND_VEHICLES, 800, false),
                candidate(4, VehicleCategory.SHIPS, 900, false));

        for (VehicleCategory observer : VehicleCategory.values()) {
            // 调用实际默认名单与服务端筛选入口，避免测试传入的自造名单掩盖生产配置遗漏。
            assertEquals(List.of(1, 2, 3, 4), ids(select(
                    VisibilityMode.VEHICLE_OCCUPANTS,
                    observer,
                    -1,
                    RVP_CommonConfig.getRemoteVehicleVisibleTargetTypes(observer),
                    4096,
                    32,
                    candidates)), observer.token());
        }
    }

    /** 自车排除后按距离和实体 ID 稳定排序并截断。 */
    @Test
    void selfExclusionAndStableTruncationUseDistanceThenEntityId() {
        List<Candidate> selected = select(
                VisibilityMode.ALL_PLAYERS,
                null,
                10,
                Set.of(),
                4096,
                2,
                List.of(
                        candidate(10, VehicleCategory.AIRCRAFT, 550, true),
                        candidate(8, VehicleCategory.AIRCRAFT, 700, true),
                        candidate(6, VehicleCategory.AIRCRAFT, 700, true),
                        candidate(4, VehicleCategory.AIRCRAFT, 900, true)));

        assertEquals(List.of(6, 8), ids(selected));
    }

    /** 调用纯策略的测试适配器。 */
    private static List<Candidate> select(
            VisibilityMode mode,
            VehicleCategory observerCategory,
            int observerVehicleId,
            Set<VehicleCategory> allowed,
            double maxDistance,
            int maxTargets,
            List<Candidate> candidates) {
        return RVP_RemoteVehicleVisibilityPolicy.selectTargets(
                mode, observerCategory, observerVehicleId, allowed, maxDistance, maxTargets, candidates);
    }

    /** 构造指定实际水平距离的候选。 */
    private static Candidate candidate(
            int entityId,
            VehicleCategory category,
            double distance,
            boolean radarDetected) {
        // 既有用例显式模拟实体半径 512 格；新用例另行传入不同的实际加载距离。
        return new Candidate(entityId, category, distance * distance, radarDetected, 512);
    }

    /** 提取稳定排序后的实体 ID。 */
    private static List<Integer> ids(List<Candidate> candidates) {
        return candidates.stream().map(Candidate::entityId).toList();
    }
}
