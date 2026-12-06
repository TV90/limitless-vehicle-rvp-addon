package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.client.gui.RVP_HitlReticleRenderer;
import org.ywzj.rvp.client.state.RVP_ClientMarkedBlockState;
import org.ywzj.rvp.client.state.RVP_ClientTacticalRevealState;
import org.ywzj.rvp.network.S2CMarkedBlockSync;
import org.ywzj.rvp.network.S2CTacticalRevealSnapshot;
import org.ywzj.vehicle.client.render.util.GuiHelper;
import org.ywzj.vehicle.util.VectorUtil;

import java.util.List;

/**
 * 目标指示吊舱标记渲染器：
 * <ul>
 *   <li>实体头顶倒三角，红色为敌对、白色为中立、蓝色为友方。</li>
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
        float scale = RVP_HitlReticleRenderer.scale(gg);
        for (S2CTacticalRevealSnapshot.MarkedEntry entry : RVP_ClientTacticalRevealState.getMarkedEntries(dim)) {
            Entity entity = mc.level.getEntity(entry.entityId());
            if (entity != null && !entity.isAlive()) {
                continue;
            }
            // 就近追踪时使用插值坐标，超出客户端实体追踪范围时使用服务端头顶坐标。
            Vec3 markerPos = entity == null ? entry.pos()
                    : entity.getPosition(mc.getFrameTime()).add(0, entity.getBoundingBox().maxY - entity.getY() + 0.8, 0);
            Vec3 screenPos = VectorUtil.worldToScreen(markerPos);
            if (screenPos.z <= 0 || screenPos.x < 0 || screenPos.x >= gg.guiWidth()
                    || screenPos.y < 0 || screenPos.y >= gg.guiHeight()) {
                continue;
            }
            drawEntityMarker(gg, screenPos.x, screenPos.y, scale, entry.iffType());
        }
    }

    /** 固定按视口缩放的倒三角，顶点指向标记位置。 */
    public static void drawEntityMarker(GuiGraphics gg, double x, double y, float scale, int iffType) {
        int color = iffToColor(iffType);
        PoseStack pose = gg.pose();
        pose.pushPose();
        pose.translate(x, y, 0);
        pose.scale(scale, scale, 1.0F);
        for (int row = -6; row < 0; row++) {
            int halfWidth = -row;
            gg.fill(-halfWidth, row, halfWidth, row + 1, color);
        }
        pose.popPose();
    }

    private static int iffToColor(int iffType) {
        return switch (iffType) {
            case 0 -> COLOR_FRIENDLY;
            case 1 -> COLOR_HOSTILE;
            default -> COLOR_NEUTRAL;
        };
    }
}
