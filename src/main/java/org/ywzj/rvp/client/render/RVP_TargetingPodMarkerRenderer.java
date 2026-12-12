package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.client.gui.RVP_HitlReticleRenderer;
import org.ywzj.rvp.client.state.RVP_ClientMarkedBlockState;
import org.ywzj.rvp.client.state.RVP_ClientIff;
import org.ywzj.rvp.client.state.RVP_ClientTacticalRevealState;
import org.ywzj.rvp.network.S2CMarkedBlockSync;
import org.ywzj.rvp.network.S2CTacticalRevealSnapshot;
import org.ywzj.rvp.targeting.RVP_MarkedTargetManager;
import org.ywzj.vehicle.client.render.util.GuiHelper;
import org.ywzj.vehicle.util.VectorUtil;

import java.util.HashSet;
import java.util.List;

/**
 * 目标指示吊舱标记渲染器：
 * <ul>
 *   <li>友方常显蓝色正三角，已发现的敌方为红色倒三角，中立目标为白色倒三角。</li>
 *   <li>方块标记红圈及标记者名称。</li>
 * </ul>
 */
public final class RVP_TargetingPodMarkerRenderer {

    private static final int COLOR_FRIENDLY = 0xFF2B6CFF;
    private static final int COLOR_HOSTILE   = 0xFFFF2B2B;
    private static final int COLOR_NEUTRAL   = 0xFFFFFFFF;
    private static final int COLOR_BLOCK_RING = 0xFFFF2B2B;

    private RVP_TargetingPodMarkerRenderer() {}

    /** 将实体和方块位置投影到由 RVP_OverlayRegistry 注册的 HUD 图层。 */
    public static void renderOverlay(GuiGraphics gg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return;
        }
        if (mc.options.hideGui) {
            return;
        }
        ResourceLocation dim = mc.level.dimension().location();
        renderEntityMarkers(gg, mc, dim);
        List<S2CMarkedBlockSync.MarkedBlockEntry> blocks =
                RVP_ClientMarkedBlockState.getMarkedBlocks(dim);
        if (blocks.isEmpty()) {
            return;
        }
        Vec3 cameraPos = mc.gameRenderer.getMainCamera().getPosition();

        for (S2CMarkedBlockSync.MarkedBlockEntry block : blocks) {
            Vec3 worldPos = new Vec3(block.x(), block.y(), block.z());
            double dist = cameraPos.distanceTo(worldPos);
            if (dist > 1024.0) {
                continue;
            }
            Vec3 screenPos = VectorUtil.worldToScreen(worldPos);
            if (screenPos.z <= 0) {
                continue;
            }

            // 红圈（固定像素半径，参考 GPS 炸弹）
            PoseStack pose = gg.pose();
            pose.pushPose();
            pose.translate(screenPos.x, screenPos.y, 0);
            GuiHelper.drawCircle(pose, 0, 0, 6, COLOR_BLOCK_RING, 0.05f, 0f, 1f);
            pose.popPose();

            // 玩家名（红圈下方）
            String markerName = block.markerName();
            if (markerName != null && !markerName.isEmpty()) {
                int textWidth = mc.font.width(markerName);
                gg.drawString(mc.font, markerName,
                        (int) (screenPos.x - textWidth / 2f),
                        (int) (screenPos.y + 10),
                        0xFFFF4444, true);
            }
        }
    }

    private static void renderEntityMarkers(GuiGraphics gg, Minecraft mc, ResourceLocation dim) {
        if (mc.player.isSpectator()) {
            return;
        }
        float scale = RVP_HitlReticleRenderer.scale(gg);
        var drawn = new HashSet<Integer>();
        Entity own = RVP_MarkedTargetManager.markerTarget(mc.player);
        for (Entity entity : RVP_ClientTacticalRevealState.getFriendlyTargets()) {
            Entity target = RVP_MarkedTargetManager.markerTarget(entity);
            if (target != own && target.isAlive() && drawn.add(target.getId())) {
                drawProjectedMarker(gg, markerPosition(mc, target), scale, RVP_MarkedTargetManager.IFF_FRIENDLY);
            }
        }
        for (S2CTacticalRevealSnapshot.MarkedEntry entry : RVP_ClientTacticalRevealState.getMarkedEntries(dim)) {
            Entity entity = mc.level.getEntity(entry.entityId());
            Entity target = entity == null ? null : RVP_MarkedTargetManager.markerTarget(entity);
            if (target == own || (target != null && !target.isAlive())
                    || !drawn.add(target == null ? entry.entityId() : target.getId())) {
                continue;
            }
            // 乘坐关系在两次快照之间变动时，局内仍尊重服务端标记自带的关系。
            int iff = !RVP_ClientIff.managed() && target != null && target != entity
                    ? RVP_MarkedTargetManager.classifyIff(mc.player, target) : entry.iffType();
            drawProjectedMarker(gg, target == null ? entry.pos() : markerPosition(mc, target), scale, iff);
        }
    }

    private static Vec3 markerPosition(Minecraft mc, Entity entity) {
        return entity.getPosition(mc.getFrameTime()).add(0, entity.getBoundingBox().maxY - entity.getY() + 0.8, 0);
    }

    private static void drawProjectedMarker(GuiGraphics gg, Vec3 markerPos, float scale, int iffType) {
        Vec3 screenPos = VectorUtil.worldToScreen(markerPos);
        if (screenPos.z > 0 && screenPos.x >= 0 && screenPos.x < gg.guiWidth()
                && screenPos.y >= 0 && screenPos.y < gg.guiHeight()) {
            drawEntityMarker(gg, screenPos.x, screenPos.y, scale, iffType);
        }
    }

    /** 友方三角朝上，敌对和中立标记朝下。 */
    public static void drawEntityMarker(GuiGraphics gg, double x, double y, float scale, int iffType) {
        int color = iffToColor(iffType);
        PoseStack pose = gg.pose();
        pose.pushPose();
        pose.translate(x, y, 0);
        pose.scale(scale, scale, 1.0F);
        int height = 9;
        boolean upright = iffType == RVP_MarkedTargetManager.IFF_FRIENDLY;
        for (int row = -height; row < 0; row++) {
            int distanceFromTip = upright ? row + height + 1 : -row;
            int halfWidth = (distanceFromTip * 5 + height - 1) / height;
            gg.fill(-halfWidth, row, halfWidth, row + 1, color);
        }
        pose.popPose();
    }

    private static int iffToColor(int iffType) {
        return switch (iffType) {
            case RVP_MarkedTargetManager.IFF_FRIENDLY -> COLOR_FRIENDLY;
            case RVP_MarkedTargetManager.IFF_HOSTILE -> COLOR_HOSTILE;
            default -> COLOR_NEUTRAL;
        };
    }
}
