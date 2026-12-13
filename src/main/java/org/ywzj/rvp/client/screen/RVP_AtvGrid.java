package org.ywzj.rvp.client.screen;

/** 图鉴以画面大小 2 的逻辑像素排版。鼠标和绘制共用同一坐标变换。 */
record RVP_AtvGrid(double unitsPerGui, int left, int top, int width, int height, int columns, int rows) {
    /** 每格至少保留约 156×116 物理像素，含名称和间距。 */
    private static final int CARD_WIDTH = 78, CARD_HEIGHT = 58;
    /** 限制极大显示器上一次排版的卡片总数。 */
    static final int MAX_TILES = 256;

    static RVP_AtvGrid fit(double x, double y, double w, double h, double guiScale) {
        double units = guiScale / 2.0;
        int left = (int)Math.ceil(x * units) + 2;
        int top = (int)Math.ceil(y * units) + 2;
        int width = Math.max(0, (int)Math.floor((x + w) * units) - left - 2);
        int height = Math.max(0, (int)Math.floor((y + h) * units) - top - 2);
        int columns = Math.max(1, width / CARD_WIDTH);
        int rows = Math.max(1, height / CARD_HEIGHT);
        // 超大窗口保持卡片比例，限制单次排版开销。
        while (columns * rows > MAX_TILES) {
            if (columns > 1 && (rows == 1 || (long)columns * CARD_WIDTH * height >= (long)rows * CARD_HEIGHT * width))
                columns--;
            else rows--;
        }
        return new RVP_AtvGrid(units, left, top, width, height, columns, rows);
    }

    /** 常规分辨率按物理像素绘制，超宽或超高窗口等比缩小缓存，单页最多 32 MiB。 */
    double pageScale() {
        return Math.min(2.0, Math.min(4096.0 / width, 2048.0 / height));
    }

    int pixelWidth() { return Math.max(1, (int)Math.round(width * pageScale())); }
    int pixelHeight() { return Math.max(1, (int)Math.round(height * pageScale())); }

    int size() { return columns * rows; }

    /** 缩放窗口时，以原页面第一项为锚点，防止无意跳到末页。 */
    int pageFor(int firstIndex, int count) {
        return Math.min(firstIndex, Math.max(0, count - 1)) / size();
    }

    /** 相邻卡片使用同一边界取整，余下的像素均匀分配给各列和各行。 */
    int x(int col) { return left + col * width / columns; }
    int y(int row) { return top + row * height / rows; }
}
