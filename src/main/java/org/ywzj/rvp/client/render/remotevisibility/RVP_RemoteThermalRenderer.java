package org.ywzj.rvp.client.render.remotevisibility;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.performance.RVP_RenderMetric;
import org.ywzj.rvp.client.performance.RVP_RenderPerformance;
import org.ywzj.rvp.client.performance.RVP_RenderStage;
import org.ywzj.rvp.client.particle.RVP_ThermalParticleChannel;
import org.ywzj.vehicle.client.shader.ThermalHandler;

/**
 * 超视距载具热成像补绘：复用本帧远距计划与 RVP 现有热缓冲/热像通道，
 * 只在本体热成像激活且确有远距目标时执行，不重新筛选、不生成新快照。
 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_RemoteThermalRenderer {

    /** 热成像重画使用全亮，和本体把热源重画进 thermal_buffer 的口径一致。 */
    static final int THERMAL_PACKED_LIGHT = LightTexture.FULL_BRIGHT;

    private RVP_RemoteThermalRenderer() {}

    /** 本体 ThermalHandler 默认优先级绘制完 512 格实体后，再补远距目标到同一热缓冲。 */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES
                || !ThermalHandler.isActive()) {
            return;
        }
        RVP_RemoteVehicleFramePlan plan = RVP_RemoteVehicleVisualRenderer.framePlanForThermal();
        if (plan == null || plan.selectedCount() == 0 || plan.projectionPlan() == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != plan.level()) {
            return;
        }
        RenderTarget thermalBuffer = RVP_ThermalParticleChannel.activeThermalBuffer();
        if (thermalBuffer == null) {
            return;
        }
        // 调用通用性能范围；热成像关闭或无远距目标时不会进入本通道。
        try (var ignored = RVP_RenderPerformance.scope(RVP_RenderStage.THERMAL_REMOTE)) {
            RVP_RenderPerformance.add(RVP_RenderMetric.ITEMS, plan.selectedCount());
            thermalBuffer.bindWrite(true);
            try {
                RVP_RemoteVehicleVisualRenderer.renderThermalPrepared(plan, event.getCamera());
            } catch (RuntimeException exception) {
                // 远距热像属于试行增强；异常时跳过本帧，不能让热成像或主画面渲染中断。
            } finally {
                // 热缓冲绘制完成后交还主画面目标，后续粒子与热像后处理继续使用主目标。
                mc.getMainRenderTarget().bindWrite(true);
            }
        }
    }
}
