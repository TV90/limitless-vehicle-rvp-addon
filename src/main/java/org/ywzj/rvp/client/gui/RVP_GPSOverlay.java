package org.ywzj.rvp.client.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.client.state.RVP_ClientGPSState;
import org.ywzj.rvp.client.state.RVP_AircraftMark;
import org.ywzj.rvp.client.state.RVP_ClientGPSUtil;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.client.render.util.Color;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;

import java.util.ArrayList;
import java.util.List;

/** GPS 炸弹目标标记；由 {@link RVP_OverlayRegistry} 注册在 CHAT_PANEL 之下，和本体 HUD 同层。 */
public class RVP_GPSOverlay {

    private static final int PREVIEW_RADIUS = 10;
    private static final int TARGET_RADIUS = 12;
    private static final int ARMED_RADIUS = 14;
    private static final int MARKER_STROKE = 2;
    /** 个人地点在飞行视角和地图上共用的暗红色。 */
    private static final int PERSONAL_COLOR = 0xFFB32D2D;

    public static void render(GuiGraphics gg) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            return;
        }
        if (mc.options.hideGui) {
            return;
        }

        // 个人标记独立于武器和装订状态，沿用 GPS 的屏幕投影、尺寸和四角绘制。
        Vec3 personal = RVP_AircraftMark.INSTANCE.position(player.level().dimension().location());
        if (personal != null && RVP_AircraftMark.INSTANCE.inAircraftView()
                && LocalVehiclePlayer.instance.viewType != LocalVehiclePlayer.ViewType.SCOPE) {
            Vec3 screen = VectorUtil.worldToScreen(personal);
            if (screen.z > 0) drawPersonalMarker(gg, screen, RVP_HitlReticleRenderer.scale(gg));
        }
        if (!RVP_ClientGPSUtil.isGPSBombSelected()) {
            return;
        }
        float markerScale = RVP_HitlReticleRenderer.scale(gg);
        Vec3 aimPos = RVP_ClientGPSUtil.raycastGPSTarget(mc);
        if (aimPos != null) {
            Vec3 screenAimPos = VectorUtil.worldToScreen(aimPos);
            if (screenAimPos.z > 0) {
                drawGpsMarker(gg, screenAimPos, PREVIEW_RADIUS, markerScale, Color.WHITE, MARKER_STROKE);
            }
        }
        if (!RVP_ClientGPSState.isActive()) {
            return;
        }
        ResourceLocation currentDim = player.level().dimension().location();
        List<RVP_ClientGPSState.Point> points = RVP_ClientGPSState.getPointsForDimension(currentDim);
        if (points.isEmpty()) {
            return;
        }
        RVP_ClientGPSState.Point armedPoint = RVP_ClientGPSState.getArmedPoint();
        List<Vec3> inFlightTargets = collectInFlightBombTargets(mc, player);

        Vec3 armedWorldPos = null;
        Vec3 armedScreenPos = null;
        for (RVP_ClientGPSState.Point point : points) {
            Vec3 targetPos = point.pos();
            Vec3 screenPos = VectorUtil.worldToScreen(targetPos);
            if (screenPos.z <= 0) {
                continue;
            }

            boolean isNext = armedPoint != null && point.equals(armedPoint);
            int color = Color.WHITE;
            if (isNext) {
                color = Color.GREEN;
                armedWorldPos = targetPos;
                armedScreenPos = screenPos;
            } else if (isTargetedByInFlight(inFlightTargets, targetPos)) {
                color = Color.AMMO_WARNING;
            }

            drawGpsMarker(gg, screenPos, isNext ? ARMED_RADIUS : TARGET_RADIUS, markerScale, color, MARKER_STROKE);
        }

        if (armedWorldPos == null || armedScreenPos == null) {
            return;
        }

        double dist = player.position().distanceTo(armedWorldPos);
        int bx = (int) Math.floor(armedWorldPos.x);
        int by = (int) Math.floor(armedWorldPos.y);
        int bz = (int) Math.floor(armedWorldPos.z);
        Component line1 = Component.translatable("overlay.ywzj_rvp.gps.target", RVP_ClientGPSUtil.currentPointTag(), (int) dist);
        Component line2 = Component.translatable("overlay.ywzj_rvp.gps.coords", bx, by, bz);
        Component line3 = Component.translatable("overlay.ywzj_rvp.gps.mode", RVP_ClientGPSUtil.currentModeTag(), RVP_ClientGPSState.getPointCount());

        Font font = mc.font;
        int w1 = font.width(line1);
        int w2 = font.width(line2);
        int w3 = font.width(line3);
        int labelY = (int) (armedScreenPos.y + Math.max(12, ARMED_RADIUS * markerScale + 4));
        gg.drawString(font, line1, (int) (armedScreenPos.x - w1 / 2f), labelY, Color.GREEN, true);
        gg.drawString(font, line2, (int) (armedScreenPos.x - w2 / 2f), labelY + 10, Color.GREEN, true);
        gg.drawString(font, line3, (int) (armedScreenPos.x - w3 / 2f), labelY + 20, Color.GREEN, true);
    }

    /** 复用半径 10 的小框，个人点不附加文字。 */
    public static void drawPersonalMarker(GuiGraphics gg, Vec3 screen, float scale) {
        drawGpsMarker(gg, screen, PREVIEW_RADIUS, scale, PERSONAL_COLOR, 3);
    }

    /** 四条角框留出目标视野，中心点指示实际坐标。 */
    private static void drawGpsMarker(GuiGraphics gg, Vec3 screenPos, int radius, float scale, int color, int stroke) {
        int corner = radius / 2;
        PoseStack pose = gg.pose();
        pose.pushPose();
        pose.translate(screenPos.x, screenPos.y, 0);
        pose.scale(scale, scale, 1.0F);
        for (int sign = -1; sign <= 1; sign += 2) {
            int edge = sign < 0 ? -radius : radius - stroke;
            gg.fill(-radius, edge, -radius + corner, edge + stroke, color);
            gg.fill(radius - corner, edge, radius, edge + stroke, color);
            gg.fill(edge, -radius, edge + stroke, -radius + corner, color);
            gg.fill(edge, radius - corner, edge + stroke, radius, color);
        }
        gg.fill(-1, -1, 1, 1, color);
        pose.popPose();
    }

    private static List<Vec3> collectInFlightBombTargets(Minecraft mc, LocalPlayer player) {
        if (mc.level == null) {
            return List.of();
        }
        List<Vec3> targets = new ArrayList<>();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof RVP_BaseBullet bullet)) {
                continue;
            }
            if (bullet.getWeaponKind() != RVP_EnumWeaponKind.BOMB) {
                continue;
            }
            if (bullet.getOwner() != player) {
                continue;
            }
            if (!isGPSAmmo(bullet)) {
                continue;
            }
            Vec3 target = bullet.getTargetPos();
            if (target == null) {
                target = bullet.getLastGuidancePos();
            }
            if (target == null) {
                continue;
            }
            targets.add(target);
        }
        return targets;
    }

    private static boolean isTargetedByInFlight(List<Vec3> targets, Vec3 point) {
        if (targets.isEmpty()) {
            return false;
        }
        for (Vec3 target : targets) {
            if (target.distanceToSqr(point) <= 9.0) {
                return true;
            }
        }
        return false;
    }

    private static boolean isGPSAmmo(RVP_BaseBullet bullet) {
        ResourceLocation weaponId = bullet.getWeaponId();
        if (weaponId == null) {
            return false;
        }
        return CommonAssetsManager.vehicleWeaponManager().getIndex(weaponId)
                .map(index -> index.data() instanceof RVP_WeaponData weaponData
                        && weaponData.usesGuidanceType(RVP_EnumGuidanceType.GPS))
                .orElse(false);
    }
}
