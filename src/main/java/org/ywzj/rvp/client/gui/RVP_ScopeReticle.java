package org.ywzj.rvp.client.gui;

import java.util.HashMap;
import java.util.Map;

/** CRT 观瞄的线段和圆形，原点为现有火控提供的屏幕瞄点。 */
enum RVP_ScopeReticle {
    CHINA("china_scope", new float[]{
            0, -14, 0, -5,
            -14, -1.5f, -5, -1.5f,
            5, -1.5f, 14, -1.5f,
            -6, 9, 0, 0,
            0, 0, 6, 9,
            0, 0, 0, 13,
            -15, 13, 15, 13
    }),
    RUSSIA("russia_scope", join(
            new float[]{-23.5f, 0, 23.5f, 0, 0, -14, 0, 14,
                    0, -23, 0, -18.5f, 0, 18.5f, 0, 23},
            mirrorX(28, 0, 40, 0)
    )),
    SOVIET("soviet_scope", join(
            polyline(-2.5f, 6.1f, 0, 0, 2.5f, 6.1f),
            new float[]{0, 4.7f, 0, 35},
            ladder(-25.2f, 5.6f)
    ), sovietHorizon()),
    // FM 17-12 (1957), Fig. 26. 按每密位 2.3 个绘制单位重建中心十字及两翼刻线。
    USA_1957("usa_1957_scope", join(
            new float[]{-2.3f, 0, 2.3f, 0, 0, -2.3f, 0, 2.3f,
                    0, -9.2f, 0, -4.6f, 0, 4.6f, 0, 9.2f,
                    0, -18.4f, 0, -13.8f, 0, 13.8f, 0, 18.4f,
                    0, -27.6f, 0, -23, 0, 23, 0, 27.6f},
            mirrorX(5.75f, -5f, 17.25f, -5f, 5.75f, 5f, 17.25f, 5f,
                    11.5f, 0, 23, 0, 34.5f, 0, 46, 0)
    )),
    USA("usa_scope", join(
            new float[]{0, -15.1f, 0, -11.5f, 0, 11.5f, 0, 15.1f},
            mirrorX(3.9f, 0, 11.6f, 0, 11.8f, -4.6f, 23.2f, -4.6f,
                    11.8f, 4.6f, 23.2f, 4.6f, 34.8f, 0, 46.6f, 0)
    ), new Circle(0, 0, 3.55f, false), new Circle(0, 0, .44f, true)),
    // 德式按 1.55 倍整体放大，横向翼展 46.5 与美式 46.6 基本一致。
    GERMANY("germany_scope", join(
            new float[]{0, -4.5f, 0, -2.64f, 0, 2.64f, 0, 4.5f,
                    0, -9.92f, 0, -6.36f, 0, 6.36f, 0, 9.92f},
            polyline(-2.64f, -2.64f, 2.64f, -2.64f, 2.64f, 2.64f, -2.64f, 2.64f, -2.64f, -2.64f),
            mirrorX(2.64f, 0, 9.77f, 0, 13.64f, -3.72f, 24.65f, -3.72f,
                    13.64f, 3.72f, 24.65f, 3.72f, 35.34f, 0, 46.5f, 0)
    ), new Circle(0, 0, .62f, true)),
    FRANCE("france_scope", join(
            new float[]{-2.45f, 0, 2.45f, 0, 0, -2.45f, 0, 2.45f},
            mirrorX(2.6f, -.53f, 7.2f, -.53f, 2.6f, .53f, 7.2f, .53f,
                    .53f, -2.6f, .53f, -7.2f, .53f, 2.6f, .53f, 7.2f,
                    // 保留两组外侧箭头，并给两侧的速度和雷达读数留出间距。
                    38, -.78f, 42, 0, 42, 0, 38, .78f,
                    51, -.78f, 55, 0, 55, 0, 51, .78f),
            ladder(-18.75f, 5.6f)
    ), franceDots());

    /** 机械刻线与读数共用不透明黑色，其他炮镜沿用原界面颜色。 */
    static final int ENGRAVED_INK = 0xFF000000;

    static int readoutColor(RVP_ScopeReticle reticle, int hudColor) {
        return reticle == USA_1957 ? ENGRAVED_INK : hudColor;
    }

    /** 物理像素取整，不随 GUI 倍率改变。窗口模式下也保留两像素刻线。 */
    static int engravedWidth(int framebufferHeight) {
        return Math.max(2, Math.round(framebufferHeight / 540f));
    }

