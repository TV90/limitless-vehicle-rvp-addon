package org.ywzj.rvp.weapon.visual;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 验证屏幕裁剪不会漏掉透视球面，尤其覆盖近处、偏轴和超宽视角。 */
class RVP_PressureWaveGeometryTest {
    @Test
    void copyPaddingIncludesDispersionFadeAndLinearFiltering() {
        // 关闭折射仍给线性过滤留一像素，远景按最小位移 1.2 像素估算。
        assertEquals(1, RVP_PressureWaveGeometry.copyPadding(1, -1000, 1, 1000, 0, 1, 0));
        assertEquals(5, RVP_PressureWaveGeometry.copyPadding(1, -1000, 1, 1000, 1, 1, 0));
        // 投影半径 100 像素、位移 4 像素，叠加三倍推力、半透明淡出和 20% 色散。
        assertEquals(22, RVP_PressureWaveGeometry.copyPadding(2, -10, 1, 1000, 3, .5F, .2F));
        // 镜头进入波面时按 16 像素封顶，极端推力下仍覆盖最远颜色通道。
        assertEquals(989, RVP_PressureWaveGeometry.copyPadding(8, 0, 2, 1440, 18, 1, .2F));
    }

    @Test
    void boundsContainTheWholeProjectedSphereAcrossAspectRatiosAndOffAxisViews() {
        for (float aspect : new float[] {0.7F, 1, 16F / 9, 32F / 9}) {
            Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(100), aspect, 0.05F, 4096);
            for (float centerX : new float[] {-3, 0, 3}) {
                // 调用正式包围框算法，以密集球面点验证保守性，而不是重复八角点实现。
                var bounds = RVP_PressureWaveGeometry.screenBounds(projection, centerX, 1, -7, 3);
                assertNotNull(bounds);
                for (int latitude = 0; latitude <= 24; latitude++) {
                    double phi = Math.PI * latitude / 24;
                    for (int longitude = 0; longitude < 48; longitude++) {
                        double theta = 2 * Math.PI * longitude / 48;
                        Vector4f point = new Vector4f(centerX + (float) (3 * Math.sin(phi) * Math.cos(theta)),
                                1 + (float) (3 * Math.cos(phi)), -7 + (float) (3 * Math.sin(phi) * Math.sin(theta)), 1)
                                .mul(projection);
                        float x = point.x / point.w;
                        float y = point.y / point.w;
                        if (x < -1 || x > 1 || y < -1 || y > 1) { continue; }
                        assertTrue(x >= bounds.left() - 0.000001F && x <= bounds.right() + 0.000001F);
                        assertTrue(y >= bounds.bottom() - 0.000001F && y <= bounds.top() + 0.000001F);
                    }
                }
            }
        }
    }

    @Test
    void cameraInsideOrNearPlaneIntersectionUsesFullScreenWithoutInfinity() {
        Matrix4f projection = new Matrix4f().perspective(1, 1.7F, 0.05F, 2048);
        assertEquals(new RVP_PressureWaveGeometry.Bounds(-1, -1, 1, 1),
                RVP_PressureWaveGeometry.screenBounds(projection, 0, 0, 0, 10));
        assertEquals(new RVP_PressureWaveGeometry.Bounds(-1, -1, 1, 1),
                RVP_PressureWaveGeometry.screenBounds(projection, 0, 0, -10.01F, 10));
    }

    @Test
    void offscreenBehindAndInvalidWavesDoNotAllocateSceneCopies() {
        Matrix4f projection = new Matrix4f().perspective(1, 1, 0.05F, 2048);
        assertNull(RVP_PressureWaveGeometry.screenBounds(projection, 100, 0, -10, 1));
        assertNull(RVP_PressureWaveGeometry.screenBounds(projection, 0, 100, -10, 1));
        assertNull(RVP_PressureWaveGeometry.screenBounds(projection, 0, 0, 10, 1));
        assertNull(RVP_PressureWaveGeometry.screenBounds(projection, 0, 0, -10, 0));
        assertNull(RVP_PressureWaveGeometry.screenBounds(projection, Float.NaN, 0, -10, 1));
    }
}
