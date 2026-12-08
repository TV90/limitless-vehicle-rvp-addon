package org.ywzj.rvp.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.client.state.RVP_ClientHmdState;
import org.ywzj.vehicle.client.render.util.Color;
import org.ywzj.vehicle.client.render.util.GuiHelper;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.function.Function;

public class RVP_HmdOverlay {

    private static final int COLOR_GREEN = Color.GREEN;
    private static final int COLOR_RED = 0xFFFF2B2B;
    private static final int COLOR_WHITE = 0xFFFFFFFF;
    private static final int CROSS_HALF = 8;
    /** 锁定十字相对原尺寸的缩放。 */
    private static final float LOCKED_CROSS_SCALE = 0.7f;
    /** 对地四角框整框边长：伺服前 22px，锁定后 12px（固定像素，不随视场投影放大）。 */
    private static final int GROUND_BRACKET_MAX_SIDE = 22;
    private static final int GROUND_BRACKET_LOCKED_SIDE = 12;
    /** 开镜捕获锥的圆周采样数，用于计算投影后的外接框。 */
    private static final int GROUND_SCAN_EDGE_SAMPLES = 16;
    /** 范围框略淡于表示截获进度的中央四角框。 */
    private static final int GROUND_SCAN_FRAME_COLOR = 0xBFFFFFFF;
    /** 对空 IR 捕获弧半径：伺服前 15px，dwell 满时 11px（初始半径维持旧固定值 15，不放大）。 */
    private static final int AIR_ARC_MAX_RADIUS = 15;
    private static final int AIR_ARC_LOCKED_RADIUS = 11;
    private static final Component IR_ACQUIRING =
            Component.translatable("message.ywzj_rvp.hmd.ir_acquiring");

    private RVP_HmdOverlay() {}

    public static void render(GuiGraphics guiGraphics) {
        RVP_ClientHmdState state = RVP_ClientHmdState.getInstance();
        if (!state.isHmdMode()) return;
        Minecraft mc = Minecraft.getInstance();
        if (state.isRadarHmd()) {
            renderRadarHmd(guiGraphics, mc, state);
        }
        // 雷达与 IR 是可并存的两条 HMD 通道；分别绘制，禁止用 else-if 再次制造视觉互斥。
        if (state.isIrHmd()) {
            if (state.isGroundIr()) {
                renderGroundIr(guiGraphics, mc, state);
            } else if (state.isMixedIr()) {
                renderMixedIr(guiGraphics, mc, state);
            } else {
                renderAirIr(guiGraphics, mc, state);
            }
        }
        // EO 头瞄（光电）：样式与雷达头瞄一致（同款捕获框），与雷达/IR 通道互不排斥。
        if (state.isEoHmd()) {
            renderEoHmd(guiGraphics, mc);
        }
    }

    // ==================== RADAR HMD ====================

    private static void renderRadarHmd(GuiGraphics guiGraphics, Minecraft mc, RVP_ClientHmdState state) {
        boolean warning = state.isWarning();
        int cx, cy;
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (weaponUnit == null) return;
        var radarUnit = state.getRadarHmdUnit(weaponUnit);

        // 观瞄模式：屏幕中心，非观瞄：跟随头盔方向（同 IR HMD 逻辑）
        boolean isScope = LocalVehiclePlayer.instance.viewType == LocalVehiclePlayer.ViewType.SCOPE;
        if (isScope && !state.isRadarOnlyAcm(radarUnit)) {
            cx = mc.getWindow().getGuiScaledWidth() / 2;
            cy = mc.getWindow().getGuiScaledHeight() / 2;
        } else {
            Camera camera = mc.gameRenderer.getMainCamera();
            Vec3 hit = projectWorldPos(mc, camera.getPosition(), state.resolveRadarAimDir(weaponUnit, radarUnit));
            if (hit == null) return;
            cx = (int) hit.x;
            cy = (int) hit.y;
        }

        double fov = mc.options.fov().get();
        double tan = Math.tan(Math.toRadians(fov / 2.0));
        if (tan <= 0) return;
        int boxHalf = (int) (Math.tan(Math.toRadians(RVP_ClientHmdState.RADAR_HMD_HALF_FOV_DEG)) / tan * cy * 1.1);
        if (boxHalf < 8) boxHalf = 8;
        int left = cx - boxHalf, right = cx + boxHalf, top = cy - boxHalf, bottom = cy + boxHalf;
        boolean visible = (System.currentTimeMillis() % 700) < 350;
        int base = warning ? COLOR_RED : COLOR_GREEN;
        int color = visible ? base : (base & 0x00FFFFFF) | 0x02000000;
        drawCornerBox(guiGraphics, left, right, top, bottom, color);
    }