    /** 载具包字段 rvp_scope_reticle 使用的标识。 */
    final String id;
    /** 每四项是一段的起点与终点，绘制时只读。 */
    final float[] segments;
    /** 需要单独使用较细笔画的辅助线。 */
    final float[] fineSegments;
    /** 由本体圆形着色器直接绘制的圆环与实心点。 */
    final Circle[] circles;
    /** 中心轴上最低的端点，用于给炮镜下方的距离读数留出空间。 */
    final float centerBottom;
    /** 主线段至中心轴的最远水平距离。 */
    final float halfWidth;
    /** 按包配置名称选样式，避免每帧遍历枚举。 */
    private static final Map<String, RVP_ScopeReticle> BY_ID = new HashMap<>();

    static {
        for (RVP_ScopeReticle reticle : values()) BY_ID.put(reticle.id, reticle);
    }

    RVP_ScopeReticle(String id, float[] segments) {
        this(id, segments, new float[0]);
    }

    RVP_ScopeReticle(String id, float[] segments, Circle... circles) {
        this(id, segments, new float[0], circles);
    }

    RVP_ScopeReticle(String id, float[] segments, float[] fineSegments, Circle... circles) {
        this.id = id;
        this.segments = segments;
        this.fineSegments = fineSegments;
        this.circles = circles;
        float bottom = 0;
        float extent = 0;
        for (int i = 0; i < segments.length; i += 2) {
            if (segments[i] == 0) bottom = Math.max(bottom, segments[i + 1]);
            extent = Math.max(extent, Math.abs(segments[i]));
        }
        this.centerBottom = bottom;
        this.halfWidth = extent;
    }

    static RVP_ScopeReticle find(String id) {
        return BY_ID.get(id);
    }

    /** 苏联式的两侧刻线以小箭尖分组，组内交替使用长短标记。 */
    private static float[] sovietHorizon() {
        float spacing = 1.18f;
        float[] ticks = new float[28 * 4];
        float[] chevrons = new float[4 * 8];
        int tick = 0;
        int chevron = 0;
        for (int i = 1; i <= 32; i++) {
            float x = spacing * i;
            if (i % 8 == 0) {
                float[] points = polyline(x - .78f, 2.5f, x, 0, x + .78f, 2.5f);
                System.arraycopy(points, 0, chevrons, chevron, points.length);
                chevron += points.length;
            } else {
                ticks[tick++] = x;
                ticks[tick++] = 0;
                ticks[tick++] = x;
                ticks[tick++] = i % 4 == 0 ? 1.9f : .92f;
            }
        }
        return mirrorX(join(ticks, chevrons));
    }

    /** 炮镜左侧只绘制交替长短的标线。实际距离继续由 RVP 的 HUD 读数显示。 */
    private static float[] ladder(float x, float spacing) {
        float[] lines = new float[6 * 4];
        for (int i = 0; i < lines.length; i += 4) {
            int step = i / 4 + 1;
            float y = step * spacing;
            float halfLength = step % 2 == 0 ? 1.2f : .65f;
            lines[i] = x - halfLength;
            lines[i + 1] = y;
            lines[i + 2] = x + halfLength;
            lines[i + 3] = y;
        }
        return lines;
    }

    /** 法国式每侧先出现一枚空心点，隔一格后再出现一组紧凑的五枚。 */
    private static Circle[] franceDots() {
        Circle[] dots = new Circle[12];
        for (int i = 0; i < 6; i++) {
            float x = i == 0 ? 9.6f : 14.2f + (i - 1) * 2.34f;
            dots[i * 2] = new Circle(-x, 0, .73f, false);
            dots[i * 2 + 1] = new Circle(x, 0, .73f, false);
        }
        return dots;
    }

    /** 中心和半径以准星局部坐标表示。 */
    record Circle(float x, float y, float radius, boolean filled) {}

    /** 把一侧成对的线段复制到镜像侧。 */
    private static float[] mirrorX(float... right) {
        float[] left = right.clone();
        for (int i = 0; i < left.length; i += 2) left[i] = -left[i];
        return join(right, left);
    }

    private static float[] polyline(float... points) {
        float[] lines = new float[(points.length / 2 - 1) * 4];
        for (int i = 0; i < lines.length / 4; i++) System.arraycopy(points, i * 2, lines, i * 4, 4);
        return lines;
    }

    private static float[] join(float[]... groups) {
        int length = 0;
        for (float[] group : groups) length += group.length;
        float[] lines = new float[length];
        int cursor = 0;
        for (float[] group : groups) {
            System.arraycopy(group, 0, lines, cursor, group.length);
            cursor += group.length;
        }
        return lines;
    }
}
