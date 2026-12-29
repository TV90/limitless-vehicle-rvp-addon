package org.ywzj.rvp.client.visual.shockwave;

import org.junit.jupiter.api.Test;
import org.ywzj.rvp.weapon.visual.RVP_ShockwaveRuntimeTuning;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_ShockwaveRendererTest {
    @Test
    void seventeenthWaveReplacesOnlyTheOldestVisibleWave() {
        var active = new ArrayList<RVP_ShockwaveRenderer.Shockwave>();
        var spawned = new ArrayList<RVP_ShockwaveRenderer.Shockwave>();
        // 用正式参数快照和登记方法检查波面顺序，不依赖相机或客户端世界。
        var tuning = RVP_ShockwaveRuntimeTuning.snapshot().forExplosion(12, 1);
        for (int i = 0; i < 17; i++) {
            spawned.add(RVP_ShockwaveRenderer.register(active, i, 0, -100, 0, 12, 220, tuning));
            if (i == 15) { assertEquals(List.copyOf(spawned), active); }
        }
        assertEquals(spawned.subList(1, 17), active);
    }
}
