package org.ywzj.rvp.client.screen;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_TacticalSectorTest {
    @Test
    void sectorMatchUsesHorizontalOriginRangeAndAngularWidth() {
        var emitter = new Vec3(-400, 90, 200);
        // 校验原生雷达与外部范围的水平插值容差和整圆归一化。
        assertTrue(RVP_TacticalMapScreen.sameSector(-399, 200, 500, 360, emitter, 500, 370));
        assertFalse(RVP_TacticalMapScreen.sameSector(-399, 201, 500, 360, emitter, 500, 360));
        assertFalse(RVP_TacticalMapScreen.sameSector(-400, 200, 490, 360, emitter, 500, 360));
        assertFalse(RVP_TacticalMapScreen.sameSector(-400, 200, 500, 120, emitter, 500, 360));
    }
}
