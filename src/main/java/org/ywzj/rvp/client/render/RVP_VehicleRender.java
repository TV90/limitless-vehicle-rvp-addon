package org.ywzj.rvp.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.ywzj.rvp.client.compat.acceleratedrendering.RVP_AcceleratedMeshCompat;
import org.ywzj.rvp.config.RVP_ClientConfig;
import org.ywzj.vehicle.client.resource.vehicle.VesselVehicleDisplay;
import org.ywzj.vehicle.entity.vehicle.VesselVehicle;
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
import org.ywzj.vehicle.entity.misc.VehiclePart;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * RVP 通用载具渲染器：在 {@link VehicleRender} 的完整渲染管线之后追加 RVP 自有视觉层。
 */
public class RVP_VehicleRender<T extends AbstractVehicle> extends VehicleRender<T> {

    /** 本帧通过原生可见性判定、但尚未进入主体绘制的载具。 */
    private static final Set<AbstractVehicle> PENDING = Collections.newSetFromMap(new IdentityHashMap<>());
    /** 只收集世界实体阶段，不把热缓冲、界面或 DH 离屏查询当成主画面。 */
    private static boolean collecting;

    /** 在 DH 收集完成后开始跟踪原版实体遍历。 */
    public static void beginWorldEntities() {
        PENDING.clear();
        collecting = true;
    }

    /** 退出世界或帧中断时立即释放实体引用。 */
    public static void clearWorldEntities() {
        collecting = false;
        PENDING.clear();
    }

    /** 原版在 shouldRender 之后检查地形段。只补画因此跳过的真实车辆，不再遍历玩家或全世界。 */
    public static void renderPendingTerrainVehicles(RenderLevelStageEvent event) {
        collecting = false;
        Minecraft mc = Minecraft.getInstance();
        if (PENDING.isEmpty() || mc.level == null || mc.player == null || event.getFrustum() == null) return;
        Vec3 camera = event.getCamera().getPosition();
        float partial = event.getPartialTick();
        var dispatcher = mc.getEntityRenderDispatcher();
        boolean submitted = false;
        for (var car : PENDING) {
            if (car.isRemoved() || car.isInvisible() || car.isDestroyed() || car instanceof VehiclePart
                    || car == event.getCamera().getEntity() || mc.level.getEntity(car.getId()) != car
                    || mc.level.hasChunkAt(car.blockPosition()) && mc.levelRenderer.isChunkCompiled(car.blockPosition())) continue;
            // 只覆盖实际视距内的未编译地形，不绕过原生视锥、本机座车及已确定的远距来源。
            if (RVP_ClientRemoteViewDistance.isLocalVehicle(car)
                    || !RVP_ClientRemoteViewDistance.withinViewDistance(car.position())
                    || RVP_RemoteVehicleVisualRenderer.ownsLoadedEntity(car)
                    || !event.getFrustum().isVisible(car.getBoundingBoxForCulling().inflate(0.5))) continue;
            Vec3 pos = car.getPosition(partial).subtract(camera);
            // 沿用本体模型、贴图、光照和世界深度测试，不创建代理实体。
            // 实体配对可能先于地形，缺块时与远车共用天空光。
            var probe = net.minecraft.core.BlockPos.containing(car.getLightProbePosition(partial));
            int light = mc.level.getChunkSource().getChunkNow(probe.getX() >> 4, probe.getZ() >> 4) == null
                    ? RVP_RemoteVehicleVisualRenderer.unloadedLight(mc.level)
                    : dispatcher.getPackedLightCoords(car, partial);
            dispatcher.render(car, pos.x, pos.y, pos.z, car.getViewYRot(partial), partial,
                    event.getPoseStack(), mc.renderBuffers().bufferSource(), light);
            submitted = true;
        }
        PENDING.clear();
        // 热像会切换帧缓冲，补画顶点必须在当前世界目标上一次提交完毕。
        if (submitted) mc.renderBuffers().bufferSource().endBatch();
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
        // 进入过原生绘制的对象不再因地形补画，模型缺失仍可交给远距备用项。
        if (collecting) PENDING.remove(vehicle);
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
            // 仅普通世界实体遍历中的本体舰艇显示需要额外入口，地形补画和独立视图沿用原缓冲。
            MultiBufferSource modelSource = bufferSource;
            if (collecting && vehicle instanceof VesselVehicle) {
                // 调用独立开关，关闭时连显示查询也沿用本体单次查询。
                int minVertices = RVP_ClientConfig.getVesselDenseMinVertices();
                if (minVertices > 0 && !(local.vehicle == vehicle && local.viewType == LocalVehiclePlayer.ViewType.OPERATOR)
                        // 调用本体显示注册表，避免接管其他插件的自定义舰艇模型。
                        && ClientAssetsManager.INSTANCE.getVehicleDisplay(vehicle.getDisplayId()).orElse(null)
                        instanceof VesselVehicleDisplay vessel) {
                    // 调用兼容层仅包装当前船体贴图的单面网格，保留本体动画、座舱与部件流程。
                    modelSource = RVP_AcceleratedMeshCompat.wrapVesselMeshSource(
                            bufferSource, vessel.getTexture(), minVertices);
                }
            }
            // 调用本体绘制，仍使用原有热像帧的插值与位姿。
            super.render(vehicle, entityYaw, frame == null ? partialTick : frame.partialTick(),
                    poseStack, modelSource, packedLight);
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
        boolean visible = RVP_ClientRemoteViewDistance.allowsNativeVehicle(vehicle)
                && !RVP_RemoteVehicleVisualRenderer.ownsLoadedEntity(vehicle)
                && super.shouldRender(vehicle, frustum, cameraX, cameraY, cameraZ);
        // 区段尚未编译时，Embeddium 可能已在父方法里裁掉整车，仍需登记等待补绘。
        if (collecting && (visible || frustum.isVisible(vehicle.getBoundingBoxForCulling().inflate(0.5))
                && (!vehicle.level().hasChunkAt(vehicle.blockPosition())
                    || !Minecraft.getInstance().levelRenderer.isChunkCompiled(vehicle.blockPosition())))) {
            PENDING.add(vehicle);
        }
        return visible;
    }
}
