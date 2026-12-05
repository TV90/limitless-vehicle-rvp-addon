package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.IntBinaryOperator;

/**
 * 线导导弹视觉线缆（原版钓鱼线风格黑色细线）。
 *
 * <p>服务端经 {@link RVP_BaseBullet#DATA_WIRE_ENABLED}/{@code DATA_WIRE_ACTIVE}
 * 同步线缆状态：线从导弹当前位置连到发射武器站枢轴。枢轴优先用"载具本地偏移
 * （{@code DATA_WIRE_PIVOT_LOCAL_*}）＋渲染中的载具变换"在客户端重建，锚点始终
 * 贴住玩家看到的管口，避免运动相位差抖动；载具不可用时回退服务端世界坐标插值。
 * 导弹失去制导（{@code DATA_WIRE_ACTIVE=false}）时线立即消失；导弹实体消失（爆炸/销毁）
 * 后线缆保留最后位置并做 20 tick 渐隐后消失。</p>
 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_WireLinkRenderer {

    private static final int FADE_TICK = 20;

    private static final Map<Integer, GhostWire> GHOSTS = new HashMap<>();

    private static Level lastLevel;
    private RVP_WireLinkRenderer() {}

    private record GhostWire(Vec3 pivot, Vec3 missile, int fadeTick) {}

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.getCameraEntity() == null) {
            return;
        }
        if (level != lastLevel) {
            // 切换世界/维度时清空残留渐隐线
            GHOSTS.clear();
            lastLevel = level;
        }

        float partialTick = event.getPartialTick();
        Vec3 cameraPos = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource bufferSource = mc.renderBuffers().bufferSource();

        Set<Integer> present = new HashSet<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof RVP_BaseBullet bullet)) {
                continue;
            }
            if (!bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_ENABLED)) {
                continue;
            }
            present.add(entity.getId());
            boolean active = bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_ACTIVE);
            // 客户端锚点重建：优先用"本地偏移（PREV→CUR 插值）+ 渲染中的载具变换"，
            // 锚点始终贴住玩家看到的管口，消除载具客户端速度外推与服务端 20Hz 枢轴之间的
            // 运动相位差（开车时线缆抖出残影、一根导弹像连着多根线）。
            Vec3 pivot;
            int wireVehicleId = bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_VEHICLE_ID);
            Entity wireVehicle = wireVehicleId >= 0 ? level.getEntity(wireVehicleId) : null;
            if (wireVehicle instanceof AbstractVehicle vehicle) {
                Vector3f localPrev = new Vector3f(
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_LOCAL_PREV_X),
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_LOCAL_PREV_Y),
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_LOCAL_PREV_Z));
                Vector3f localCur = new Vector3f(
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_LOCAL_X),
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_LOCAL_Y),
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_LOCAL_Z));
                Vector3f local = localPrev.lerp(localCur, (float) partialTick, new Vector3f());
                vehicle.rotYXZ(partialTick).transform(local);
                pivot = vehicle.position(partialTick).add(local.x, local.y, local.z);
            } else {
                // 找不到载具（已销毁/未加载）：回退到服务端世界坐标 PREV→CUR 插值
                Vec3 pivotPrev = new Vec3(
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_PREV_X),
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_PREV_Y),
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_PREV_Z));
                Vec3 pivotCur = new Vec3(
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_X),
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_Y),
                        bullet.getEntityData().get(RVP_BaseBullet.DATA_WIRE_PIVOT_Z));
                pivot = pivotPrev.lerp(pivotCur, partialTick);
            }
            Vec3 missilePos = entity.getPosition(partialTick);
            if (active) {
                // 线缆激活：保存最新端点并重置渐隐计时
                GHOSTS.put(entity.getId(), new GhostWire(pivot, missilePos, FADE_TICK));
            } else {
                // 失去制导：线缆立即消失
                GHOSTS.remove(entity.getId());
            }
        }

        // 实体已消失（爆炸/销毁）：线缆保留最后端点并逐 tick 渐隐
        GHOSTS.entrySet().removeIf(entry -> {
            if (present.contains(entry.getKey())) {
                return false;
            }
            GhostWire ghost = entry.getValue();
            int fade = ghost.fadeTick() - 1;
            if (fade <= 0) {
                return true;
            }
            entry.setValue(new GhostWire(ghost.pivot(), ghost.missile(), fade));
            return false;
        });

        if (GHOSTS.isEmpty()) {
            return;
        }

        poseStack.pushPose();
        poseStack.translate(-cameraPos.x, -cameraPos.y, -cameraPos.z);
        VertexConsumer consumer = bufferSource.getBuffer(RenderType.lines());
        Matrix4f matrix = poseStack.last().pose();
        for (Map.Entry<Integer, GhostWire> entry : GHOSTS.entrySet()) {
            GhostWire ghost = entry.getValue();
            float alpha = present.contains(entry.getKey())
                    ? 1.0f
                    : ghost.fadeTick() / (float) FADE_TICK;
            renderCurvedWire(level, consumer, matrix, ghost.pivot(), ghost.missile(), alpha);
        }
        bufferSource.endBatch();
        poseStack.popPose();
    }

    /** 按长度增加曲线采样，长距离时限制每条线的渲染成本。 */
    private static final int MIN_CURVE_SEGMENTS = 40;
    private static final int MAX_CURVE_SEGMENTS = 192;

    /** 未加载区块的高度哨兵，由地面采样忽略。 */
    private static final int NO_GROUND_SAMPLE = Integer.MIN_VALUE;

    /** 线缆中段下垂量 = SAG_RATIO × 线长，钳制在 MIN_SAG ~ MAX_SAG（格）。 */
    private static final float SAG_RATIO = 0.05f;
    private static final float MIN_SAG = 0.25f;
    private static final float MAX_SAG = 3.0f;

    /** 微晃参数：横向摆动/垂向抖动的幅度（格）、沿线的波数、相位推进速度（弧度/秒）。 */
    private static final double SWAY_AMPLITUDE = 0.05;
    private static final double BOB_AMPLITUDE = 0.03;
    private static final double SWAY_WAVE_COUNT = 1.6;
    private static final double BOB_WAVE_COUNT = 1.1;
    private static final double TIME_SCALE = 20.0;

    /**
     * 以二次贝塞尔曲线绘制线缆：中段相对两端连线向下弯曲，模拟钓鱼线/线导线的重力垂坠，
     * 并叠加随时间变化的微小横向摆动与垂向抖动，避免僵硬。端点仍精确连接导弹与发射枢轴；
     * 曲线任意点不得低于地表上方 {@link #GROUND_MIN_Y_OFFSET} 格。
     */
    private static void renderCurvedWire(Level level, VertexConsumer consumer, Matrix4f matrix,
                                         Vec3 start, Vec3 end, float alpha) {
        double length = start.distanceTo(end);
        float sag = (float) Mth.clamp(length * SAG_RATIO, MIN_SAG, MAX_SAG);
        Vec3 control = start.add(end).scale(0.5).subtract(0, sag, 0);
        int segments = Mth.clamp(Mth.ceil(length * 2), MIN_CURVE_SEGMENTS, MAX_CURVE_SEGMENTS);
        // 高度图仅从当前客户端已加载的区块取样。
        IntBinaryOperator heights = (x, z) -> level.hasChunk(x >> 4, z >> 4)
                ? level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) : NO_GROUND_SAMPLE;

        // 晃动坐标系：横向（垂直于弦且平行于地面）与垂向
        Vec3 chord = end.subtract(start);
        Vec3 side = chord.cross(new Vec3(0, 1, 0));
        if (side.lengthSqr() < 1.0E-8) {
            side = new Vec3(1, 0, 0);
        }
        side = side.normalize();
        Vec3 vertical = chord.cross(side).normalize();

        double phase = System.currentTimeMillis() / 1000.0 * TIME_SCALE;
        Vec3 prev = start;
        for (int i = 1; i <= segments; i++) {
            float t = i / (float) segments;
            // 两端固定、中段摆动（envelope 0→1）
            double envelope = t * (1 - t) * 4;
            double sway = Math.sin(t * Math.PI * 2 * SWAY_WAVE_COUNT + phase) * SWAY_AMPLITUDE * envelope;
            double bob = Math.cos(t * Math.PI * 2 * BOB_WAVE_COUNT + phase * 0.6) * BOB_AMPLITUDE * envelope;
            Vec3 point = bezierPoint(start, control, end, t)
                    .add(side.scale(sway))
                    .add(vertical.scale(bob));
            if (i < segments) {
                point = clampToGround(heights, point);
            }
            consumer.vertex(matrix, (float) prev.x, (float) prev.y, (float) prev.z)
                    .color(0.0f, 0.0f, 0.0f, alpha)
                    .normal(0.0f, 0.0f, 1.0f)
                    .endVertex();
            consumer.vertex(matrix, (float) point.x, (float) point.y, (float) point.z)
                    .color(0.0f, 0.0f, 0.0f, alpha)
                    .normal(0.0f, 0.0f, 1.0f)
                    .endVertex();
            prev = point;
        }
    }

    /** 线缆最低离地高度：地表上方 1 格。 */
    private static final double GROUND_MIN_Y_OFFSET = 1.0;

    private static Vec3 clampToGround(IntBinaryOperator heights, Vec3 pos) {
        double minY = smoothedGroundHeight(pos.x, pos.z, heights) + GROUND_MIN_Y_OFFSET;
        if (pos.y < minY) {
            return new Vec3(pos.x, minY, pos.z);
        }
        return pos;
    }

    /** 高地块在边界外半格内逐渐抬高线缆，过渡到高地时保留地面净空。 */
    static double smoothedGroundHeight(double x, double z, IntBinaryOperator heights) {
        int blockX = Mth.floor(x);
        int blockZ = Mth.floor(z);
        int center = heights.applyAsInt(blockX, blockZ);
        if (center == NO_GROUND_SAMPLE) return Double.NEGATIVE_INFINITY;

        double localX = x - blockX;
        double localZ = z - blockZ;
        int sideX = blockX + (localX < 0.5 ? -1 : 1);
        int sideZ = blockZ + (localZ < 0.5 ? -1 : 1);
        double weightX = Mth.smoothstep(Math.abs(2 * localX - 1));
        double weightZ = Mth.smoothstep(Math.abs(2 * localZ - 1));
        // 相邻列分别计算靠边时的高度，再沿 X 平滑抬升。阶梯拐角的两侧因此得到同一高度。
        double near = Mth.lerp(weightZ, center, Math.max(center, heights.applyAsInt(blockX, sideZ)));
        int adjacent = heights.applyAsInt(sideX, blockZ);
        if (adjacent == NO_GROUND_SAMPLE) return near;
        double far = Mth.lerp(weightZ, adjacent, Math.max(adjacent, heights.applyAsInt(sideX, sideZ)));
        return Mth.lerp(weightX, near, Math.max(near, far));
    }

    private static Vec3 bezierPoint(Vec3 p0, Vec3 p1, Vec3 p2, float t) {
        float u = 1.0f - t;
        return new Vec3(
                u * u * p0.x + 2 * u * t * p1.x + t * t * p2.x,
                u * u * p0.y + 2 * u * t * p1.y + t * t * p2.y,
                u * u * p0.z + 2 * u * t * p1.z + t * t * p2.z);
    }
}
