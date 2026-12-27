package org.ywzj.rvp.weapon.visual;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 防止稀疏齐射退化为端点堆积、重复光斑或定周期横纹。 */
class RVP_TrailSamplingTest {
    @Test
    void unthrottledPathsKeepBothEndsAndOriginalSize() {
        // 单点仍在弹尾，多点保留原有采样位置和面片尺寸。
        assertEquals(1.0, RVP_TrailSampling.fraction(7, 0, 1, 1));
        for (int i = 0; i < 11; i++) {
            assertEquals(i / 10.0, RVP_TrailSampling.fraction(7, i, 11, 11));
        }
        assertEquals(1.0f, RVP_TrailSampling.size(11, 11, 1.36f));
        assertEquals(1.0f, RVP_TrailSampling.size(0, 12, 1.36f));
    }

    @Test
    void reducedSamplesAreEvenWithinAndAcrossSegments() {
        for (int count = 1; count <= 10; count++) {
            // 两段相接处也保持等间距，不在共用端点生成两次。
            double previous = RVP_TrailSampling.fraction(-31, count - 1, count, 15) - 1;
            for (int index = 0; index < count; index++) {
                double u = RVP_TrailSampling.fraction(-31, index, count, 15);
                assertTrue(u > 0 && u < 1);
                assertEquals(1.0 / count, u - previous, 1e-12);
                previous = u;
            }
        }
    }

    @Test
    void phasesSpreadAcrossTheWholeTickAndScaleHasAnUpperBound() {
        int[] bins = new int[8];
        for (int id = 1; id <= 112; id++) {
            // 即使每条弹道只剩一个点，同一刻也不能全落在同一个横截面。
            double u = RVP_TrailSampling.fraction(id, 0, 1, 14);
            bins[(int) (u * bins.length)]++;
        }
        for (int n : bins) assertTrue(n >= 12 && n <= 16);
        assertEquals(1.36f, RVP_TrailSampling.size(1, Integer.MAX_VALUE, 1.36f));
        assertEquals(Math.sqrt(1.25), RVP_TrailSampling.size(4, 5, 1.46f), 1e-6);
    }
}
