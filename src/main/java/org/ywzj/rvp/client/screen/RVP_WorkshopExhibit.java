package org.ywzj.rvp.client.screen;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.ywzj.rvp.client.render.RVP_RenderTypes;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.HashMap;
import java.util.Map;

/** 单个改装界面的展示位。独立的绑定姿态仅供 GUI 使用，不创建弹体实体或修改车载武器。 */
final class RVP_WorkshopExhibit {
    /** 切换共 300 毫秒；依次淡出、升起，避免两个模型表面同时写入深度。 */
    private static final long TRANSITION = 300;
    /** 自动旋转一周 18 秒。手动拖放后留出阅读铭文的时间。 */
    private static final float DEGREES_PER_MS = 360f / 18_000f;
    /** 每种展示使用独立实例，保持武器贴图和原始比例。 */
    private record Part(RVP_WorkshopPayloads.Rule rule, VehicleBedrockModel model, BakedModelInstance instance,
                        ResourceLocation texture, RVP_WorkshopPreview.Frame bounds) {}
    /** 取景采用同车展品的最大高度，换装不改变比例尺。 */
    private final Map<ResourceLocation, Part> parts = new HashMap<>();
    /** 资源与该辆车的显示 ID 绑定，不跨界面复用。 */
    private ResourceLocation vehicleId;
    private int revision = -1;
    private double height, radius;
    /** 当前显示和正在退出的展品。 */
    private Part current, leaving;
    /** 切换起点、上帧和恢复自转的本地时间，单位毫秒。 */
    private long changedAt, lastFrame, resumeAt;
    /** 当前与淡出模型各自的绕竖轴角度。 */
    private float yaw, previousYaw;
    /** 命中框使用与界面鼠标事件相同的 GUI 坐标。 */
    private float left, right, top, bottom;
    /** 按下时锁定本次拖动对象，指针移出细长模型后继续旋转。 */
    private boolean dragging;

    private void load(ResourceLocation id) {
        parts.clear();
        current = leaving = null;
        dragging = false;
        height = radius = 0;
        revision = RVP_WorkshopPayloads.revision;
        vehicleId = id;
        // 只在首次进入本站或资源重载后读取，复用武器显示资源已经烘焙好的网格。
        var rules = RVP_WorkshopPayloads.read(Minecraft.getInstance().getResourceManager(), id);
        for (var entry : rules.entrySet()) {
            var rule = entry.getValue();
            var display = ClientAssetsManager.INSTANCE.getWeaponDisplay(rule.display()).orElse(null);
            if (display == null || display.getTexture() == null) continue;
            var model = display.getModel();
            if (model == null || !model.hasBakedModel()) continue;
            var instance = model.createBakedInstance();
            var bounds = RVP_WorkshopPreview.measure(instance, rule.upright());
            if (bounds == null) continue;
            parts.put(entry.getKey(), new Part(rule, model, instance, display.getTexture(), bounds));
            height = Math.max(height, bounds.height() * rule.scale());
            radius = Math.max(radius, Math.max(bounds.width(), bounds.depth()) * rule.scale() * .5);
        }
    }

    /** 由已选项驱动，悬停查看详情不切换展品。 */
    boolean select(AbstractVehicle vehicle, ResourceLocation weapon, long now) {
        if (weapon == null) {
            current = leaving = null;
            dragging = false;
            return false;
        }
        var id = vehicle.getDisplayId();
        if (!id.equals(vehicleId) || revision != RVP_WorkshopPayloads.revision) load(id);
        var next = parts.get(weapon);
        if (next != current) {
            // 快速往返时仅从仍在画面中的那一件开始切换。
            if (leaving == null || now - changedAt >= TRANSITION / 3) {
                leaving = current;
                previousYaw = yaw;
            }
            current = next;
            if (leaving == current || current == null) leaving = null;
            reset();
            changedAt = lastFrame = now;
        }
        return current != null;
    }

    void reset() {
        yaw = 82f;
        dragging = false;
        resumeAt = Util.getMillis() + 900;
    }