    // ==================== EO HMD（光电，样式同雷达头瞄） ====================

    /**
     * EO 头瞄渲染：与雷达头瞄同款绿色捕获框（观瞄钉屏幕中心，非观瞄沿平滑头瞄方向投射）。
     * 无雷达扇形/扫描航迹/NCTR——光电无探测表，纯视场轮廓捕获。
     */
    private static void renderEoHmd(GuiGraphics guiGraphics, Minecraft mc) {
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (weaponUnit == null) return;
        int cx, cy;
        boolean isScope = LocalVehiclePlayer.instance.viewType == LocalVehiclePlayer.ViewType.SCOPE;
        if (isScope) {
            cx = mc.getWindow().getGuiScaledWidth() / 2;
            cy = mc.getWindow().getGuiScaledHeight() / 2;
        } else {
            Camera camera = mc.gameRenderer.getMainCamera();
            Vec3 dir = VectorUtil.rotToVec(
                    RVP_ClientHmdState.getInstance().getSmoothPitch(),
                    RVP_ClientHmdState.getInstance().getSmoothYaw()).normalize();
            Vec3 hit = projectWorldPos(mc, camera.getPosition(), dir);
            if (hit == null) return;
            cx = (int) hit.x;
            cy = (int) hit.y;
        }
        double tan = getTanFov(mc);
        if (tan <= 0) return;
        int boxHalf = (int) (Math.tan(Math.toRadians(RVP_ClientHmdState.RADAR_HMD_HALF_FOV_DEG)) / tan * cy * 1.1);
        if (boxHalf < 8) boxHalf = 8;
        boolean visible = (System.currentTimeMillis() % 700) < 350;
        int color = visible ? COLOR_GREEN : (COLOR_GREEN & 0x00FFFFFF) | 0x02000000;
        drawCornerBox(guiGraphics, cx - boxHalf, cx + boxHalf, cy - boxHalf, cy + boxHalf, color);
    }

    // ==================== IR HMD（对地）====================

