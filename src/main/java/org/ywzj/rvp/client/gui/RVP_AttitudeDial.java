package org.ywzj.rvp.client.gui;

/** 纯几何图形水平仪。绘制坐标原点在表心，Y 轴向下，名义直径 160。 */
final class RVP_AttitudeDial {
    /** 天地球半径，留出外圈滚转标尺。 */
    private static final double R = 62;
    /** 固定遮光边及机翼描边。 */
    private static final int INK = 0xff0a121b;
    /** 高对比刻线。 */
    private static final int WHITE = 0xffeef8f8;
    /** 固定机翼和滚转游标。 */
    private static final int AMBER = 0xffffc450;
    /** 外圈滚转标线的角度，单位度。 */
    private static final int[] TICKS = {-90,-60,-45,-30,-20,-10,0,10,20,30,45,60,90};

    /** 与本体 480 高 HUD 同单位的中心和直径。 */
    record Layout(float x, float y, float diameter) {}

    /** 接收屏幕坐标三角形；不依赖客户端 OpenGL，可独立验证姿态和边界。 */
    @FunctionalInterface
    interface Surface {
        void triangle(int color, double ax, double ay, double bx, double by, double cx, double cy);
    }

    /** 与 VehicleStatusOverlay 的左下角机体图对齐，避开乘员、中央快捷栏及底部油量条。 */
    static Layout layout(float width, int seats) {
        float panel = Math.min(252, Math.max(140, width / 2 - 36));
        float size = Math.min(112, panel * 0.52f);
        float left = 18 + size + 4;
        float free = Math.min(size - Math.min(8, Math.max(1, seats)) * 14 - 4, width / 2 - 112 - left);
        if (free >= 48) {
            float diameter = Math.min(76, free);
            return new Layout(left + diameter / 2, 456 - diameter / 2, diameter);
        }
        // 极窄窗口或多排乘员时改放机体图上方，给机名保留 18 单位高度。
        float diameter = Math.min(72, Math.min(size, width * 0.32f));
        return new Layout(Math.min(width / 2, 18 + diameter / 2), 456 - size - 18 - diameter / 2, diameter);
    }

    /** 当前帧的顶点接收器。 */
    private final Surface surface;
    /** 当前绘制层的旋转余弦和正弦，固定层使用单位旋转。 */
    private double cos = 1, sin;

    private RVP_AttitudeDial(Surface surface) {
        this.surface = surface;
    }

    /** pitch 为抬头角，roll 为地平线相对画布的顺时针转角，单位度。 */
    static void draw(double pitch, double roll, Surface surface) {
        draw(pitch, roll, false, surface);
    }

    /** 方屏使用独立的离屏画布，外缘由画布视口裁切。 */
    static void draw(double pitch, double roll, boolean square, Surface surface) {
        if (!Double.isFinite(pitch) || !Double.isFinite(roll)) return;
        RVP_AttitudeDial dial = new RVP_AttitudeDial(surface);
        // 将越过垂直方向的俯仰折回，并补偿倒飞的滚转角。
        pitch = Math.IEEEremainder(pitch, 360);
        if (Math.abs(pitch) > 90) {
            pitch = Math.copySign(180, pitch) - pitch;
            roll += 180;
        }
        if (!square) {
            dial.disc(80, INK);
            dial.disc(78, 0xff86969d);
            dial.disc(76.5, 0xff13212c);
            dial.disc(64, INK);
        }
        // 天地球随滚转旋转，地平线随抬头向下移动。
        dial.cos = Math.cos(Math.toRadians(roll));
        dial.sin = Math.sin(Math.toRadians(roll));
        if (square) dial.panel(pitch);
        else dial.ball(pitch);
        dial.tri(AMBER, 0,-70, -4,-59, 4,-59);
        dial.cos = 1;
        dial.sin = 0;
        dial.bezel(square);
    }

    /** 天地分界沿整块方屏移动。半对角线小于 114，任意滚转均覆盖四角。 */
    private void panel(double pitch) {
        double horizon = Math.max(-114, Math.min(114, pitch * 2));
        if (horizon > -114) band(-114, horizon, 0xff21618b);
        if (horizon < 114) band(horizon, 114, 0xff835337);
        if (Math.abs(horizon) < 114) line(-114, horizon, 114, horizon, 1.75, WHITE);
        // 固定位置的机翼叠在俯仰梯之上，负角短划线朝下折，正角长划线朝上折回。
        for (int degree = -90; degree <= 90; degree += 5) {
            double y = (pitch - degree) * 2;
            if (degree == 0 || Math.abs(y) > 53) continue;
            if (degree % 10 != 0) {
                line(-7, y, 7, y, 1, WHITE);
                continue;
            }
            for (int side = -1; side <= 1; side += 2) {
                if (degree < 0) {
                    line(4*side, y, 10*side, y, 1.3, WHITE);
                    line(13*side, y, 20*side, y, 1.3, WHITE);
                } else {
                    line(4*side, y, 20*side, y, 1.3, WHITE);
                }
                line(20*side, y, 20*side, y + Math.signum(degree)*3, 1.3, WHITE);
                digit(29*side-3, y, Math.abs(degree)/10);
                digit(29*side+3, y, 0);
            }
        }
    }

    private void band(double top, double bottom, int color) {
        tri(color,-114,top,114,top,114,bottom);
        tri(color,-114,top,114,bottom,-114,bottom);
    }

