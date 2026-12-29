package org.ywzj.rvp.weapon.visual;

import org.joml.Matrix4fc;
import org.joml.Vector4f;

/** 空气层的保守屏幕范围计算；只用数学类型，专用服务器也可安全加载。 */
public final class RVP_PressureWaveGeometry {
    private RVP_PressureWaveGeometry() { }

    /**
     * 球体屏幕包围框（标准化坐标 -1～1）；可比实际球体略大，不得漏掉透视轮廓。
     * @param left 左侧
     * @param bottom 下侧
     * @param right 右侧
     * @param top 上侧
     */
    public record Bounds(float left, float bottom, float right, float top) { }

    /** 与 pressure_wave_mist_gradient.fsh 同步，返回折射采样在裁剪框外所需的像素余量。 */
    public static int copyPadding(float radius, float centerZ, float projectionY, int height,
            float refraction, float fade, float dispersion) {
        float projectedRadius = radius * projectionY * height * 0.5F / Math.max(-centerZ, radius * 0.4F);
        float displacement = Math.max(1.2F, Math.min(16F, 1F + projectedRadius * 0.03F));
        // 着色器把弯折向量长度压到 1/0.35 以内，取色散最远通道，再留一像素给双线性过滤。
        return 1 + (int) Math.ceil(displacement * Math.abs(refraction * fade) * (1 + Math.abs(dispersion)) / 0.35);
    }

    /**
     * 仅对普通冲击波收紧原有包围框。投影轴坐标为 clipAxis / clipW，
     * 两端极值对应平面 clipAxis - t * clipW 与球相切，适用于偏轴和倾斜投影。
     * 球面跨越视点时沿用原范围，避免除以零或漏掉相机附近的波面。
     */
    public static Bounds sphereBounds(Matrix4fc projection, double x, double y, double z,
                                      double radius, Bounds coarse) {
        double wx = projection.m03(), wy = projection.m13(), wz = projection.m23();
        double w = wx * x + wy * y + wz * z + projection.m33();
        // GPU 用单精度相减求弦长，给远处小球的判别式留出舍入余量。
        double r2 = radius * radius + 8.0 * Math.ulp((float) (x * x + y * y + z * z));
        double denominator = w * w - r2 * (wx * wx + wy * wy + wz * wz);
        if (w <= 0 || denominator <= 0) { return coarse; }

        double sx = projection.m00(), sy = projection.m10(), sz = projection.m20();
        double tx = projection.m01(), ty = projection.m11(), tz = projection.m21();
        double u = sx * x + sy * y + sz * z + projection.m30();
        double v = tx * x + ty * y + tz * z + projection.m31();
        // 相切方程的两个根为 (中心项 ± 根号判别式) / 公共分母。
        double mx = u * w - r2 * (sx * wx + sy * wy + sz * wz);
        double my = v * w - r2 * (tx * wx + ty * wy + tz * wz);
        double dx = Math.sqrt(mx * mx - denominator * (u * u - r2 * (sx * sx + sy * sy + sz * sz)));
        double dy = Math.sqrt(my * my - denominator * (v * v - r2 * (tx * tx + ty * ty + tz * tz)));
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) { return coarse; }
        float left = Math.max(coarse.left, Math.nextDown((float) ((mx - dx) / denominator)));
        float right = Math.min(coarse.right, Math.nextUp((float) ((mx + dx) / denominator)));
        float bottom = Math.max(coarse.bottom, Math.nextDown((float) ((my - dy) / denominator)));
        float top = Math.min(coarse.top, Math.nextUp((float) ((my + dy) / denominator)));
        return left < right && bottom < top ? new Bounds(left, bottom, right, top) : null;
    }

    /** 用包住球体的八个立方体角点求范围；穿过近裁剪面时保守覆盖全屏。 */
    public static Bounds screenBounds(Matrix4fc projection, float x, float y, float z, float radius) {
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)
                || !Float.isFinite(radius) || radius <= 0 || z - radius >= 0) {
            return null;
        }
        if (z + radius >= -0.05F) { return new Bounds(-1, -1, 1, 1); }
        float left = Float.POSITIVE_INFINITY;
        float bottom = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY;
        float top = Float.NEGATIVE_INFINITY;
        Vector4f corner = new Vector4f();
        for (int index = 0; index < 8; index++) {
            corner.set(x + ((index & 1) == 0 ? -radius : radius),
                    y + ((index & 2) == 0 ? -radius : radius),
                    z + ((index & 4) == 0 ? -radius : radius), 1).mul(projection);
            if (corner.w <= 0.00001F) { return new Bounds(-1, -1, 1, 1); }
            float screenX = corner.x / corner.w;
            float screenY = corner.y / corner.w;
            left = Math.min(left, screenX);
            bottom = Math.min(bottom, screenY);
            right = Math.max(right, screenX);
            top = Math.max(top, screenY);
        }
        left = Math.max(-1, left);
        bottom = Math.max(-1, bottom);
        right = Math.min(1, right);
        top = Math.min(1, top);
        return left < right && bottom < top ? new Bounds(left, bottom, right, top) : null;
    }
}
