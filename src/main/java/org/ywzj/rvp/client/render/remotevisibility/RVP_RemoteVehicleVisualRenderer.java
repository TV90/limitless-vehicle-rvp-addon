package org.ywzj.rvp.client.render.remotevisibility;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.compat.distanthorizons.RVP_DistantHorizonsCompatBootstrap;
import org.ywzj.rvp.client.compat.distanthorizons.RVP_DhVehicleFrameCoordinator;
import org.ywzj.rvp.client.compat.distanthorizons.RVP_DhVehicleFramePlan;
import org.ywzj.rvp.client.compat.distanthorizons.realvehicleprotect.RVP_DhTrackedVehicleCollector;
import org.ywzj.rvp.client.render.RVP_DistanceBoneHider;
import org.ywzj.rvp.client.render.RVP_LodModelManager;
import org.ywzj.rvp.client.render.RVP_StateBoneHider;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleBillboardManager.BillboardPlan;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection.FarPlaneDemand;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection.ProjectionPlan;
import org.ywzj.rvp.client.state.RVP_ClientOpticalState;
import org.ywzj.rvp.client.state.RVP_ClientZoomState;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteVehicleVisualState;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteViewDistance;
import org.ywzj.rvp.config.RVP_ClientConfig;
import org.ywzj.vehicle.client.render.entity.vehicle.VehicleRender;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.client.resource.vehicle.BaseDisplay;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.joml.Matrix4f;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 准备并绘制服务端授权的远距载具静态主体，允许同一计划输出到不同目标缓冲。 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_RemoteVehicleVisualRenderer {
    /** 客户端没有目标区块时使用的受控中性光照。 */
    private static final int UNLOADED_CHUNK_LIGHT = LightTexture.pack(8, 10);
    /** 远距载具独立批次的初始缓冲容量，缓冲不足时会由 BufferBuilder 自动扩容。 */
    private static final int REMOTE_BUFFER_INITIAL_CAPACITY = 256;
    /** 远距载具专用缓冲，防止切换投影时提交其他世界渲染器遗留的顶点。 */
    private static final MultiBufferSource.BufferSource REMOTE_BUFFERS =
            MultiBufferSource.immediate(new BufferBuilder(REMOTE_BUFFER_INITIAL_CAPACITY));
    /** 客户端受控诊断日志。 */
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 是否已经报告过当前运行期不受支持的投影，避免逐帧刷日志。 */
    private static boolean warnedUnsupportedProjection;
    /** 普通世界绘制在实体阶段前冻结的远距计划，实体阶段后仅消费一次。 */
    private static RVP_RemoteVehicleFramePlan preparedWorldFrame;
    /** 本帧已由远距计划接管的真实实体；保留对象引用，编号相同的代理不会误被隐藏。 */
    private static Map<Integer, Entity> loadedHandoverEntities = Map.of();

    private RVP_RemoteVehicleVisualRenderer() {
    }

    /**
     * 两条路由都在实体绘制前冻结交接名单；普通输出仍保持 AFTER_ENTITIES，DH 输出沿用原通道。
     */
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            // 调用普通通道的新帧入口，禁止上一帧远距深度跨相机/世界帧复用。
            RVP_RemoteWorldRenderPass.beginFrame();
            // 调用交接清理，下一帧重新按当前客户端视距、授权和预算选择真实实体的显示来源。
            clearHandover();
            boolean dhRoute = RVP_DistantHorizonsCompatBootstrap.shouldPrepareDhRoute();
            // 调用同一准备入口，普通通道和 DH 均以最终离屏投影裁剪候选。
            RVP_RemoteVehicleFramePlan remotePlan = prepareFrame(event);
            // 调用名单发布，在正常实体及 DH 真实载具保护层绘制前确定唯一来源。
            publishHandover(remotePlan);
            if (!dhRoute) {
                preparedWorldFrame = remotePlan;
                RVP_DhVehicleFrameCoordinator.clear();
                return;
            }
            // 调用本项目真实载具收集器，冻结客户端已加载载具的只读保护计划。
            var trackedPlan = RVP_DhTrackedVehicleCollector.collect(event);
            // 调用统一 DH 帧协调器，使 remote/tracked 任一非空都能进入 apply 前合成。
            RVP_DhVehicleFrameCoordinator.prepare(
                    RVP_DhVehicleFramePlan.of(remotePlan, trackedPlan),
                    RVP_DistantHorizonsCompatBootstrap.failureReasonForFrame());
            return;
        }
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            // 调用本项目帧协调器，执行 RVP_FIRST 或显式晚期降级并结束本帧。
            try {
                RVP_DhVehicleFrameCoordinator.finishLateOutput(event);
            } finally {
                // 调用交接清理，离屏预览或下一次世界渲染不能沿用本帧隐藏名单。
                clearHandover();
            }
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        // 地形编译与服务端实体配对独立，不能让邻块光照延迟藏掉近处已配对的车辆。
        renderPendingTerrainVehicles(event);
        if (RVP_DistantHorizonsCompatBootstrap.shouldPrepareDhRoute()) {
            // 调用本项目帧协调器：已由 DH 合成的帧跳过，CURRENT_PASS 降级只消费一次。
            RVP_DhVehicleFrameCoordinator.finishCurrentPassFallback(event);
            return;
        }
        // 调用本项目帧协调器，清除 DH 配置在帧中途关闭时遗留的未消费计划。
        RVP_DhVehicleFrameCoordinator.clear();
        RVP_RemoteVehicleFramePlan framePlan = preparedWorldFrame;
        preparedWorldFrame = null;
        if (framePlan != null) {
            // 调用普通共用入口，在 AFTER_ENTITIES 用匹配投影的世界遮挡绘制。
            renderPrepared(framePlan, event.getCamera());
        }
    }

    /** 仅补画原版因地形段尚未编译而跳过的近车。编译完成后由原版接回。 */
    private static void renderPendingTerrainVehicles(RenderLevelStageEvent event) {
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
            if (RVP_ClientRemoteViewDistance.isLocalVehicle(car) || ownsLoadedEntity(car)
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

    /** 读取当前事件并建立不可变的候选、预算、投影与相机计划；没有目标时返回 null。 */
    public static RVP_RemoteVehicleFramePlan prepareFrame(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            return null;
        }

        Vec3 cameraPosition = event.getCamera().getPosition();
        Matrix4f viewMatrix = new Matrix4f(event.getPoseStack().last().pose());
        // 调用客户端缩放状态辅助，每帧只计算一次是否以本地观瞄选项覆盖服务端 Billboard 策略。
        boolean preferModelRendering = RVP_ClientZoomState.shouldPreferRemoteVehicleModelRendering();
        // 调用状态层读取已校验的服务端策略，确保联机时本地 common 不覆盖高度阈值。
        var renderPolicy = RVP_ClientRemoteVehicleVisualState.renderPolicy();
        // 调用无 DH 类型入口，每帧读取 DH 实际地形开关，使游戏内切换立即影响高度过滤。
        boolean dhRenderingEnabled = RVP_DistantHorizonsCompatBootstrap.isDhRenderingEnabled();
        List<CandidateContext> preCandidates = new ArrayList<>();
        // 近距仍显示本地模型时，只为已获服务端授权的备用代理预热简化图。
        List<BillboardPlan> standbyPlans = new ArrayList<>();
        List<FarPlaneDemand> farPlaneDemands = new ArrayList<>();
        for (RVP_ClientRemoteVehicleVisualState.RenderEntry entry
                : RVP_ClientRemoteVehicleVisualState.renderEntries(level, event.getPartialTick())) {
            // 调用服务端策略，在投影、预算及 Billboard 预热之前排除无 DH 时过低的远距代理。
            if (!RVP_ClientRemoteViewDistance.allowsVehiclePosition(entry.position(), entry::heightAboveGround)
                    || !renderPolicy.allowsHeightAboveGround(entry.heightAboveGround(), dhRenderingEnabled)) {
                continue;
            }
            double horizontalDistanceSquared = horizontalDistanceSquared(entry.position(), cameraPosition);
            if (!Double.isFinite(horizontalDistanceSquared)) {
                continue;
            }
            double distanceSquared = entry.position().distanceToSqr(cameraPosition);
            if (!Double.isFinite(distanceSquared)) {
                continue;
            }
            double rawStructureSize = entry.proxy().getStructureLength();
            if (!Double.isFinite(rawStructureSize)) {
                continue;
            }
            double structureSize = Math.max(1.0D, rawStructureSize);
            double cullRadius = Math.sqrt(3.0D) * structureSize * 0.5D;
            if (!Double.isFinite(cullRadius)
                    || cullRadius > RVP_RemoteVehicleProjection.MAX_CULL_RADIUS) {
                continue;
            }
            AABB cullingBox = AABB.ofSize(entry.position(), structureSize, structureSize, structureSize);
            BaseDisplay display = ClientAssetsManager.INSTANCE
                    .getVehicleDisplay(entry.proxy().getDisplayId()).orElse(null);
            if (display == null) {
                continue;
            }
            boolean hasValidLod = RVP_LodModelManager.hasRemoteLod(entry.proxy());
            // 调用独立 Billboard 管理器，依据已校验的服务端策略建立候选渲染计划。
            BillboardPlan billboardPlan = RVP_RemoteVehicleBillboardManager.plan(
                    renderPolicy,
                    entry.proxy(),
                    display,
                    entry.position(),
                    entry.xRot(),
                    entry.yRot(),
                    entry.zRot(),
                    structureSize,
                    cameraPosition,
                    hasValidLod,
                    preferModelRendering);
            Entity local = level.getEntity(entry.entityId());
            // 调用共用原生视锥判断：水平仍在视距内的高空实体也可能已超出原生投影。
            boolean outsideNativeProjection = RVP_RemoteVehicleProjection.isOutsideNativeProjection(
                    event.getProjectionMatrix(), viewMatrix, cameraPosition, cullingBox);
            // 调用两类渲染器共用的来源门，本机载具始终保留原生显示；资源与预算在后续确认。
            if (local != null && RVP_ClientRemoteViewDistance.keepsNativeSource(
                    RVP_ClientRemoteViewDistance.isLocalVehicle(local),
                    RVP_ClientRemoteViewDistance.isBeyondClientRange(local.position()),
                    RVP_ClientRemoteViewDistance.allowsNativeVehicle(local), outsideNativeProjection)) {
                standbyPlans.add(billboardPlan);
                continue;
            }
            // 已卸载目标沿用原交接；水平视距外或原生投影外的已加载目标进入同一远距预算。
            boolean fallbackHighModel = RVP_RemoteVehicleBillboardManager
                    .usesHighModelBudget(billboardPlan)
                    || (RVP_RemoteVehicleBillboardManager.usesNormalModelPath(billboardPlan)
                    && !hasValidLod);
            double contribution = structureSize * structureSize / Math.max(1.0D, distanceSquared);
            double cameraDistance = Math.sqrt(distanceSquared);
            // 调用弹体共用的位置需求入口，让最终提交视矩阵也参与离屏 near 的规划。
            FarPlaneDemand projectionDemand = RVP_RemoteVehicleProjection.demandForPosition(
                    entry.position(), cameraPosition, viewMatrix, cullRadius);
            preCandidates.add(new CandidateContext(entry, cameraDistance, cullingBox,
                    contribution, fallbackHighModel, billboardPlan, projectionDemand));
            farPlaneDemands.add(projectionDemand);
        }
        if (preCandidates.isEmpty()) {
            // 调用已有每帧单张预算入口，在尚未跨出原生跟踪范围时准备备用简化图。
            RVP_RemoteVehicleBillboardManager.prepareOneSnapshot(standbyPlans);
            return null;
        }

        // 调用 RVP 投影辅助，按本帧实际授权预候选计算受硬上限保护的动态远平面。
        ProjectionPlan projectionPlan = RVP_RemoteVehicleProjection
                .plan(event.getProjectionMatrix(), farPlaneDemands).orElse(null);
        Frustum remoteFrustum = event.getFrustum();
        if (projectionPlan != null) {
            // 调用计划的最终 float 投影，候选裁剪与普通通道、DH CURRENT_PASS 的实际提交一致。
            remoteFrustum = new Frustum(viewMatrix, projectionPlan.offscreenProjection());
            remoteFrustum.prepare(cameraPosition.x, cameraPosition.y, cameraPosition.z);
        } else if (projectionPlan == null && !warnedUnsupportedProjection) {
            warnedUnsupportedProjection = true;
            LOGGER.warn("RVP 远距载具无法安全扩展当前非标准投影，已回退原世界投影与 Frustum；"
                    + "这通常表示光影模组替换了透视矩阵");
        }

        Map<Integer, CandidateContext> contexts = new HashMap<>();
        List<RVP_RemoteVehicleRenderBudget.Candidate> budgetCandidates = new ArrayList<>();
        for (CandidateContext context : preCandidates) {
            if (!remoteFrustum.isVisible(context.cullingBox())) {
                continue;
            }
            RVP_ClientRemoteVehicleVisualState.RenderEntry entry = context.entry();
            budgetCandidates.add(new RVP_RemoteVehicleRenderBudget.Candidate(
                    entry.entityId(), context.cameraDistance() * context.cameraDistance(),
                    context.screenContribution(), context.fallbackHighModel()));
            contexts.put(entry.entityId(), context);
        }

        List<RVP_RemoteVehicleRenderBudget.Candidate> selected = RVP_RemoteVehicleRenderBudget.select(
                budgetCandidates,
                RVP_ClientConfig.getRemoteVehicleMaxRenderedVehicles(),
                RVP_ClientConfig.getRemoteVehicleMaxFallbackHighModels());
        if (selected.isEmpty()) {
            // 调用相同预算入口，即使远距候选在视锥外也继续预热近距备用图。
            RVP_RemoteVehicleBillboardManager.prepareOneSnapshot(standbyPlans);
            return null;
        }

        List<FarPlaneDemand> selectedProjectionDemands = selected.stream()
                .map(candidate -> contexts.get(candidate.entityId()))
                .filter(java.util.Objects::nonNull)
                .map(CandidateContext::projectionDemand)
                .toList();
        // 调用投影规划器，仅按最终预算目标重建 near/far，避免屏外或已淘汰候选降低离屏深度精度。
        projectionPlan = RVP_RemoteVehicleProjection
                .plan(event.getProjectionMatrix(), selectedProjectionDemands)
                .orElse(projectionPlan);

        List<BillboardPlan> selectedBillboardPlans = new ArrayList<>(selected.stream()
                .map(candidate -> contexts.get(candidate.entityId()))
                .filter(java.util.Objects::nonNull)
                .map(CandidateContext::billboardPlan)
                .toList());
        // 远距可见目标优先，备用图排在后面；合并后仍然每次最多生成一张图。
        selectedBillboardPlans.addAll(standbyPlans);
        // 调用独立 Billboard 管理器，在切换远距投影前按预算优先级预热至多一张动态快照。
        RVP_RemoteVehicleBillboardManager.prepareOneSnapshot(selectedBillboardPlans);
        // 调用同一纹理就绪判断：备用图尚未生成时不接管真实实体，也不生成两份显示。
        boolean projectionReady = projectionPlan != null;
        selected = selected.stream().filter(candidate -> level.getEntity(candidate.entityId()) == null
                || projectionReady && isReadyForHandover(contexts.get(candidate.entityId()))).toList();
        if (selected.isEmpty()) {
            return null;
        }
        PoseStack savedPoseStack = new PoseStack();
        savedPoseStack.mulPoseMatrix(new Matrix4f(event.getPoseStack().last().pose()));
        return new RVP_RemoteVehicleFramePlan(level, selected, contexts, cameraPosition,
                new org.joml.Quaternionf(event.getCamera().rotation()), savedPoseStack,
                projectionPlan, event.getPartialTick());
    }

    /** 真实实体交接前确认远距计划确有可用纹理或已烘焙模型，缺资源时保留原生显示。 */
    private static boolean isReadyForHandover(CandidateContext context) {
        BillboardPlan plan = context.billboardPlan();
        // 调用同一纹理就绪判断，等待中的快照不能提前隐藏真实实体。
        if (!RVP_RemoteVehicleBillboardManager.isReadyForHandover(plan)) {
            return false;
        }
        AbstractVehicle proxy = context.entry().proxy();
        if (proxy.centerOffset == null) {
            return false;
        }
        // 调用既有来源与 LOD 查询：已可用的图或 LOD 不依赖基础高模实例。
        boolean normalModel = RVP_RemoteVehicleBillboardManager.usesNormalModelPath(plan);
        if ((!normalModel && !RVP_RemoteVehicleBillboardManager.usesHighModelBudget(plan))
                || normalModel && RVP_LodModelManager.hasRemoteLod(proxy)) {
            return true;
        }
        BaseDisplay display = ClientAssetsManager.INSTANCE.getVehicleDisplay(proxy.getDisplayId()).orElse(null);
        return display != null && display.getModel() != null && display.getModel().hasBakedModel()
                && display.getTexture() != null && proxy.getVehicleModelInstance() != null;
    }

    /** 发布本帧实际入选的真实实体；未授权、被预算排除或备用图未就绪的目标保留原生显示。 */
    private static void publishHandover(RVP_RemoteVehicleFramePlan plan) {
        Map<Integer, Entity> handover = new HashMap<>();
        if (plan != null) {
            for (RVP_RemoteVehicleRenderBudget.Candidate candidate : plan.selected()) {
                Entity local = plan.level().getEntity(candidate.entityId());
                if (local != null) {
                    handover.put(candidate.entityId(), local);
                }
            }
        }
        loadedHandoverEntities = Map.copyOf(handover);
    }

    /** 仅隐藏当前世界中被本帧远距计划接管的同一个真实对象。 */
    public static boolean ownsLoadedEntity(Entity entity) {
        return loadedHandoverEntities.get(entity.getId()) == entity;
    }

    /** 丢弃未消费计划及真实实体引用，供帧结束和退出连接共用。 */
    public static void clearHandover() {
        preparedWorldFrame = null;
        loadedHandoverEntities = Map.of();
    }

    /** 普通世界及 CURRENT_PASS 回退共用入口，先换算世界深度，再绘制并合回当前世界目标。 */
    public static void renderPrepared(RVP_RemoteVehicleFramePlan framePlan, Camera camera) {
        if (framePlan == null) {
            return;
        }
        ProjectionPlan plan = framePlan.projectionPlan();
        if (plan == null) {
            // 非标准投影维持原世界绘制，不临时扩展投影。
            renderSelected(framePlan.level(), framePlan.selected(), framePlan.contexts(),
                    framePlan.cameraPosition(), framePlan.cameraOrientation(), framePlan.poseStack());
            return;
        }
        // 调用共用世界通道，DH 是否存在不影响普通路径；内部回调只向已准备的离屏目标提交。
        RVP_RemoteWorldRenderPass.render(new Matrix4f(RenderSystem.getProjectionMatrix()),
                plan, camera, () -> renderSelected(framePlan.level(), framePlan.selected(), framePlan.contexts(),
                        framePlan.cameraPosition(), framePlan.cameraOrientation(), framePlan.poseStack()));
    }

    /**
     * 在当前目标缓冲绘制计划；forceProjection 用于 DH 回调等与准备阶段不同的渲染上下文。
     */
    public static void renderPrepared(RVP_RemoteVehicleFramePlan framePlan, Camera camera,
                                      boolean forceProjection) {
        if (!forceProjection) {
            // 调用普通深度通道，只有 DH/显式晚期合成等已管理目标的调用方才能直接写当前附件。
            renderPrepared(framePlan, camera);
            return;
        }
        if (framePlan == null) {
            return;
        }
        ProjectionPlan projectionPlan = framePlan.projectionPlan();
        if (projectionPlan == null) {
            renderSelected(framePlan.level(), framePlan.selected(), framePlan.contexts(),
                    framePlan.cameraPosition(), framePlan.cameraOrientation(), framePlan.poseStack());
            return;
        }
        // 调用 RVP 渲染作用域，在隔离批次期间临时应用并最终恢复投影与完整雾状态。
        try (RVP_RemoteVehicleRenderScope ignored =
                     RVP_RemoteVehicleRenderScope.open(projectionPlan, camera, forceProjection)) {
            renderSelected(framePlan.level(), framePlan.selected(), framePlan.contexts(),
                    framePlan.cameraPosition(), framePlan.cameraOrientation(), framePlan.poseStack());
        }
    }

    /** 在当前投影和雾状态下写入并提交隔离的远距载具批次。 */
    private static void renderSelected(ClientLevel level,
                                       List<RVP_RemoteVehicleRenderBudget.Candidate> selected,
                                       Map<Integer, CandidateContext> contexts,
                                       Vec3 cameraPosition,
                                       org.joml.Quaternionf cameraOrientation,
                                       PoseStack poseStack) {
        try {
            for (RVP_RemoteVehicleRenderBudget.Candidate candidate : selected) {
                CandidateContext context = contexts.get(candidate.entityId());
                if (context != null && renderVehicle(level, context, cameraPosition, cameraOrientation,
                        poseStack, REMOTE_BUFFERS)) {
                    // 本帧确实绘制时，允许 HUD 识别对应的已加载真实载具。
                    RVP_ClientOpticalState.recordRenderedEntity(loadedHandoverEntities.get(candidate.entityId()));
                }
            }
        } finally {
            // 调用本体模型写入所使用的 RVP 隔离缓冲提交入口，确保扩展状态恢复前完成 GPU 绘制。
            REMOTE_BUFFERS.endBatch();
        }
    }

    /** 直接绘制 LOD 或静态原模型主体，不进入本体完整 EntityRenderer。 */
    private static boolean renderVehicle(ClientLevel level, CandidateContext context, Vec3 cameraPosition,
                                         org.joml.Quaternionf cameraOrientation,
                                         PoseStack poseStack, MultiBufferSource.BufferSource buffers) {
        RVP_ClientRemoteVehicleVisualState.RenderEntry entry = context.entry;
        AbstractVehicle proxy = entry.proxy();
        BaseDisplay display = ClientAssetsManager.INSTANCE
                .getVehicleDisplay(proxy.getDisplayId()).orElse(null);
        if (display == null || proxy.centerOffset == null) {
            return false;
        }

        int packedLight = packedLight(level, entry.position(), entry.destroyed());
        BillboardPlan billboardPlan = context.billboardPlan;
        if (!RVP_RemoteVehicleBillboardManager.usesNormalModelPath(billboardPlan)) {
            // 调用独立 Billboard 管理器，提交槽位缩略图或已缓存动态快照的世界四边形。
            if (RVP_RemoteVehicleBillboardManager.renderBillboard(
                    billboardPlan, poseStack, buffers, cameraPosition, cameraOrientation, packedLight)) {
                return true;
            }
            if (!RVP_RemoteVehicleBillboardManager.usesHighModelBudget(billboardPlan)) {
                return false;
            }
            return renderBaseHighModel(display, proxy, entry, context.cameraDistance,
                    cameraPosition, poseStack, buffers, packedLight);
        }

        RVP_LodModelManager.VehicleLodState lodState = RVP_LodModelManager.resolveRemote(
                proxy, context.cameraDistance, entry.heightAboveGround());
        VehicleBedrockModel model;
        BakedModelInstance instance;
        ResourceLocation texture;
        boolean dynamicBaseModel;
        if (lodState != null) {
            model = lodState.model;
            instance = lodState.instance;
            texture = lodState.texture;
            dynamicBaseModel = false;
        } else {
            model = display.getModel();
            // 调用本体载具模型实例访问器，为无远距 LOD 的代理载具复用其独立静态模型实例。
            instance = proxy.getVehicleModelInstance();
            texture = display.getTexture();
            if (!model.hasBakedModel() || instance == null) {
                return false;
            }
            dynamicBaseModel = true;
        }
        if (model == null || instance == null || texture == null || !model.hasBakedModel()) {
            return false;
        }

        ProxyPose oldPose = ProxyPose.capture(proxy);
        applyRenderPose(proxy, entry);
        if (dynamicBaseModel) {
            // 调用远距动态高模辅助，消费已插值部件转角及服务端开关终态。
            applyDynamicHighModelState(proxy, entry, instance, context.cameraDistance);
        }
        poseStack.pushPose();
        try {
            poseStack.translate(entry.position().x - cameraPosition.x,
                    entry.position().y - cameraPosition.y,
                    entry.position().z - cameraPosition.z);
            // 调用本体公开旋转辅助，以与正常载具保持完全一致的 Y-X-Z 枢轴旋转顺序。
            VehicleRender.applyVehicleRotation(proxy, 1.0F, poseStack);
            model.renderToBuffer(instance, poseStack, buffers, texture, packedLight);
            return true;
        } finally {
            poseStack.popPose();
            oldPose.restore(proxy);
        }
    }

    /** 绘制 Billboard 缺图、失败或 MODEL 预热模式要求的基础静态高模。 */
    private static boolean renderBaseHighModel(BaseDisplay display,
                                               AbstractVehicle proxy,
                                               RVP_ClientRemoteVehicleVisualState.RenderEntry entry,
                                               double cameraDistance,
                                               Vec3 cameraPosition,
                                               PoseStack poseStack,
                                               MultiBufferSource.BufferSource buffers,
                                               int packedLight) {
        VehicleBedrockModel model = display.getModel();
        BakedModelInstance instance = proxy.getVehicleModelInstance();
        ResourceLocation texture = display.getTexture();
        if (model == null || !model.hasBakedModel() || instance == null || texture == null) {
            return false;
        }
        ProxyPose oldPose = ProxyPose.capture(proxy);
        applyRenderPose(proxy, entry);
        // 调用远距动态高模辅助，消费已插值部件转角及服务端开关终态。
        applyDynamicHighModelState(proxy, entry, instance, cameraDistance);
        poseStack.pushPose();
        try {
            poseStack.translate(entry.position().x - cameraPosition.x,
                    entry.position().y - cameraPosition.y,
                    entry.position().z - cameraPosition.z);
            // 调用本体公开旋转辅助，使基础高模降级保持正常载具的 Y-X-Z 枢轴顺序。
            VehicleRender.applyVehicleRotation(proxy, 1.0F, poseStack);
            model.renderToBuffer(instance, poseStack, buffers, texture, packedLight);
            return true;
        } finally {
            poseStack.popPose();
            oldPose.restore(proxy);
        }
    }

    /** 在基础高模路径应用方案 A 的部件姿态；LOD 与 Billboard 仍保持静态。 */
    private static void applyDynamicHighModelState(
            AbstractVehicle proxy,
            RVP_ClientRemoteVehicleVisualState.RenderEntry entry,
            BakedModelInstance instance,
            double cameraDistance) {
        // 调用客户端远距状态辅助，把当前帧已插值的炮塔、炮管和武器站角度写入非世界代理。
        RVP_ClientRemoteVehicleVisualState.applyPartRotations(proxy, entry.rotatableParts());
        // 调用本体公开动画入口，让主体模型中的部件绑定读取代理当前状态；开关变化通过代理重建直接到终态。
        VehicleRender.applyAnimationPose(proxy, 1.0F, instance, false);
        // 调用 RVP 状态骨与距离骨规则，保持起落架隐藏和既有远距骨骼配置生效。
        RVP_StateBoneHider.apply(proxy, instance);
        RVP_DistanceBoneHider.apply(proxy, instance, cameraDistance);
    }

    /** 已加载区块读取世界光照；未加载区块使用中性光照且不触发区块加载。 */
    private static int packedLight(ClientLevel level, Vec3 position, boolean destroyed) {
        BlockPos blockPos = BlockPos.containing(position);
        int light = level.hasChunkAt(blockPos)
                ? LevelRenderer.getLightColor(level, blockPos)
                : UNLOADED_CHUNK_LIGHT;
        if (!destroyed) {
            return light;
        }
        int blockLight = (int) (LightTexture.block(light) / 1.5F);
        int skyLight = (int) (LightTexture.sky(light) / 1.5F);
        return LightTexture.pack(blockLight, skyLight);
    }

    /** 临时应用状态层已经完成插值的三轴姿态，禁止再按速度推算朝向。 */
    private static void applyRenderPose(AbstractVehicle proxy,
                                        RVP_ClientRemoteVehicleVisualState.RenderEntry entry) {
        proxy.setPos(entry.position());
        proxy.xo = entry.position().x;
        proxy.yo = entry.position().y;
        proxy.zo = entry.position().z;
        proxy.setXRot(entry.xRot());
        proxy.setYRot(entry.yRot());
        proxy.setZRot(entry.zRot());
        proxy.xRotO = entry.xRot();
        proxy.yRotO = entry.yRot();
        proxy.zRotO = entry.zRot();
    }

    /** 计算相机与载具之间的水平距离平方。 */
    private static double horizontalDistanceSquared(Vec3 first, Vec3 second) {
        double dx = first.x - second.x;
        double dz = first.z - second.z;
        return dx * dx + dz * dz;
    }

    /**
     * 已通过预算前裁剪的渲染上下文。
     *
     * @param entry 插值后的代理条目
     * @param cameraDistance 相机到代理的三维距离，单位格
     * @param cullingBox 覆盖静态主体的世界坐标裁剪包围盒
     * @param screenContribution 结构尺寸相对距离得到的屏幕贡献分数
     * @param fallbackHighModel 是否没有整模型 LOD、需要使用静态原模型回退
     * @param billboardPlan 服务端策略和本地资源共同生成的 Billboard 计划
     * @param projectionDemand 候选对远平面和离屏近裁剪面的需求
     */
    record CandidateContext(RVP_ClientRemoteVehicleVisualState.RenderEntry entry,
                            double cameraDistance, AABB cullingBox,
                            double screenContribution, boolean fallbackHighModel,
                            BillboardPlan billboardPlan, FarPlaneDemand projectionDemand) {
    }

    /** 渲染临时改写前的代理位置与三轴姿态。 */
    private static final class ProxyPose {
        /** 当前世界位置。 */
        private final Vec3 position;
        /** 上一帧 X 坐标。 */
        private final double xo;
        /** 上一帧 Y 坐标。 */
        private final double yo;
        /** 上一帧 Z 坐标。 */
        private final double zo;
        /** 当前俯仰角。 */
        private final float xRot;
        /** 当前偏航角。 */
        private final float yRot;
        /** 当前滚转角。 */
        private final float zRot;
        /** 上一帧俯仰角。 */
        private final float xRotO;
        /** 上一帧偏航角。 */
        private final float yRotO;
        /** 上一帧滚转角。 */
        private final float zRotO;
        /** 绘制前的完整目标包围盒；本体 remote 的 setPos 会把它重置为一格。 */
        private final AABB targetBounds;

        private ProxyPose(Vec3 position, double xo, double yo, double zo,
                          float xRot, float yRot, float zRot,
                          float xRotO, float yRotO, float zRotO, AABB targetBounds) {
            this.position = position;
            this.xo = xo;
            this.yo = yo;
            this.zo = zo;
            this.xRot = xRot;
            this.yRot = yRot;
            this.zRot = zRot;
            this.xRotO = xRotO;
            this.yRotO = yRotO;
            this.zRotO = zRotO;
            this.targetBounds = targetBounds;
        }

        /** 捕获代理原始状态。 */
        private static ProxyPose capture(AbstractVehicle proxy) {
            return new ProxyPose(proxy.position(), proxy.xo, proxy.yo, proxy.zo,
                    proxy.getXRot(), proxy.getYRot(), proxy.getZRot(),
                    proxy.xRotO, proxy.yRotO, proxy.zRotO, proxy.getBoundingBox());
        }

        /** 在渲染成功或异常后恢复代理状态，防止污染缓存。 */
        private void restore(AbstractVehicle proxy) {
            proxy.setPos(position);
            proxy.xo = xo;
            proxy.yo = yo;
            proxy.zo = zo;
            proxy.setXRot(xRot);
            proxy.setYRot(yRot);
            proxy.setZRot(zRot);
            proxy.xRotO = xRotO;
            proxy.yRotO = yRotO;
            proxy.zRotO = zRotO;
            proxy.setBoundingBox(targetBounds);
        }
    }
}
