package org.ywzj.rvp.client.map.api;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_TacticalMapApiTest {
    @Test
    void zoomFitsBothAxesWithoutReducingNativeRange() {
        // 地图外缘包含半格，且两个轴跨度不同。
        var map = new RVP_TacticalMapApi.Background(ResourceLocation.tryParse("test:map"),
                -10000.5, -2000.5, 9999.5, 5999.5);
        // 分别验证横向受限、纵向受限和原生比例已足够的画布。
        assertEquals(40, map.zoomLimit(500, 300));
        assertEquals(80, map.zoomLimit(1000, 100));
        assertEquals(32, map.zoomLimit(1000, 500));
    }
}
