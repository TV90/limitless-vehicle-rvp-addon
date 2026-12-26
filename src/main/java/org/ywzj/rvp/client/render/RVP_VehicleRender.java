package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.ywzj.rvp.client.particle.RVP_ThermalParticleChannel;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleVisualRenderer;
import org.ywzj.rvp.client.state.RVP_ClientOpticalState;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteViewDistance;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.rvp.client.resource.vehicle.RVP_FixedWingVehicleDisplay;
import org.ywzj.rvp.client.state.RVP_ClientHitlState;
import org.ywzj.vehicle.client.render.entity.vehicle.VehicleRender;

/**
 * RVP 通用载具渲染器：在 {@link VehicleRender} 的完整渲染管线之后追加 RVP 自有视觉层。
 */
public class RVP_VehicleRender<T extends AbstractVehicle> extends VehicleRender<T> {

    /** 仅补画原版因地形段尚未编译而跳过的近车。编译完成后由原版接回。 */
    public static void renderPendingTerrainVehicles(RenderLevelStageEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || event.getFrustum() == null) return;
        Vec3 camera = event.getCamera().getPosition();
        float partial = event.getPartialTick();
        for (var driver : mc.level.players()) {
            if (!(driver.getVehicle() instanceof AbstractVehicle car) || car.getDriver() != driver
                    || car.isRemoved() || car.isInvisible() || car.isDestroyed()
                    || car.distanceToSqr(camera) > 128 * 128 || mc.levelRenderer.isChunkCompiled(car.blockPosition())
                    || !mc.level.hasChunkAt(car.blockPosition()) || mc.level.getEntity(car.getId()) != car) continue;
            // 复用真实实体的显示许可、近远交接和视锥，排除本机座车和远距代理已经绘制的目标。
            if (RVP_ClientRemoteViewDistance.isLocalVehicle(car) || RVP_RemoteVehicleVisualRenderer.ownsLoadedEntity(car)
                    || !RVP_ClientRemoteViewDistance.allowsNativeVehicle(car)
                    || !car.shouldRender(camera.x, camera.y, camera.z)
                    || !event.getFrustum().isVisible(car.getBoundingBoxForCulling().inflate(0.5))) continue;
            Vec3 pos = car.getPosition(partial).subtract(camera);
            var dispatcher = mc.getEntityRenderDispatcher();
            // 沿用本体模型、贴图、光照和世界深度测试，不创建代理实体。
            dispatcher.render(car, pos.x, pos.y, pos.z, car.getViewYRot(partial), partial,
                    event.getPoseStack(), mc.renderBuffers().bufferSource(), dispatcher.getPackedLightCoords(car, partial));
        }
    }

    public RVP_VehicleRender(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public Vec3 getRenderOffset(T vehicle, float partialTick) {
        // 在实体原点修正，车体、炮塔与独立部件共享同一套位移。
        return RVP_ThermalParticleChannel.alignVehicleRenderOffset(vehicle, partialTick,
                super.getRenderOffset(vehicle, partialTick));
    }

    @Override
    public void render(T vehicle, float entityYaw, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight) {
        // 调用本帧交接名单，远距计划已接管时不再绘制真实载具及其附加视觉层。
        if (!RVP_ClientRemoteViewDistance.allowsNativeVehicle(vehicle)
                || RVP_RemoteVehicleVisualRenderer.ownsLoadedEntity(vehicle)) {
            return;
        }
        // 只在本机实际使用机腹光电镜头时跳过整架飞机。座舱和外部相机不继承动画骨骼的隐藏状态。
        var local = LocalVehiclePlayer.instance;
        if (local.vehicle == vehicle && local.viewType == LocalVehiclePlayer.ViewType.SCOPE
                && Minecraft.getInstance().options.getCameraType().isFirstPerson()
                && !RVP_ClientHitlState.isActive() && RVP_FixedWingVehicleDisplay.sharesSight(vehicle)) return;
        // 本体热重绘使用同帧主画面的实体原点与插值，包含主体、部件及附属模型。
        try (var frame = RVP_ThermalVehicleFrame.open(vehicle, poseStack, bufferSource, partialTick)) {
            super.render(vehicle, entityYaw, frame == null ? partialTick : frame.partialTick(),
                    poseStack, bufferSource, packedLight);
        }
        // 仅备用目标或图像 HUD 需要复核本体提前返回条件，两者共用一次资源查询。
        if (RVP_RemoteVehicleVisualRenderer.awaitingNative(vehicle) || RVP_ClientOpticalState.isCollectingFrame()) {
            var display = ClientAssetsManager.INSTANCE.getVehicleDisplay(vehicle.getDisplayId()).orElse(null);
            if (display != null && display.getTexture() != null && display.getModel() != null
                    && display.getModel().hasBakedModel()) {
                // 原生主体已提交，撤下对应备用代理并更新图像 HUD。
                RVP_RemoteVehicleVisualRenderer.confirmNative(vehicle);
                RVP_ClientOpticalState.recordRenderedEntity(vehicle);
            }
        }
        // 调用光电干扰机玻片夜间红光：姿势栈已回到实体原点，复用本帧已写入的动画姿态。
        RVP_EoJammerGlowRenderer.render(vehicle, partialTick, poseStack, bufferSource, packedLight);
    }

    @Override
    public boolean shouldRender(T vehicle, Frustum frustum, double cameraX, double cameraY, double cameraZ) {
        // 调用同一交接名单，原生实体通道与 DH 真实载具保护层都会跳过已接管目标。
        return RVP_ClientRemoteViewDistance.allowsNativeVehicle(vehicle)
                && !RVP_RemoteVehicleVisualRenderer.ownsLoadedEntity(vehicle)
                && super.shouldRender(vehicle, frustum, cameraX, cameraY, cameraZ);
    }
}