    /** 七段字形与俯仰梯同批提交，避免旋转字体和单独切换纹理。 */
    private static final int[] DIGITS = {0x3f,0x06,0x5b,0x4f,0x66,0x6d,0x7d,0x07,0x7f,0x6f};
    private void digit(double x, double y, int n) {
        int mask = DIGITS[n];
        if ((mask & 1) != 0) line(x-2,y-4,x+2,y-4,1,WHITE);
        if ((mask & 2) != 0) line(x+2,y-4,x+2,y,1,WHITE);
        if ((mask & 4) != 0) line(x+2,y,x+2,y+4,1,WHITE);
        if ((mask & 8) != 0) line(x-2,y+4,x+2,y+4,1,WHITE);
        if ((mask & 16) != 0) line(x-2,y,x-2,y+4,1,WHITE);
        if ((mask & 32) != 0) line(x-2,y-4,x-2,y,1,WHITE);
        if ((mask & 64) != 0) line(x-2,y,x+2,y,1,WHITE);
    }

    /** 用地平弦划分两个圆弓，保证任意滚转和大俯仰时均不会画出表盘。 */
    private void ball(double pitch) {
        double y = Math.max(-R, Math.min(R, pitch * 2));
        double angle = Math.asin(y / R);
        segment(Math.PI - angle, Math.PI * 2 + angle, y, 0xff21618b);
        segment(angle, Math.PI - angle, y, 0xff835337);
        // 主地平线和五度刻线按圆内有效宽度裁切，俯角用分段短线区别仰角。
        for (int degree = -90; degree <= 90; degree += 5) {
            double dy = (pitch - degree) * 2;
            if (Math.abs(dy) >= R - 2) continue;
            double half = Math.sqrt((R - 2) * (R - 2) - dy * dy);
            if (degree == 0) {
                line(-half, dy, half, dy, 2.2, WHITE);
                continue;
            }
            boolean major = degree % 10 == 0;
            double width = Math.min(major ? 20 : 9, half);
            double gap = degree < 0 ? 4 : 0;
            if (width <= gap) continue;
            for (int side = -1; side <= 1; side += 2) {
                line(side * gap, dy, side * width, dy, major ? 1.8 : 1.2, WHITE);
                if (major && Math.abs(dy) < 52) {
                    line(side * width, dy, side * width, dy + Math.signum(degree) * 3, 1.6, WHITE);
                }
            }
        }
    }

    /** 固定标尺、翼尖和中央瞄准点永远水平。 */
    private void bezel(boolean square) {
        for (int tick : TICKS) {
            double a = Math.toRadians(tick);
            double x = Math.sin(a), y = -Math.cos(a);
            boolean major = tick % 30 == 0;
            double inner = major ? 65 : 69;
            if (square) line((inner-1)*x, (inner-1)*y, 76*x, 76*y, major ? 4 : 3, INK);
            line(inner*x, inner*y, 75*x, 75*y, major ? 2.4 : 1.4, WHITE);
        }
        // 深边在亮色天区和白色刻线上保持机翼剪影清楚。
        for (int pass = 0; pass < 2; pass++) {
            int color = pass == 0 ? INK : AMBER;
            double stroke = pass == 0 ? 7 : 3.5;
            for (int side = -1; side <= 1; side += 2) {
                line(51*side, 0, 25*side, 0, stroke, color);
                line(26*side, -1, 26*side, 9, stroke, color);
                line(14*side, 7, 0, 0, stroke, color);
            }
        }
        disc(4, INK);
        disc(2.2, AMBER);
    }

    /** 绘制圆弓的三角扇，弦中点和弧线都在同一圆内。 */
    private void segment(double start, double end, double y, int color) {
        int count = (int)Math.ceil((end - start) * 16);
        double x0 = R * Math.cos(start), y0 = y;
        for (int i = 1; i <= count; i++) {
            double a = start + (end - start) * i / count;
            double x1 = R * Math.cos(a), y1 = R * Math.sin(a);
            tri(color, 0, y, x0, y0, x1, y1);
            x0 = x1;
            y0 = y1;
        }
    }

    /** 实心圆。 */
    private void disc(double radius, int color) {
        int count = radius > 5 ? 96 : 16;
        double x = radius, y = 0;
        for (int i = 1; i <= count; i++) {
            double a = Math.PI * 2 * i / count;
            double nx = radius * Math.cos(a), ny = radius * Math.sin(a);
            tri(color, 0, 0, x, y, nx, ny);
            x = nx;
            y = ny;
        }
    }

    /** 线段用有宽度的矩形绘制，不依赖显卡支持的线宽。 */
    private void line(double x, double y, double u, double v, double width, int color) {
        double length = Math.hypot(u - x, v - y);
        if (length < 1.0e-6) return;
        double k = width * 0.5 / length;
        double dx = (v - y) * k, dy = (x - u) * k;
        tri(color, x+dx,y+dy, u+dx,v+dy, u-dx,v-dy);
        tri(color, x+dx,y+dy, u-dx,v-dy, x-dx,y-dy);
    }

    /** GUI 投影翻转 Y 轴，统一为屏幕逆时针绕序，保持默认背面剔除。 */
    private void tri(int color, double x, double y, double u, double v, double a, double b) {
        if ((u-x)*(b-y) > (v-y)*(a-x)) {
            double t = a; a = u; u = t;
            t = b; b = v; v = t;
        }
        surface.triangle(color, x*cos-y*sin, x*sin+y*cos, u*cos-v*sin, u*sin+v*cos, a*cos-b*sin, a*sin+b*cos);
    }
}
