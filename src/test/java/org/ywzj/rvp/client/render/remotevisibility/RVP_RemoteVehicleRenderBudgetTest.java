package org.ywzj.rvp.client.render.remotevisibility;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_RemoteVehicleRenderBudgetTest {
    @Test
    void unreadyDoesNotOccupySlotAndOverflowNeverResolves() {
        var calls = new java.util.ArrayList<Integer>();
        // 先遇到缺图，再遇到近处实际回退高模的车辆，最后选择可用的低模。
        var selected = RVP_RemoteVehicleRenderBudget.selectReady(List.of(
                candidate(4, 1, false), candidate(3, 2, false),
                candidate(2, 3, false), candidate(1, 4, false)), List.of(), 1, 0, item -> {
            calls.add(item.entityId());
            return switch (item.entityId()) {
                case 1 -> null;
                case 2 -> candidate(2, 3, true);
                default -> item;
            };
        });
        assertEquals(List.of(1, 2, 3), calls);
        assertEquals(List.of(candidate(3, 2, false)), selected);
    }

    @Test
    void nearFallbackDisplacesOnlyUnsubmittedFarTargets() {
        var far = candidate(1, 2, true);
        var lod = candidate(2, 1, false);
        var suppressed = candidate(3, 0, false);
        var early = List.of(far, lod, suppressed);
        var extra = List.of(candidate(4, 3, true));
        // 保留已经让位的原生车，补画占用唯一高模额度后，首轮低模仍然可画。
        assertEquals(List.of(lod, suppressed), RVP_RemoteVehicleRenderBudget.retainEarly(
                early, List.of(suppressed), extra, 3, 1));
        assertEquals(List.of(suppressed), RVP_RemoteVehicleRenderBudget.retainEarly(
                early, List.of(suppressed), extra, 2, 1));
        // 已经写回 DH 的首轮名单不可替换。
        assertEquals(List.of(), RVP_RemoteVehicleRenderBudget.selectRemaining(extra, early, 3, 1));
    }

    @Test
    void fallbackSharesTotalAndHighModelLimitsWithEarlyPass() {
        var reserved = List.of(candidate(1, 1, true));
        var pending = List.of(candidate(2, 10, true), candidate(3, 9, false), candidate(4, 8, false));
        // 调用补画预算，先扣除已发布的高模与总量名额。
        assertEquals(List.of(pending.get(1)), RVP_RemoteVehicleRenderBudget.selectRemaining(pending, reserved, 2, 1));
        assertEquals(List.of(), RVP_RemoteVehicleRenderBudget.selectRemaining(pending, reserved, 1, 2));
    }

    @Test
    void fallbackLimitDoesNotConsumeSlotsNeededByLaterLodCandidates() {
        List<RVP_RemoteVehicleRenderBudget.Candidate> selected = RVP_RemoteVehicleRenderBudget.select(
                List.of(
                        candidate(1, 10.0D, true),
                        candidate(2, 9.0D, true),
                        candidate(3, 8.0D, false),
                        candidate(4, 7.0D, false)),
                3, 1);

        assertEquals(List.of(1, 3, 4), selected.stream().map(
                RVP_RemoteVehicleRenderBudget.Candidate::entityId).toList());
    }

    @Test
    void equalContributionUsesDistanceThenEntityIdForStableOrdering() {
        List<RVP_RemoteVehicleRenderBudget.Candidate> selected = RVP_RemoteVehicleRenderBudget.select(
                List.of(
                        new RVP_RemoteVehicleRenderBudget.Candidate(9, 400.0D, 1.0D, false),
                        new RVP_RemoteVehicleRenderBudget.Candidate(7, 100.0D, 1.0D, false),
                        new RVP_RemoteVehicleRenderBudget.Candidate(5, 100.0D, 1.0D, false)),
                3, 0);

        assertEquals(List.of(5, 7, 9), selected.stream().map(
                RVP_RemoteVehicleRenderBudget.Candidate::entityId).toList());
    }

    @Test
    void zeroTotalBudgetSelectsNothing() {
        assertEquals(List.of(), RVP_RemoteVehicleRenderBudget.select(
                List.of(candidate(1, 1.0D, false)), 0, 8));
    }

    /** 创建指定贡献和模型类型的测试候选。 */
    private static RVP_RemoteVehicleRenderBudget.Candidate candidate(
            int entityId, double contribution, boolean fallback) {
        return new RVP_RemoteVehicleRenderBudget.Candidate(entityId, 100.0D, contribution, fallback);
    }
}