    boolean press(double x, double y) {
        dragging = current != null && x >= left && x <= right && y >= top && y <= bottom;
        return dragging;
    }

    boolean drag(double dx) {
        if (dragging) yaw = Mth.wrapDegrees(yaw + (float) dx * 1.35f);
        return dragging;
    }

    void release() {
        if (dragging) resumeAt = Util.getMillis() + 1500;
        dragging = false;
    }

    /** 车辆和展品共用每格像素数。右侧为详情，左上方留给可选装备列表。 */
    float fit(double width, double screenHeight, RVP_WorkshopPreview.Frame body) {
        double vertical = Math.max(height, body.height());
        return (float) Math.min(Math.min(.395 * width / body.width(), .545 * screenHeight / vertical),
                .044 * width / Math.max(.001, radius));
    }

    /** 普通放大时先用掉底部空白，保持弹头在选项列表下方。近距离细看仍允许平移。 */
    float floor(int screenHeight, float pixels, float zoom, float pan) {
        float standard = screenHeight * (.56f + .255f * zoom);
        float room = screenHeight * .244f + pixels * (float) height;
        return Math.min(screenHeight * .925f, Math.max(standard, room)) + screenHeight * pan;
    }

    void draw(GuiGraphics gui, float x, float floor, float pixels, long now) {
        if (current == null) return;
        if (!dragging && current.rule.autoRotate() && now > resumeAt) {
            yaw = Mth.wrapDegrees(yaw + (now - Math.max(lastFrame, resumeAt)) * DEGREES_PER_MS);
        }
        lastFrame = now;
        float base = pixels * Math.max(.88f, (float) radius * 1.6f);
        left = x - Math.max(12, base);
        right = x + Math.max(12, base);
        top = floor - (float) current.bounds.height() * current.rule.scale() * pixels - 4;
        bottom = floor + base * .34f;
        RVP_WorkshopPlinth.draw(gui, x, floor, base, dragging);
        float time = Mth.clamp((now - changedAt) / (float) TRANSITION, 0, 1);
        if (leaving != null && time < 1f / 3) {
            render(gui, leaving, x, floor, pixels, previousYaw, 1 - time * 3);
            return;
        }
        float progress = leaving == null ? time : (time * 3 - 1) * .5f;
        if (time == 1) leaving = null;
        float ease = 1 - (1 - progress) * (1 - progress) * (1 - progress);
        render(gui, current, x, floor + (1 - ease) * pixels * .52f, pixels, yaw, ease);
    }

    private static void render(GuiGraphics gui, Part part, float x, float floor, float pixels, float yaw, float alpha) {
        if (alpha <= .005f) return;
        var pose = gui.pose();
        var center = part.bounds.center();
        float scale = pixels * part.rule.scale();
        pose.pushPose();
        try {
            // 使用同一展厅灯光，沿屏幕竖直轴自转。绕量得的几何中心旋转，尾部与展台对齐。
            pose.translate(x, floor - part.bounds.height() * scale * .5, 410);
            pose.mulPoseMatrix(new Matrix4f().scaling(scale, -scale, scale));
            pose.mulPose(Axis.YP.rotationDegrees(yaw));
            pose.mulPose(part.rule.upright());
            pose.translate(-center.x, -center.y, -center.z);
            if (alpha < .999f) {
                RenderSystem.setShaderColor(1, 1, 1, alpha);
                // 转场使用已有的透明网格通道，不影响常态不透明批次。
                part.instance.renderToBuffer(pose, gui.bufferSource(),
                        RVP_RenderTypes.cubeTransparent(part.texture), RVP_RenderTypes.polyMeshTransparent(part.texture),
                        LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            } else {
                part.model.renderToBuffer(part.instance, pose, gui.bufferSource(), part.texture, LightTexture.FULL_BRIGHT);
            }
            gui.flush();
        } finally {
            RenderSystem.setShaderColor(1, 1, 1, 1);
            pose.popPose();
        }
    }
}
