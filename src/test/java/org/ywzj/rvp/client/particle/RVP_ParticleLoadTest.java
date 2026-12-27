package org.ywzj.rvp.client.particle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.client.particle.RVP_ParticleLoad.Kind.*;

/** 只模拟粒子请求，不需要客户端或注册表。 */
class RVP_ParticleLoadTest {
    @Test
    void sparseRequestsKeepTheirOriginalCountEvenAtLowFps() {
        RVP_ParticleLoad budget = new RVP_ParticleLoad();
        for (int tick = 0; tick < 12; tick++) {
            // 低帧率、远距离都不单独构成减量理由。
            budget.advance(tick, 18);
            for (var kind : RVP_ParticleLoad.Kind.values()) {
                assertEquals(0, budget.take(kind, 0, 0, 1));
                assertEquals(0, budget.take(kind, -1, 0, 1));
                assertEquals(14, budget.take(kind, 14, 500 * 500, 1));
            }
        }
    }

    @Test
    void suddenFastClusterKeepsAllTrajectoriesAndBoundsFirstTick() {
        RVP_ParticleLoad budget = new RVP_ParticleLoad();
        for (int tick = 0; tick < 40; tick++) {
            // 模拟同刻散开的十六组子弹药，检查短轨迹不会被先遍历的高速弹挤掉。
            budget.advance(tick, 60);
            int total = 0;
            for (int source = 0; source < 112; source++) {
                int request = source % 7 == 0 ? 1 : 14;
                int count = budget.take(FLAME, request, 15 * 15, source);
                assertTrue(count >= 1 && count <= request, "tick=" + tick + ", source=" + source);
                total += count;
            }
            assertTrue(total <= FLAME.ceiling);
            if (tick > 0) assertTrue(total < 270);
        }
    }

    @Test
    void hardLimitsAreIndependentAndCannotBeResetInOneTick() {
        RVP_ParticleLoad budget = new RVP_ParticleLoad();
        // 超长路径和非法数据不能触发无限补点，同一刻重复调用 advance 不补充配额。
        budget.advance(53, 0);
        assertEquals(SMOKE.perSource, budget.take(SMOKE, Integer.MAX_VALUE, 4, 1));
        int count = SMOKE.perSource;
        for (int i = 0; i < 10000; i++) {
            budget.advance(53, 60);
            count += budget.take(SMOKE, Integer.MAX_VALUE, 4, i);
        }
        assertTrue(count <= SMOKE.ceiling);
        assertEquals(20, budget.take(IMPACT, 20, 4, 5));
        assertTrue(budget.point(COOKOFF, 16));
        assertTrue(budget.point(HIT, 16));
    }

    @Test
    void staggeredRoundingSharesSlotsWithLateSources() {
        RVP_ParticleLoad budget = new RVP_ParticleLoad();
        int[] counts = new int[440];
        for (int tick = 1; tick <= 80; tick++) {
            budget.advance(tick, 60);
            int total = 0;
            for (int i = 0; i < counts.length; i++) {
                // 逐颗申请与客户端原版工厂路径一致，确保同一列末尾也能获得配额。
                if (budget.point(HIT, 75 * 75)) {
                    counts[i]++;
                    total++;
                }
            }
            assertTrue(total > 0 && total <= HIT.ceiling);
        }
        for (int count : counts) assertTrue(count > 0);
    }

    @Test
    void onlyCrowdedScenesReduceDistantSamplesAndRespondToFps() {
        assertTrue(denseEngine(20, 60) > denseEngine(300, 60));
        assertTrue(denseEngine(20, 25) < denseEngine(20, 60));
        assertEquals(denseEngine(100, 60), denseEngine(100, 0));
    }

    private static int denseEngine(int distance, int fps) {
        RVP_ParticleLoad budget = new RVP_ParticleLoad();
        int total = 0;
        for (int tick = 0; tick < 30; tick++) {
            // 用相同来源和寿命覆盖首刻与稳定齐射。
            budget.advance(tick, fps);
            for (int id = 0; id < 24; id++) total += budget.take(ENGINE, 10, distance * distance, id);
        }
        return total;
    }

    @Test
    void roofFireKeepsTwoVehiclesAndSharesCapacityAcrossLargeGroups() {
        RVP_ParticleLoad budget = new RVP_ParticleLoad();
        for (int tick = 1; tick <= 4; tick++) {
            // 单车已有 48 枚上限，两车同时喷燃也应完整保留。
            budget.advance(tick, 30);
            for (int i = 0; i < 96; i++) assertTrue(budget.point(ROOF, 25 * 25));
        }
        for (int tick = 5; tick < 18; tick++) {
            budget.advance(tick, 60);
            int kept = 0;
            for (int i = 0; i < 192; i++) if (budget.point(ROOF, 25 * 25)) kept++;
            assertTrue(kept > 0 && kept < 192);
            // 火柱满载不会夺走普通散射火星的名额。
            for (int i = 0; i < 96; i++) assertTrue(budget.point(COOKOFF, 25 * 25));
        }
    }

    @Test
    void pressureDecaysAndJoiningAnotherTimelineDropsHistory() {
        RVP_ParticleLoad budget = new RVP_ParticleLoad();
        for (int start : new int[]{1, 200, 0}) {
            // 时间跳跃、回退与稳定一段后的零星追加都按低负载采样。
            budget.advance(start, 60);
            assertEquals(16, budget.take(SMOKE, 16, 0, 1));
            for (int i = 0; i < 32; i++) budget.take(SMOKE, 19, 0, i);
            budget.advance(start + 1, 60);
            assertTrue(budget.take(SMOKE, 16, 0, 1) < 16);
            for (int tick = 2; tick < 25; tick++) {
                budget.advance(start + tick, 60);
                budget.take(SMOKE, 1, 0, 2);
            }
            assertEquals(16, budget.take(SMOKE, 16, 0, 1));
            for (int i = 0; i < 32; i++) budget.take(SMOKE, 19, 0, i);
        }
    }
}
