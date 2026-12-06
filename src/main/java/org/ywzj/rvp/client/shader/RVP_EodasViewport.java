package org.ywzj.rvp.client.shader;

/** 本机遮罩、热像和 HUD 使用相同的像素窗口。 */
public record RVP_EodasViewport(float centerX, float centerY, float halfWidth, float halfHeight,
                                float radius, float feather) {
    public static RVP_EodasViewport forSize(int width, int height) {
        float halfWidth = Math.min(width * 0.255F, height * 0.45F);
        float halfHeight = halfWidth * 0.76F;
        return new RVP_EodasViewport(width * 0.5F, height * 0.5F, halfWidth, halfHeight,
                halfHeight * 0.22F, halfHeight * 0.17F);
    }

    /** 找到矩形中最靠近窗口中心的点，并判断它是否落入圆角窗口。 */
    public boolean intersects(float left, float top, float right, float bottom) {
        float x = Math.max(0F, Math.max(left - centerX, centerX - right));
        float y = Math.max(0F, Math.max(top - centerY, centerY - bottom));
        float cornerX = Math.max(0F, x - halfWidth + radius);
        float cornerY = Math.max(0F, y - halfHeight + radius);
        return cornerX * cornerX + cornerY * cornerY < radius * radius;
    }
}