    private static void renderGroundIr(GuiGraphics guiGraphics, Minecraft mc, RVP_ClientHmdState state) {
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (weaponUnit == null) return;
        // 调用本项目 HMD 状态读取 IR 通道自己的目标，避免雷达硬锁写入共享 WeaponUnit
        // 锁定字段后被误判为 IR 锁定。
        // 对地目标框和十字在 IR 正式锁定后显示。
        Entity locked = state.getIrArmedEntity();
        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 camPos = camera.getPosition();

        boolean isScope = LocalVehiclePlayer.instance.viewType == LocalVehiclePlayer.ViewType.SCOPE;

        Vec2 weaponRot = weaponUnit.worldRot();
        Vec3 refDir = VectorUtil.rotToVec(weaponRot.x, weaponRot.y).normalize();
        float guideHeadAngle = state.getIrGuideHeadMaxAngle();

        // 无大圈，仅计算离轴角
        float hmdPitch = state.getIrSmoothPitch(), hmdYaw = state.getIrSmoothYaw();
        Vec3 hmdDir = VectorUtil.rotToVec(hmdPitch, hmdYaw).normalize();
        double hmdAngle = Math.toDegrees(Math.acos(
                Math.max(-1.0, Math.min(1.0, refDir.dot(hmdDir)))));
        boolean outOfLimit = hmdAngle > guideHeadAngle;

        // 角度钳制
        Vec3 finalDir = hmdDir;
        if (outOfLimit && hmdAngle > 0.1) {
            Vec2 refRot = VectorUtil.vecToRot(refDir);
            float dp = hmdPitch - refRot.x, dy = hmdYaw - refRot.y;
            double dist = Math.sqrt(dp * dp + dy * dy);
            if (dist > 0.01) {
                double scale = guideHeadAngle / dist;
                finalDir = VectorUtil.rotToVec(
                        refRot.x + dp * (float) scale,
                        refRot.y + dy * (float) scale).normalize();
            }
        }

        // 超出离轴角时红色闪烁，否则白色
        boolean visible = (System.currentTimeMillis() % 700) < 350;
        int frameColor;
        if (outOfLimit) {
            frameColor = visible ? COLOR_RED : (COLOR_RED & 0x00FFFFFF) | 0x02000000;
        } else {
            frameColor = visible ? COLOR_WHITE : (COLOR_WHITE & 0x00FFFFFF) | 0x02000000;
        }

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        int labelX = Integer.MIN_VALUE;
        int labelY = 0;

        if (locked != null && locked.isAlive()) {
            // 锁定 → 框+十字在目标上
            // [RVP] §46：HMD 锁定框与火控/制导点同源（最大 OBB 中心，非载具回退 AABB 中心）
            Vec3 screen = VectorUtil.worldToScreen(
                    org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(locked));
            if (screen.z > 0) {
                int tx = (int) screen.x, ty = (int) screen.y;
                int boxHalf = bracketHalf(state.getIrBracketScale());
                drawCornerBox(guiGraphics, tx - boxHalf, tx + boxHalf, ty - boxHalf, ty + boxHalf, frameColor);
                int crossHalf = Math.max(2, Math.round(CROSS_HALF * LOCKED_CROSS_SCALE));
                guiGraphics.fill(tx - crossHalf, ty, tx + crossHalf + 1, ty + 1, frameColor);
                guiGraphics.fill(tx, ty - crossHalf, tx + 1, ty + crossHalf + 1, frameColor);
            }
        } else {
            // 未锁定：观瞄在屏幕中心，非观瞄跟随 HMD 方向（钳制后）
            int hx, hy;
            if (isScope) {
                // 使用开镜扫描读取的武器站朝向和捕获全角，并沿用本体当前画面投影。
                Rect2i scanFrame = projectGroundIrScanFrame(camPos, weaponUnit.worldVec(), state.getIrSeekerFov(),
                        guiGraphics.guiWidth(), guiGraphics.guiHeight(), VectorUtil::worldToScreen);
                if (scanFrame != null) {
                    drawCornerBox(guiGraphics, scanFrame.getX(), scanFrame.getX() + scanFrame.getWidth(),
                            scanFrame.getY(), scanFrame.getY() + scanFrame.getHeight(), GROUND_SCAN_FRAME_COLOR);
                }
                hx = mc.getWindow().getGuiScaledWidth() / 2;
                hy = mc.getWindow().getGuiScaledHeight() / 2;
            } else {
                Vec3 finalPos = projectWorldPos(mc, camPos, finalDir);
                if (finalPos == null) { RenderSystem.disableBlend(); return; }
                hx = (int) finalPos.x;
                hy = (int) finalPos.y;
            }

            int boxHalf = bracketHalf(state.getIrBracketScale());
            int color = outOfLimit
                    ? (visible ? COLOR_RED : (COLOR_RED & 0x00FFFFFF) | 0x02000000)
                    : (visible ? COLOR_WHITE : (COLOR_WHITE & 0x00FFFFFF) | 0x02000000);
            drawCornerBox(guiGraphics, hx - boxHalf, hx + boxHalf, hy - boxHalf, hy + boxHalf, color);
            if (state.getIrTrackingEntity() != null) {
                // 追踪期（已捕获、未锁定）：框下显示「截获中」，armed 后由锁定框取代。
                labelX = hx;
                labelY = hy + boxHalf;
            }
        }
        RenderSystem.disableBlend();
        if (labelX != Integer.MIN_VALUE) {
            drawAcquiringLabel(guiGraphics, labelX, labelY);
        }
    }

    /** 在镜头原点投影捕获锥边缘，只表现弹轴方向和扫描角，沿用当前开镜倍率。 */
    @Nullable
    static Rect2i projectGroundIrScanFrame(Vec3 cameraPos, Vec3 scanAxis, float fullFov,
                                          int width, int height, Function<Vec3, Vec3> project) {
        double halfFov = Math.toRadians(fullFov * 0.5);
        Vec3 axis = scanAxis.normalize();
        if (!(halfFov > 0.0 && halfFov < Math.PI / 2.0) || axis.lengthSqr() == 0.0) return null;

        // 取垂直于弹轴的两个方向，高俯仰时换用另一参考向量。
        Vec3 reference = Math.abs(axis.y) < 0.99 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 horizontal = axis.cross(reference).normalize();
        Vec3 vertical = horizontal.cross(axis);
        double distance = 128.0;
        double radius = distance * Math.tan(halfFov);
        Vec3 center = cameraPos.add(axis.scale(distance));

        double left = Double.POSITIVE_INFINITY, top = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY, bottom = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < GROUND_SCAN_EDGE_SAMPLES; i++) {
            double angle = 2.0 * Math.PI * i / GROUND_SCAN_EDGE_SAMPLES;
            Vec3 edge = center.add(horizontal.scale(radius * Math.cos(angle)))
                    .add(vertical.scale(radius * Math.sin(angle)));
            Vec3 screen = project.apply(edge);
            if (!(screen.z > 0.0) || !Double.isFinite(screen.x) || !Double.isFinite(screen.y)) return null;
            left = Math.min(left, screen.x);
            right = Math.max(right, screen.x);
            top = Math.min(top, screen.y);
            bottom = Math.max(bottom, screen.y);
        }

