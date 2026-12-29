package org.ywzj.rvp.client.visual.shockwave;

import org.junit.jupiter.api.Test;
import org.ywzj.rvp.client.visual.shockwave.RVP_PressureWavePass.Layers;
import org.ywzj.rvp.client.visual.shockwave.RVP_PressureWavePass.Rect;

import static org.junit.jupiter.api.Assertions.*;

/** 检查局部背景复用的像素边界，不需要创建 OpenGL 上下文。 */
class RVP_PressureWavePassTest {
    @Test
    void sharedReadOnlyPixelsCanBatchButWritesMustStayOrdered() {
        // 左右波面可以读取同一条背景带，任一写入框进入对方取色范围就必须分批。
        Layers left = new Layers(null, null, new Rect(2, 2, 10, 10), new Rect(0, 0, 13, 12));
        Layers right = new Layers(null, null, new Rect(13, 2, 20, 10), new Rect(10, 0, 22, 12));
        assertFalse(left.dependsOn(right));
        assertFalse(right.dependsOn(left));
        Layers shifted = new Layers(null, null, new Rect(12, 2, 20, 10), right.samples());
        assertTrue(left.dependsOn(shifted));
        assertTrue(shifted.dependsOn(left));
    }

    @Test
    void alternatingTargetsKeepPreviousChangesAndIgnoreEmptyRegions() {
        Rect first = new Rect(12, 24, 50, 75);
        Rect second = new Rect(40, 10, 80, 60);
        // 末层写回原画面时须覆盖所有已绘区域；离屏波面不扩张边界。
        assertEquals(first, Rect.EMPTY.union(first));
        assertEquals(second, second.union(Rect.EMPTY));
        assertEquals(new Rect(12, 10, 80, 75), first.union(second));
    }

    @Test
    void touchingSamplesAreIndependentButOneSharedPixelRequiresOrdering() {
        // 复制框按左闭右开判断，贴边不必等待上一层，哪怕只重叠一个像素也要保序。
        Rect first = new Rect(10, 20, 100, 80);
        assertFalse(first.intersects(new Rect(100, 40, 120, 50)));
        assertFalse(first.intersects(new Rect(35, 80, 40, 90)));
        Rect corner = new Rect(99, 79, 150, 110);
        assertTrue(first.intersects(corner));
        assertTrue(corner.intersects(first));
        assertTrue(first.intersects(new Rect(15, 25, 50, 55)));
    }

    @Test
    void sharedPaddingIsLimitedByClippedShortSide() {
        // 横竖两个方向都以实际可绘制的短边决定是否一次预取两层背景。
        for (Rect draw : new Rect[]{new Rect(5, 7, 45, 87), new Rect(5, 7, 85, 47)}) {
            assertTrue(draw.sharePadding(40));
            assertFalse(draw.sharePadding(41));
        }
    }
}
