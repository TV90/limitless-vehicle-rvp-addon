package org.ywzj.rvp.client.laser.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.light.RVP_LightingCompatibility;
import org.ywzj.rvp.client.state.RVP_DircmHudState;

/**
 * DIRCM 激光照射光束渲染（从照射骨骼到目标弹体的连线，红/橙脉动）。
 *
 * <p>读取客户端 {@link RVP_DircmHudState}（服务端 {@code S2CDircmHudSync} 推送的通道状态），
 * 起点 = 该通道对应照射武器部件（{@code laserPart}）的骨骼世界位置，终点 = 目标弹体位置；
 * 照射期间持续跟踪（每 tick 重新取终点），光束宽度/透明度随时间脉动。
 * 光束几何沿用 {@link RVP_LaserBeamRenderer} 的激光样式（面向相机的光晕与八边光芯）。
 * 纯客户端渲染，无服务端影响。</p>
 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_DircmBeamRenderer {

    private RVP_DircmBeamRenderer() {
    }

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        if (RVP_LightingCompatibility.shadowPass()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) {
            return;
        }
        Vec3 cameraPos = event.getCamera().getPosition();
        long worldTime = level.getGameTime();
        float partialTick = event.getPartialTick();
        // 与激光光束一致：宽度与透明度随时间脉动。
        float pulse = (float) (0.75 + 0.25 * Math.sin((worldTime + partialTick) * 0.35));
        float width = Mth.clamp(0.21f * pulse, 0.05f, 0.5f);
        float alpha = 0.86f * pulse;

        PoseStack poseStack = event.getPoseStack();
        poseStack.pushPose();
        poseStack.translate(-cameraPos.x, -cameraPos.y, -cameraPos.z);

        // 遍历所有有 DIRCM 通道状态的载具（不仅玩家自己驾驶的车）：
        // DIRCM 常由「敌方载具照射玩家发射的导弹」，须从旁观视角渲染光束
        for (int vehicleId : RVP_DircmHudState.vehicleIds()) {
            RVP_DircmHudState.Snapshot state = RVP_DircmHudState.get(vehicleId);
            if (state == null || state.channels() == null) {
                continue;
            }
            Entity vehicle = level.getEntity(vehicleId);
            if (!(vehicle instanceof org.ywzj.vehicle.entity.vehicle.AbstractVehicle rvpVehicle)) {
                continue;
            }
            for (RVP_DircmHudState.ChannelSnapshot channel : state.channels()) {
                if (!channel.irradiating()) {
                    continue;
                }
                Vec3 start = resolveLaserPartPos(rvpVehicle, channel.boneName());
                Entity target = level.getEntity(channel.targetId());
                if (start == null || !(target != null && target.isAlive())) {
                    continue;
                }
                Vec3 end = target.getBoundingBox().getCenter();
                if (start.distanceToSqr(end) < 1.0E-4) {
                    continue;
                }
                // 光束两端光圈：起点半球光沿光束方向、终点球光，颜色与光束顶点色一致。
                RVP_LaserBeamLights.updateDircm(vehicleId, channel.boneName(), rvpVehicle.getUUID(), start, end);
                RVP_LaserBeamRenderer.drawStyledBeam(poseStack, cameraPos, start, end, width,
                        1.0f, 0.35f, 0.1f, alpha, null);
            }
        }

        RVP_LaserBeamRenderer.flushBeams();
        poseStack.popPose();
    }

    /** 解析照射武器部件世界位置：取部件结构骨的世界枢轴点（随载具移动，OBB 自动解算）。 */
    private static Vec3 resolveLaserPartPos(org.ywzj.vehicle.entity.vehicle.AbstractVehicle vehicle, String partId) {
        if (vehicle == null) {
            return null;
        }
        var opt = vehicle.getPartUnit(partId);
        if (opt.isEmpty()) {
            return null;
        }
        // 注意：worldVec() 返回的是瞄准方向单位向量，不是位置；
        // 光束起点必须用结构骨枢轴世界坐标 worldPivotPosition()（随载具移动）。
        return opt.get().worldPivotPosition();
    }
}