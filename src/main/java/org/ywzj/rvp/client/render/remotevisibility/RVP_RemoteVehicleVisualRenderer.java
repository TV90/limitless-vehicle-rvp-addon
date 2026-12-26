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
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** 准备并绘制服务端授权的远距载具静态主体，允许同一计划输出到不同目标缓冲。 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_RemoteVehicleVisualRenderer {
    /** 客户端没有目标区块时使用的受控中性光照。 */
    private static final int UNLOADED_CHUNK_LIGHT = LightTexture.pack(8, 10);
    /** 摧毁残骸在取不到有效光照时使用的受控中性光照，避免纯黑采样。 */
    private static final int DESTROYED_NEUTRAL_LIGHT = LightTexture.pack(5, 6);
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
    /** 本帧远距计划，供热成像通道在实体阶段末尾复用同一选择与投影，不重新筛选。 */
    private static RVP_RemoteVehicleFramePlan thermalFramePlan;

    /** 本帧等待原生主体提交的可见备用项，按对象身份区分真实车和同编号代理。 */
    private static final Map<Entity, CandidateContext> STANDBY = new IdentityHashMap<>();

    private RVP_RemoteVehicleVisualRenderer() {
    }

    /**
     * 两条路由都在实体绘制前确定远距优先项，实体阶段后补齐未提交的备用项；普通输出仍保持 AFTER_ENTITIES，DH 输出沿用原通道。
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
            // 保存本帧计划，热成像通道只读复用，不重复筛选、预算或生成快照。
            thermalFramePlan = remotePlan;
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
                thermalFramePlan = null;
            }
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        // 地形编译与服务端实体配对独立，不能让邻块光照延迟藏掉近处已配对的车辆。
        org.ywzj.rvp.client.render.RVP_VehicleRender.renderPendingTerrainVehicles(event);
        // 调用备用项结算，近车补画同样可以完成原生交接。
        finishStandby(event);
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
        // 已获授权的备用代理沿用首轮预热预算，实体阶段结束后不再生成简化图。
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
            // 无实体、本机座车和水平视距外目标不需要额外构建原生视锥。
            boolean ownVehicle = local != null && RVP_ClientRemoteViewDistance.isLocalVehicle(local);
            boolean beyondRange = local != null && RVP_ClientRemoteViewDistance.isBeyondClientRange(local.position());
            boolean outsideNativeProjection = local != null && !ownVehicle && !beyondRange
                    && RVP_RemoteVehicleProjection.isOutsideNativeProjection(
                            event.getProjectionMatrix(), viewMatrix, cameraPosition, cullingBox);
            // 调用共用来源判断，本机载具始终保留原生显示。
            boolean preferNative = local != null && RVP_ClientRemoteViewDistance.keepsNativeSource(
                    ownVehicle, beyondRange, RVP_ClientRemoteViewDistance.allowsNativeVehicle(local), outsideNativeProjection);
            if (preferNative) {
                standbyPlans.add(billboardPlan);
                // 已通过原生投影判断，补画时统一按远距实际投影裁剪。
                if (ownVehicle || local.isInvisible()) continue;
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
            CandidateContext context = new CandidateContext(entry, cameraDistance, cullingBox,
                    contribution, fallbackHighModel, billboardPlan, projectionDemand);
            if (preferNative) {
                // 登记本帧备用项，等待原生主体提交。
                awaitNative(local, context);
                continue;
            }
            preCandidates.add(context);
            farPlaneDemands.add(projectionDemand);
        }
        if (preCandidates.isEmpty()) {
            // 调用已有每帧单张预算入口，在尚未跨出原生跟踪范围时准备备用简化图。
            RVP_RemoteVehicleBillboardManager.prepareOneSnapshot(standbyPlans);
            return null;
        }

        // 调用统一投影和预算筛选，第一轮可以使用全部名额。
        return selectFrame(event, level, preCandidates, farPlaneDemands, standbyPlans, List.of());
    }

    /** 首轮与补画共用投影、视锥和资源判断。补画复用首轮预热结果。 */
    private static RVP_RemoteVehicleFramePlan selectFrame(RenderLevelStageEvent event, ClientLevel level,
            List<CandidateContext> preCandidates, List<FarPlaneDemand> farPlaneDemands,
            List<BillboardPlan> standbyPlans, List<RVP_RemoteVehicleRenderBudget.Candidate> reserved) {
        Vec3 cameraPosition = event.getCamera().getPosition();
        Matrix4f viewMatrix = event.getPoseStack().last().pose();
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

        List<RVP_RemoteVehicleRenderBudget.Candidate> selected = RVP_RemoteVehicleRenderBudget.selectRemaining(
                budgetCandidates, reserved,
                RVP_ClientConfig.getRemoteVehicleMaxRenderedVehicles(),
                RVP_ClientConfig.getRemoteVehicleMaxFallbackHighModels());
        if (selected.isEmpty()) {
            // 调用相同预算入口，即使远距候选在视锥外也继续预热近距备用图。
            if (standbyPlans != null) RVP_RemoteVehicleBillboardManager.prepareOneSnapshot(standbyPlans);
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

        if (standbyPlans != null) {
            List<BillboardPlan> selectedBillboardPlans = new ArrayList<>(selected.stream()
                    .map(candidate -> contexts.get(candidate.entityId()))
                    .filter(java.util.Objects::nonNull)
                    .map(CandidateContext::billboardPlan)
                    .toList());
            // 远距可见目标优先，备用图排在后面；合并后仍然每次最多生成一张图。
            selectedBillboardPlans.addAll(standbyPlans);
            // 调用独立 Billboard 管理器，在切换远距投影前按预算优先级预热至多一张动态快照。
            RVP_RemoteVehicleBillboardManager.prepareOneSnapshot(selectedBillboardPlans);
        }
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

    /** 记录本帧可补画的代理，只有对应实体实际提交才撤下。 */
    static void awaitNative(Entity vehicle, CandidateContext context) {
        STANDBY.put(vehicle, context);
    }

    /** 仅对本帧存在备用代理的真实实体核实原生提交。 */
    public static boolean awaitingNative(Entity vehicle) {
        return STANDBY.containsKey(vehicle);
    }

    /** 原生主体已提交或 DH 保护层已合成时取消备用绘制。 */
    public static void confirmNative(Entity vehicle) {
        STANDBY.remove(vehicle);
    }

    /** 只处理没有提交主体的可见备用项。正常交接时不再做投影和排序。 */
    private static void finishStandby(RenderLevelStageEvent event) {
        if (STANDBY.isEmpty()) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        var early = thermalFramePlan;
        var reserved = early == null ? List.<RVP_RemoteVehicleRenderBudget.Candidate>of() : early.selected();
        if (reserved.size() >= RVP_ClientConfig.getRemoteVehicleMaxRenderedVehicles()) return;
        List<CandidateContext> pending = new ArrayList<>(STANDBY.values());
        STANDBY.clear();
        // 调用首轮相同的选取规则，禁止第二次生成动态快照。
        var extra = selectFrame(event, level, pending,
                pending.stream().map(CandidateContext::projectionDemand).toList(), null, reserved);
        if (extra == null) return;
        // 调用帧计划合并，普通世界与热成像都只消费一次完整名单。
        thermalFramePlan = early == null ? extra : early.append(extra, event.getProjectionMatrix());
        publishHandover(thermalFramePlan);
        if (!RVP_DistantHorizonsCompatBootstrap.shouldPrepareDhRoute()) {
            preparedWorldFrame = thermalFramePlan;
        } else if (!RVP_DhVehicleFrameCoordinator.updatePendingRemote(thermalFramePlan)) {
            // DH 已经写回时只补未提交的新增项，避免重放整帧。
            renderPrepared(extra, event.getCamera());
        }
    }

    /** 仅隐藏当前世界中被本帧远距计划接管的同一个真实对象。 */
    public static boolean ownsLoadedEntity(Entity entity) {
        return loadedHandoverEntities.get(entity.getId()) == entity;
    }

    /** 丢弃未消费计划及真实实体引用，供帧结束和退出连接共用。 */
    public static void clearHandover() {
        preparedWorldFrame = null;
        STANDBY.clear();
        loadedHandoverEntities = Map.of();
        thermalFramePlan = null;
    }

    /** 返回本帧远距计划，供热成像通道在热缓冲写入远端热源；不改变普通绘制状态。 */
    static RVP_RemoteVehicleFramePlan framePlanForThermal() {
        return thermalFramePlan;
    }

    /** 热成像通道：复用本帧远距计划，把已选中的远距载具以全亮重画到热缓冲。 */
    static void renderThermalPrepared(RVP_RemoteVehicleFramePlan framePlan, Camera camera) {
        if (framePlan == null || framePlan.selectedCount() == 0 || framePlan.projectionPlan() == null) {
            return;
        }
        ProjectionPlan plan = framePlan.projectionPlan();
        RVP_RemoteWorldRenderPass.render(new Matrix4f(RenderSystem.getProjectionMatrix()), plan, camera,
                () -> renderSelected(framePlan.level(), framePlan.selected(), framePlan.contexts(),
                        framePlan.cameraPosition(), framePlan.cameraOrientation(), framePlan.poseStack(), RVP_RemoteThermalRenderer.THERMAL_PACKED_LIGHT));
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
                    framePlan.cameraPosition(), framePlan.cameraOrientation(), framePlan.poseStack(), -1);
            return;
        }
        // 调用共用世界通道，DH 是否存在不影响普通路径；内部回调只向已准备的离屏目标提交。
        RVP_RemoteWorldRenderPass.render(new Matrix4f(RenderSystem.getProjectionMatrix()),
                plan, camera, () -> renderSelected(framePlan.level(), framePlan.selected(), framePlan.contexts(),
                        framePlan.cameraPosition(), framePlan.cameraOrientation(), framePlan.poseStack(), -1));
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
                    framePlan.cameraPosition(), framePlan.cameraOrientation(), framePlan.poseStack(), -1);
            return;
        }
        // 调用 RVP 渲染作用域，在隔离批次期间临时应用并最终恢复投影与完整雾状态。
        try (RVP_RemoteVehicleRenderScope ignored =
                     RVP_RemoteVehicleRenderScope.open(projectionPlan, camera, forceProjection)) {
            renderSelected(framePlan.level(), framePlan.selected(), framePlan.contexts(),
                    framePlan.cameraPosition(), framePlan.cameraOrientation(), framePlan.poseStack(), -1);
        }
    }

    /** 在当前投影和雾状态下写入并提交隔离的远距载具批次。 */
    private static void renderSelected(ClientLevel level,
                                       List<RVP_RemoteVehicleRenderBudget.Candidate> selected,
                                       Map<Integer, CandidateContext> contexts,
                                       Vec3 cameraPosition,
                                       org.joml.Quaternionf cameraOrientation,
                                       PoseStack poseStack,
                                       int packedLightOverride) {
        try {
            for (RVP_RemoteVehicleRenderBudget.Candidate candidate : selected) {
                CandidateContext context = contexts.get(candidate.entityId());
                if (context != null && renderVehicle(level, context, cameraPosition, cameraOrientation,
                        poseStack, REMOTE_BUFFERS, packedLightOverride) && packedLightOverride < 0) {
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
                                         PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                         int packedLightOverride) {
        RVP_ClientRemoteVehicleVisualState.RenderEntry entry = context.entry;
        AbstractVehicle proxy = entry.proxy();
        BaseDisplay display = ClientAssetsManager.INSTANCE
                .getVehicleDisplay(proxy.getDisplayId()).orElse(null);
        if (display == null || proxy.centerOffset == null) {
            return false;
        }

        // packedLightOverride 由热成像通道传入全亮值；普通远距路径仍使用受控世界光照。
        int packedLight = packedLightOverride >= 0
                ? packedLightOverride : packedLight(level, entry.position(), entry.destroyed());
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
        // 调用 RVP 等价动画入口，让主体模型中的部件绑定读取代理当前状态；开关变化通过代理重建直接到终态。
        org.ywzj.rvp.client.render.RVP_AnimationPose.apply(proxy, 1.0F, instance, false);
        // 调用 RVP 状态骨与距离骨规则，保持起落架隐藏和既有远距骨骼配置生效。
        RVP_StateBoneHider.apply(proxy, instance);
        RVP_DistanceBoneHider.apply(proxy, instance, cameraDistance);
    }

    /** 已加载区块读取世界光照；未加载区块或纯黑采样使用中性光照，避免远景地形模组下整机发黑。 */
    private static int packedLight(ClientLevel level, Vec3 position, boolean destroyed) {
        BlockPos blockPos = BlockPos.containing(position);
        // ClientLevel.hasChunkAt 不保证区块真的在客户端缓存，必须实际查询区块源，否则会把未加载区块的 0 光照乘到车上。
        boolean chunkLoaded = level.getChunkSource().getChunkNow(
                blockPos.getX() >> 4, blockPos.getZ() >> 4) != null;
        int sampled = chunkLoaded ? LevelRenderer.getLightColor(level, blockPos) : UNLOADED_CHUNK_LIGHT;
        return normalizeRemoteLight(sampled, destroyed);
    }

    /** 超视距取光规范化：区块未加载或光照双零时不使用纯黑，残骸压暗后也不允许落成纯黑。 */
    static int normalizeRemoteLight(int sampledLight, boolean destroyed) {
        int blockLight = LightTexture.block(sampledLight);
        int skyLight = LightTexture.sky(sampledLight);
        if (blockLight == 0 && skyLight == 0) {
            return destroyed ? DESTROYED_NEUTRAL_LIGHT : UNLOADED_CHUNK_LIGHT;
        }
        if (!destroyed) {
            return sampledLight;
        }
        int reducedBlock = (int) (blockLight / 1.5F);
        int reducedSky = (int) (skyLight / 1.5F);
        if (reducedBlock == 0 && reducedSky == 0) {
            return DESTROYED_NEUTRAL_LIGHT;
        }
        return LightTexture.pack(reducedBlock, reducedSky);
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
