package org.ywzj.rvp.weapon.visual;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 验证屏幕裁剪不会漏掉透视球面，尤其覆盖近处、偏轴和超宽视角。 */
class RVP_PressureWaveGeometryTest {
    @Test
    void projectedContourUsesSphereTangentsAndRejectsOffscreenBoxCorner() {
        Matrix4f projection = new Matrix4f().perspective((float) Math.PI / 2, 1, .05F, 4096);
        // 半径 3、距离 5 的切线形成 3-4-5 直角三角形，投影半径为 3/4。
        var coarse = RVP_PressureWaveGeometry.screenBounds(projection, 0, 0, -5, 3);
        var exact = RVP_PressureWaveGeometry.sphereBounds(projection, 0, 0, -5, 3, coarse);
        assertEquals(-.75F, exact.left(), .00001F);
        assertEquals(.75F, exact.top(), .00001F);
        // 立方体左下角仍在视口内，但球体已经完全移出右边界。
        coarse = RVP_PressureWaveGeometry.screenBounds(projection, 15, 0, -10, 3);
        assertNotNull(coarse);
        assertNull(RVP_PressureWaveGeometry.sphereBounds(projection, 15, 0, -10, 3, coarse));
    }

    @Test
    void shiftedProjectionAndCameraInsideKeepVisibleSpherePoints() {
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(70), 16F / 9, .05F, 4096)
                .m20(.16F).m21(-.11F).m10(.07F);
        var full = new RVP_PressureWaveGeometry.Bounds(-1, -1, 1, 1);
        // 跨越视点时不收紧原来的全屏范围。
        assertEquals(full, RVP_PressureWaveGeometry.sphereBounds(projection, 0, 0, -2, 3, full));
        for (float distance : new float[]{4, 10, 100, 3000}) {
            float x = distance * .6F;
            var bounds = RVP_PressureWaveGeometry.sphereBounds(projection, x, 0, -distance, 3, full);
            assertNotNull(bounds);
            // 独立投影球面采样点，验证带偏移和剪切的矩阵不会裁掉可见轮廓。
            for (int i = 0; i < 2048; i++) {
                double y = 2.0 * i / 2048 - 1;
                double r = 3 * Math.sqrt(1 - y * y);
                Vector4f v = new Vector4f(x + (float) (r * Math.cos(i * 2.4)), (float) (3 * y),
                        (float) (r * Math.sin(i * 2.4) - distance), 1).mul(projection);
                float u = v.x / v.w, t = v.y / v.w;
                if (Math.abs(u) <= 1 && Math.abs(t) <= 1) {
                    assertTrue(u >= bounds.left() && u <= bounds.right());
                    assertTrue(t >= bounds.bottom() && t <= bounds.top());
                }
            }
        }
    }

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
