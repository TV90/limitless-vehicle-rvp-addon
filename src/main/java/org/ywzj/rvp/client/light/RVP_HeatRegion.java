package org.ywzj.rvp.client.light;

/** 一个喷口需要的最小屏幕快照。坐标按像素计算，右边界和上边界不计入。 */
final class RVP_HeatRegion {
    /** 复用的单张临时颜色纹理边长，同时限定每帧复制预算。 */
    static final int SIDE = 768;
    /** 偏移系数上限 2.3 像素，径向衰减后仍为双线性采样保留边界。 */
    private static final int BORDER = 3;
    /** 画面内有效矩形的左下角及宽高。 */
    int x, y, w, h;
    /** 经过长度限制的喷流终点和实际像素半径。 */
    float endX, endY, endDepth, radius;

    /** 按第一版投影范围裁去画面外部分，避免空区域触发任何状态查询。 */
    boolean project(float[] jet, int width, int height) {
        float dx = jet[3] - jet[0], dy = jet[4] - jet[1];
        radius = Math.min(160, jet[6]);
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        float f = Math.min(1, (SIDE - 2 * radius - 16) / Math.max(len, 1));
        endX = jet[0] + dx * f;
        endY = jet[1] + dy * f;
        endDepth = jet[2] + (jet[5] - jet[2]) * f;
        if (!Float.isFinite(endX) || !Float.isFinite(endY) || !Float.isFinite(endDepth)) return false;
        float pad = radius + BORDER;
        x = Math.max(0, (int) Math.floor(Math.min(jet[0], endX) - pad));
        y = Math.max(0, (int) Math.floor(Math.min(jet[1], endY) - pad));
        w = Math.min(width, (int) Math.ceil(Math.max(jet[0], endX) + pad)) - x;
        h = Math.min(height, (int) Math.ceil(Math.max(jet[1], endY) + pad)) - y;
        return w >= 3 && h >= 3 && w <= SIDE && h <= SIDE;
    }

    /** 两个相邻喷口共享快照。距离太远、超出缓存或预算时分开处理。 */
    boolean pair(RVP_HeatRegion other, int budget) {
        // 投影交叠时，后一股热流必须折射已经绘制的前一股，保留第一版的叠加顺序。
        if (x < other.x + other.w && other.x < x + w
                && y < other.y + other.h && other.y < y + h) return false;
        int left = Math.min(x, other.x), bottom = Math.min(y, other.y);
        int width = Math.max(x + w, other.x + other.w) - left;
        int height = Math.max(y + h, other.y + other.h) - bottom;
        if (width > SIDE || height > SIDE || width * height > budget) return false;
        int separate = w * h + other.w * other.h;
        if (width * height > separate + separate / 2) return false;
        x = left;
        y = bottom;
        w = width;
        h = height;
        return true;
    }
}
