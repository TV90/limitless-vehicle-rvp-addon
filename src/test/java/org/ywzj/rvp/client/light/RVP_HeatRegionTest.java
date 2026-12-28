package org.ywzj.rvp.client.light;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RVP_HeatRegionTest {
    private static RVP_HeatRegion jet(float x, float y, float u, float v, float radius) {
        var r = new RVP_HeatRegion();
        // 按实际屏幕尺寸检验局部投影与采样边界。
        assertTrue(r.project(new float[]{x,y,.2f,u,v,.6f,radius}, 1920, 1080));
        return r;
    }

    @Test void twinJetsShareSnapshotButKeepDifferentAxes() {
        var a = jet(900, 500, 928, 620, 30);
        var b = jet(1000, 500, 1028, 620, 30);
        // 两个相邻喷口一次抓取，不能移动两个实例各自的终点。
        assertTrue(a.pair(b, 768 * 768));
        assertEquals(867, a.x);
        assertEquals(194, a.w);
        assertEquals(928, a.endX);
        assertEquals(1028, b.endX);
    }

    @Test void noMergingDistantOrOverBudgetJets() {
        var a = jet(20, 40, 80, 70, 17);
        // 远处飞机和超出剩余预算的喷口分别拒绝合并。
        assertFalse(a.pair(jet(650, 25, 675, 88, 15), 768 * 768));
        assertFalse(a.pair(jet(122, 55, 152, 65, 17), 12));
        assertEquals(0, a.x);
        assertEquals(100, a.w);
    }

    @Test void preserveOverlappingRefractionOrder() {
        // 侧视时两股热流相交，后一次绘制需要新快照。
        var a = jet(910, 534, 1051, 573, 31);
        var b = jet(1012, 534, 1153, 573, 31);
        assertFalse(a.pair(b, 768 * 768));
    }

    @Test void clipCornerAndLongAxis() {
        var a = jet(1904, 1073, 2902, 1200, 300);
        assertEquals(1920, a.x + a.w);
        assertEquals(1080, a.y + a.h);
        assertEquals(160, a.radius);
        assertTrue(a.endDepth > .2f && a.endDepth < .6f);
        // 完全在画外的喷口不能触发复制。
        assertFalse(a.project(new float[]{-500,-100,.5f,-150,-40,.4f,22}, 1920, 1080));
    }
}