        // 超出视口的边界仍留在屏幕外，并限制极端投影值，避免像素坐标溢出。
        int x0 = Mth.floor(Mth.clamp(left, -width, 2.0 * width));
        int x1 = Mth.ceil(Mth.clamp(right, -width, 2.0 * width));
        int y0 = Mth.floor(Mth.clamp(top, -height, 2.0 * height));
        int y1 = Mth.ceil(Mth.clamp(bottom, -height, 2.0 * height));
        if (x0 >= width || x1 <= 0 || y0 >= height || y1 <= 0) return null;
        return new Rect2i(x0, y0, x1 - x0, y1 - y0);
    }

    // ==================== IR HMD（对空）====================

    private static void renderAirIr(GuiGraphics guiGraphics, Minecraft mc, RVP_ClientHmdState state) {
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        // 调用本项目 HMD 状态判断 IR 通道是否已锁定；雷达通道独立持锁时仍应保留 IR 捕获圈。
        // [RVP] 2026-10-21（方案 D2）：捕获弧只在"未 armed"时画——hasLock 但未 armed
        //（追踪期）仍保留捕获弧；armed 后才让位给红圈。
        if (weaponUnit == null || (state.hasLock() && state.getIrArmedEntity() != null)) return;

        Camera camera = mc.gameRenderer.getMainCamera();
        Vec3 camPos = camera.getPosition();
        Vec2 weaponRot = weaponUnit.worldRot();
        Vec3 weaponDir = VectorUtil.rotToVec(weaponRot.x, weaponRot.y).normalize();

        float hmdPitch = state.getIrSmoothPitch(), hmdYaw = state.getIrSmoothYaw();
        Vec3 hmdDir = VectorUtil.rotToVec(hmdPitch, hmdYaw).normalize();

        float limit = state.getIrGuideHeadMaxAngle();
        double dot = Math.max(-1.0, Math.min(1.0, weaponDir.dot(hmdDir)));
        double angleDeg = Math.toDegrees(Math.acos(dot));
        if (angleDeg > limit && angleDeg > 0.1) {
            float dp = hmdPitch - weaponRot.x, dy = hmdYaw - weaponRot.y;
            double d = Math.sqrt(dp * dp + dy * dy);
            if (d > 0.01) {
                double s = limit / d;
                hmdPitch = weaponRot.x + dp * (float) s;
                hmdYaw   = weaponRot.y + dy * (float) s;
            }
        }

        // [RVP] 观瞄模式下头瞄圈钉在屏幕中心，与对地 IR（renderGroundIr）保持一致：
        // 开镜时视角中心即武器站指向，若继续跟随头瞄方向，会因 SMOOTH_FACTOR 平滑滞后
        // 而偏离屏幕中心，导致对空/对地弹的头瞄位置观感不一致。
        boolean isScope = LocalVehiclePlayer.instance.viewType == LocalVehiclePlayer.ViewType.SCOPE;
        int hx, hy;
        if (isScope) {
            hx = mc.getWindow().getGuiScaledWidth() / 2;
            hy = mc.getWindow().getGuiScaledHeight() / 2;
        } else {
            Vec3 pos = projectWorldPos(mc, camPos, VectorUtil.rotToVec(hmdPitch, hmdYaw).normalize());
            if (pos == null) return;
            hx = (int) pos.x;
            hy = (int) pos.y;
        }
        boolean visible = (System.currentTimeMillis() % 700) < 350;
        int color = visible ? COLOR_WHITE : (COLOR_WHITE & 0x00FFFFFF) | 0x02000000;
        int arcRadius = airArcRadius(state.getIrBracketScale());
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        GuiHelper.drawArc(guiGraphics, hx, hy, arcRadius, 0.5f, 0f, 1f, color);
        RenderSystem.disableBlend();
        if (state.getIrTrackingEntity() != null) {
            // 追踪期（已捕获、未锁定）：捕获弧下显示「截获中」；标签随弧半径收缩上移。
            drawAcquiringLabel(guiGraphics, hx, hy + arcRadius + 1);
        }
    }

    /** A mixed altitude envelope has no preferred air/ground presentation before acquisition. */
    private static void renderMixedIr(GuiGraphics guiGraphics, Minecraft mc, RVP_ClientHmdState state) {
        renderAirIr(guiGraphics, mc, state);
    }

    /** 机轴红外弹沿用对地四角框，捕获状态来自发射前红外跟踪器。 */
    static void renderBoresightGroundIr(GuiGraphics graphics, WeaponUnit station) {
        RVP_ClientHmdState state = RVP_ClientHmdState.getInstance();
        Entity locked = state.getIrArmedEntity();
        boolean armed = locked != null && locked.isAlive();
        // 调用与对地头瞄框相同的目标瞄准点，有锁时框跟目标走。
        Vec3 point = armed
                ? org.ywzj.rvp.util.RVP_AimPointResolver.resolveLargestObbCenter(locked)
                : station.worldPivotPosition().add(station.worldVec().scale(256));
        Vec3 screen = VectorUtil.worldToScreen(point);
        if (screen == null || screen.z <= 0 || !Double.isFinite(screen.x) || !Double.isFinite(screen.y)) return;
        int x = (int) screen.x;
        int y = (int) screen.y;
        int half = armed ? GROUND_BRACKET_LOCKED_SIDE / 2 : bracketHalf(state.getIrBracketScale());
        drawCornerBox(graphics, x - half, x + half, y - half, y + half, COLOR_WHITE);
        if (armed) {
            int cross = Math.max(2, Math.round(CROSS_HALF * LOCKED_CROSS_SCALE));
            graphics.fill(x - cross, y, x + cross + 1, y + 1, COLOR_WHITE);
            graphics.fill(x, y - cross, x + 1, y + cross + 1, COLOR_WHITE);
        } else if (state.getIrTrackingEntity() != null) {
            drawAcquiringLabel(graphics, x, y + half);
        }
    }

    // ==================== 通用 ====================

    private static void drawCornerBox(GuiGraphics gg, int left, int right, int top, int bottom, int color) {
        int cl = Math.max(4, Math.min(right - left, bottom - top) / 4);
        gg.fill(left, top, left + cl, top + 1, color);
        gg.fill(left, top, left + 1, top + cl, color);
        gg.fill(right - cl, top, right, top + 1, color);
        gg.fill(right - 1, top, right, top + cl, color);
        gg.fill(left, bottom - 1, left + cl, bottom, color);
        gg.fill(left, bottom - cl, left + 1, bottom, color);
        gg.fill(right - cl, bottom - 1, right, bottom, color);
        gg.fill(right - 1, bottom - cl, right, bottom, color);
    }

    /** IR 头瞄框下方的「截获中」文案（居中，带阴影）。 */
    private static void drawAcquiringLabel(GuiGraphics guiGraphics, int cx, int bottomY) {
        Minecraft mc = Minecraft.getInstance();
        int width = mc.font.width(IR_ACQUIRING);
        guiGraphics.drawString(mc.font, IR_ACQUIRING, cx - width / 2, bottomY + 3, COLOR_WHITE, true);
    }

    /** 四角框半宽：把平滑缩放映射到固定整框边长 22px → 12px。 */
    private static int bracketHalf(float bracketScale) {
        float t = Mth.clamp((bracketScale - RVP_ClientHmdState.IR_BRACKET_LOCKED_SCALE)
                / (RVP_ClientHmdState.IR_BRACKET_MAX_SCALE - RVP_ClientHmdState.IR_BRACKET_LOCKED_SCALE),
                0f, 1f);
        return Math.round(Mth.lerp(t, GROUND_BRACKET_LOCKED_SIDE, GROUND_BRACKET_MAX_SIDE) / 2f);
    }

    /** 对空捕获弧半径：与地面四角框共用同一 dwell 平滑进度，锁上过程中从 15px 收缩到 11px。 */
    private static int airArcRadius(float bracketScale) {
        float t = Mth.clamp((bracketScale - RVP_ClientHmdState.IR_BRACKET_LOCKED_SCALE)
                / (RVP_ClientHmdState.IR_BRACKET_MAX_SCALE - RVP_ClientHmdState.IR_BRACKET_LOCKED_SCALE),
                0f, 1f);
        return Math.round(Mth.lerp(t, AIR_ARC_LOCKED_RADIUS, AIR_ARC_MAX_RADIUS));
    }

    private static double getTanFov(Minecraft mc) {
        return Math.tan(Math.toRadians(mc.options.fov().get() / 2.0));
    }

    private static Vec3 projectWorldPos(Minecraft mc, Vec3 origin, Vec3 dir) {
        Vec3 end = origin.add(dir.scale(128));
        Vec3 hit = VectorUtil.hitPosition(mc.player, origin, end);
        Vec3 screen = VectorUtil.worldToScreen(hit);
        return screen.z > 0 ? screen : null;
    }

    private static Vec3 projectToScreen(Minecraft mc, Camera camera, float pitch, float yaw) {
        return projectWorldPos(mc, camera.getPosition(),
                VectorUtil.rotToVec(pitch, yaw).normalize());
    }
}
