package org.ywzj.rvp.client.screen;

import org.ywzj.rvp.client.map.api.RVP_TacticalMapApi.Action;

import java.util.List;

/**
 * 绘制、悬停和点击共用的单帧菜单。
 * @param x 菜单左边缘
 * @param y 菜单上边缘
 * @param width 菜单宽度
 * @param first 首个可见行索引
 * @param visible 可见行数
 * @param nativeCount 原生操作行数，子页为零
 * @param rows 最近绘制的完整操作列表
 */
record RVP_TacticalMenuFrame(int x, int y, int width, int first, int visible, int nativeCount, List<Action> rows) {
    /** 标题和坐标栏下面第一行的起点。 */
    static final int START = 31;
    /** 单行高度，使用地图设计坐标。 */
    static final int ROW = 14;

    static RVP_TacticalMenuFrame layout(int atX, int atY, int labelWidth, int left, int top, int right, int bottom,
                                        int scroll, int nativeCount, List<Action> rows) {
        int w = Math.min(labelWidth + 16, right - left - 8);
        int visible = Math.min(rows.size(), Math.max(1, (bottom - top - 8 - START - 3) / ROW));
        int first = Math.max(0, Math.min(scroll, rows.size() - visible));
        int x = Math.max(left + 4, Math.min(atX + 8, right - w - 4));
        int y = Math.max(top + 4, Math.min(atY, bottom - START - visible * ROW - 7));
        return new RVP_TacticalMenuFrame(x, y, w, first, visible, nativeCount, List.copyOf(rows));
    }

    int bottom() {
        return y + START + visible * ROW + 3;
    }

    int rowAt(double mx, double my) {
        if (mx < x || mx >= x + width || my < y + START || my >= y + START + visible * ROW) return -1;
        return first + (int)((my - y - START) / ROW);
    }

    int scroll(int current, double delta) {
        return Math.max(0, Math.min(current - (int)Math.signum(delta), rows.size() - visible));
    }
}
