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
import net.minecraftforge.eventbus.api.EventPriority;
import org.ywzj.rvp.client.render.RVP_VehicleRender;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.compat.RVP_WorldMotion;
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
    /** 远距载具独立批次的初始缓冲容量，缓冲不足时会由 BufferBuilder 自动扩容。 */
    private static final int REMOTE_BUFFER_INITIAL_CAPACITY = 256;
    /** 远距载具专用缓冲，防止切换投影时提交其他世界渲染器遗留的顶点。 */
    private static final MultiBufferSource.BufferSource REMOTE_BUFFERS =
            MultiBufferSource.immediate(new BufferBuilder(REMOTE_BUFFER_INITIAL_CAPACITY));
    /** 客户端受控诊断日志。 */
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 是否已经报告过当前运行期不受支持的投影，避免逐帧刷日志。 */
    private static boolean warnedUnsupportedProjection;
    /** 本帧已由远距计划接管的真实实体；保留对象引用，编号相同的代理不会误被隐藏。 */
    private static Map<Integer, Entity> loadedHandoverEntities = Map.of();
    /** 本帧远距计划，供热成像通道在实体阶段末尾复用同一选择与投影，不重新筛选。 */
    private static RVP_RemoteVehicleFramePlan worldPlan;
    /** 本帧通过可见性门禁的插值数据，供实体阶段之后的 HUD 读取。 */
    private static final List<RVP_ClientRemoteVehicleVisualState.RenderEntry> MARKERS = new ArrayList<>();

    public static Iterable<RVP_ClientRemoteVehicleVisualState.RenderEntry> markerEntries() {
        return MARKERS;
    }

    /** 本帧等待原生主体提交的可见备用项，按对象身份区分真实车和同编号代理。 */
    private static final Map<Entity, Standby> STANDBY = new IdentityHashMap<>();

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
            worldPlan = remotePlan;
            // 调用名单发布，在正常实体及 DH 真实载具保护层绘制前确定唯一来源。
            publishHandover(remotePlan);
            if (!dhRoute) {
                // 真车未提交时也可能发生补绘，提前取得这一帧的地形遮挡深度。
                if (remotePlan != null || !STANDBY.isEmpty()) RVP_WorldMotion.requestDepth();
                // 在原生实体遍历前开启地形补画收集。
                RVP_VehicleRender.beginWorldEntities();
                RVP_DhVehicleFrameCoordinator.clear();
                return;
            }
            // 调用本项目真实载具收集器，冻结客户端已加载载具的只读保护计划。
            var trackedPlan = RVP_DhTrackedVehicleCollector.collect(event);
            // DH 的 shouldRender 查询不能登记为主画面候选。
            RVP_VehicleRender.beginWorldEntities();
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
                clearWorldPlan();
            }
            return;
        }
    }

    /** 在本体 NORMAL 优先级热成像重绘前完成主画面交接，无需逐车查询 GL 帧缓冲。 */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void finishWorldEntities(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        // 地形编译与服务端实体配对独立，不能让邻块光照延迟藏掉近处已配对的车辆。
        RVP_VehicleRender.renderPendingTerrainVehicles(event);
        // 调用备用项结算，近车补画同样可以完成原生交接。
        finishStandby(event);
        if (RVP_DistantHorizonsCompatBootstrap.shouldPrepareDhRoute()) {
            // 调用本项目帧协调器：已由 DH 合成的帧跳过，CURRENT_PASS 降级只消费一次。
            RVP_DhVehicleFrameCoordinator.finishCurrentPassFallback(event);
            return;
        }
        // 调用本项目帧协调器，清除 DH 配置在帧中途关闭时遗留的未消费计划。
        RVP_DhVehicleFrameCoordinator.clear();
        if (worldPlan != null) {
            // 普通世界与热成像读取同一最终名单，普通输出仅由本阶段触发。
            renderPrepared(worldPlan, event.getCamera());
        }
    }

    /** 读取当前事件并建立不可变的候选、预算、投影与相机计划；没有目标时返回 null。 */
    public static RVP_RemoteVehicleFramePlan prepareFrame(RenderLevelStageEvent event) {
        MARKERS.clear();
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null || RVP_ClientConfig.getRemoteVehicleMaxRenderedVehicles() <= 0) {
            return null;
        }

        // 没有已授权样本时不建立候选、投影和预热集合。
        var entries = RVP_ClientRemoteVehicleVisualState.renderEntries(level, event.getPartialTick());
        if (entries.isEmpty()) return null;
        Vec3 cameraPosition = event.getCamera().getPosition();
        Matrix4f viewMatrix = event.getPoseStack().last().pose();
        // 相同相机和投影仅做一次视锥初始化。
        Frustum nativeFrustum = RVP_RemoteVehicleProjection.nativeFrustum(
                event.getProjectionMatrix(), viewMatrix, cameraPosition);
        // 调用客户端缩放状态辅助，每帧只计算一次是否以本地观瞄选项覆盖服务端 Billboard 策略。
        boolean preferModelRendering = RVP_ClientZoomState.shouldPreferRemoteVehicleModelRendering();
        boolean thermal = org.ywzj.vehicle.client.shader.ThermalHandler.isActive();
        // 调用状态层读取已校验的服务端策略，确保联机时本地 common 不覆盖高度阈值。
        var renderPolicy = RVP_ClientRemoteVehicleVisualState.renderPolicy();
        // 调用无 DH 类型入口，每帧读取 DH 实际地形开关，使游戏内切换立即影响高度过滤。
        boolean dhRenderingEnabled = RVP_DistantHorizonsCompatBootstrap.isDhRenderingEnabled();
        List<CandidateContext> preCandidates = new ArrayList<>();
        // 已获授权的备用代理沿用首轮预热预算，实体阶段结束后不再生成简化图。
        List<BillboardPlan> standbyPlans = new ArrayList<>();
        List<FarPlaneDemand> farPlaneDemands = new ArrayList<>();
        for (var entry : entries) {
            // 未通过无 DH 高度门槛的车辆只允许出现在实际视距内。两条分支只计算一次水平距离。
            boolean permitted = renderPolicy.allowsHeightAboveGround(entry.heightAboveGround(), dhRenderingEnabled)
                    ? RVP_ClientRemoteViewDistance.allowsVehiclePosition(entry.position(), entry::heightAboveGround)
                    : RVP_ClientRemoteViewDistance.withinViewDistance(entry.position());
            if (!permitted) continue;
            Entity local = level.getEntity(entry.entityId());
            // 自车和主动隐藏的实体不建立备用项，也不生成贴图或占用绘制预算。
            if (local != null && (local.isInvisible() || RVP_ClientRemoteViewDistance.isLocalVehicle(local))) continue;
            if (!Double.isFinite(entry.position().distanceToSqr(cameraPosition))) continue;
            MARKERS.add(entry);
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
            // 只为水平视距内的真实实体检查原生投影。
            boolean beyondRange = local != null && RVP_ClientRemoteViewDistance.isBeyondClientRange(local.position());
            boolean outsideNativeProjection = local != null && !beyondRange
                    && nativeFrustum != null && !nativeFrustum.isVisible(cullingBox);
            // 调用共用来源判断，本机载具始终保留原生显示。
            boolean preferNative = local != null && RVP_ClientRemoteViewDistance.keepsNativeSource(
                    false, beyondRange, RVP_ClientRemoteViewDistance.allowsNativeVehicle(local), outsideNativeProjection);
            // 原生热重绘按三维距离截断，远车同步按水平距离。高空目标有授权代理时一并交接两遍。
            if (preferNative && (!thermal || !(local instanceof AbstractVehicle car)
                    || org.ywzj.rvp.client.particle.RVP_ThermalParticleChannel.includesVehicle(car, cameraPosition))) {
                standbyPlans.add(billboardPlan);
                // 只保留预热结果，正常提交的车辆不做远距投影、LOD 评估或排序。
                awaitNative(local, new Standby(entry, cullingBox, billboardPlan));
                continue;
            }
            // 仅远距优先目标参与第一轮远平面规划。
            CandidateContext context = candidate(entry, cullingBox, billboardPlan, cameraPosition, viewMatrix);
            preCandidates.add(context);
            farPlaneDemands.add(context.projectionDemand());
        }
        if (preCandidates.isEmpty()) {
            // 调用已有每帧单张预算入口，在尚未跨出原生跟踪范围时准备备用简化图。
            RVP_RemoteVehicleBillboardManager.prepareOneSnapshot(standbyPlans);
            return null;
        }

        // 调用统一投影和预算筛选，第一轮可以使用全部名额。
        return selectFrame(event, level, preCandidates, farPlaneDemands, standbyPlans, List.of());
    }

    /** 只在需要提交时计算代理对离屏深度范围和屏幕面积的需求。 */
    private static CandidateContext candidate(RVP_ClientRemoteVehicleVisualState.RenderEntry entry,
                                               AABB bounds, BillboardPlan plan, Vec3 camera, Matrix4f view) {
        double size = bounds.getXsize();
        double distanceSquared = entry.position().distanceToSqr(camera);
        // 使用实际观察矩阵计算近端深度。
        FarPlaneDemand demand = RVP_RemoteVehicleProjection.demandForPosition(
                entry.position(), camera, view, Math.sqrt(3.0D) * size * 0.5D);
        return new CandidateContext(entry, Math.sqrt(distanceSquared), bounds,
                size * size / Math.max(1.0D, distanceSquared), plan, demand);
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

        // 先裁剪并预热一张可见快照，尚未就绪的目标不会占走其他可绘制车辆的名额。
        Frustum culling = remoteFrustum;
        preCandidates.removeIf(context -> !culling.isVisible(context.cullingBox()));
        if (standbyPlans != null) {
            List<BillboardPlan> warmup = new ArrayList<>(preCandidates.size() + standbyPlans.size());
            for (var context : preCandidates) warmup.add(context.billboardPlan());
            warmup.addAll(standbyPlans);
            // 复用每帧单张预热额度，补画不再生成快照。
            RVP_RemoteVehicleBillboardManager.prepareOneSnapshot(warmup);
        }
        Map<Integer, CandidateContext> contexts = new HashMap<>();
        List<RVP_RemoteVehicleRenderBudget.Candidate> budgetCandidates = new ArrayList<>();
        for (CandidateContext context : preCandidates) {
            var entry = context.entry();
            if (projectionPlan == null && level.getEntity(entry.entityId()) != null) continue;
            budgetCandidates.add(new RVP_RemoteVehicleRenderBudget.Candidate(entry.entityId(),
                    context.cameraDistance() * context.cameraDistance(), context.screenContribution(), false));
            contexts.put(entry.entityId(), context);
        }

        // 先按屏幕贡献排序，按需选级，避免为预算外车辆提前创建 LOD 实例。
        var selected = RVP_RemoteVehicleRenderBudget.selectReady(budgetCandidates, reserved,
                RVP_ClientConfig.getRemoteVehicleMaxRenderedVehicles(),
                RVP_ClientConfig.getRemoteVehicleMaxFallbackHighModels(),
                item -> readyCandidate(item, contexts.get(item.entityId())));
        if (selected.isEmpty()) return null;

        List<FarPlaneDemand> selectedProjectionDemands = selected.stream()
                .map(candidate -> contexts.get(candidate.entityId()))
                .filter(java.util.Objects::nonNull)
                .map(CandidateContext::projectionDemand)
                .toList();
        // 调用投影规划器，仅按最终预算目标重建 near/far，避免屏外或已淘汰候选降低离屏深度精度。
        projectionPlan = RVP_RemoteVehicleProjection
                .plan(event.getProjectionMatrix(), selectedProjectionDemands)
                .orElse(projectionPlan);

        PoseStack savedPoseStack = new PoseStack();
        savedPoseStack.mulPoseMatrix(new Matrix4f(event.getPoseStack().last().pose()));
        return new RVP_RemoteVehicleFramePlan(level, selected, contexts, cameraPosition,
                new org.joml.Quaternionf(event.getCamera().rotation()), savedPoseStack,
                projectionPlan, event.getPartialTick());
    }

    /** 已通过视锥的候选按实际可绘制资源分类，返回空表示本帧不能接管。 */
    private static RVP_RemoteVehicleRenderBudget.Candidate readyCandidate(
            RVP_RemoteVehicleRenderBudget.Candidate item, CandidateContext context) {
        var entry = context.entry();
        var proxy = entry.proxy();
        if (proxy.centerOffset == null) return null;
        var plan = context.billboardPlan();
        boolean highModel;
        // 与绘制路径复用同一帧选级缓存，近距离没有命中任何规则时按原模型计费。
        if (RVP_RemoteVehicleBillboardManager.usesNormalModelPath(plan)) {
            var lod = RVP_LodModelManager.resolveRemote(proxy, context.cameraDistance(), entry.heightAboveGround());
            if (lod != null && (lod.texture == null || !lod.model.hasBakedModel())) return null;
            highModel = lod == null;
        } else {
            // 刚刚预热成功的图优先于高模回退。
            highModel = !RVP_RemoteVehicleBillboardManager.hasTexture(plan);
            if (!RVP_RemoteVehicleBillboardManager.isReadyForHandover(plan, !highModel)) return null;
        }
        if (highModel) {
            var display = ClientAssetsManager.INSTANCE.getVehicleDisplay(proxy.getDisplayId()).orElse(null);
            if (display == null || display.getModel() == null || !display.getModel().hasBakedModel()
                    || display.getTexture() == null || proxy.getVehicleModelInstance() == null) return null;
        }
        return highModel ? new RVP_RemoteVehicleRenderBudget.Candidate(item.entityId(),
                item.distanceSquared(), item.screenContribution(), true) : item;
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
    static void awaitNative(Entity vehicle, Standby context) {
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
        var early = worldPlan;
        int total = RVP_ClientConfig.getRemoteVehicleMaxRenderedVehicles();
        int high = RVP_ClientConfig.getRemoteVehicleMaxFallbackHighModels();
        // 已经写回 DH 或已抑制原生主体的目标不能撤销。未绘制的远端项可以让位给交接车辆。
        var locked = early == null ? List.<RVP_RemoteVehicleRenderBudget.Candidate>of()
                : RVP_DhVehicleFrameCoordinator.hasComposited() ? early.selected()
                : early.selected().stream().filter(item -> loadedHandoverEntities.containsKey(item.entityId())).toList();
        if (locked.size() >= total) {
            STANDBY.clear();
            return;
        }
        List<CandidateContext> pending = new ArrayList<>(STANDBY.size());
        List<FarPlaneDemand> demands = new ArrayList<>(STANDBY.size());
        for (var item : STANDBY.values()) {
            // 只为尚未提交的真实实体建立补画上下文。
            var context = candidate(item.entry(), item.bounds(), item.plan(), event.getCamera().getPosition(),
                    event.getPoseStack().last().pose());
            pending.add(context);
            demands.add(context.projectionDemand());
        }
        STANDBY.clear();
        // 调用首轮相同的筛选规则，禁止第二次生成动态快照。
        var extra = selectFrame(event, level, pending, demands, null, locked);
        if (extra == null) return;
        // 已排序的首轮目标按剩余额度截取，合并后只提交一次。
        worldPlan = early == null ? extra : early.append(RVP_RemoteVehicleRenderBudget.retainEarly(
                early.selected(), locked, extra.selected(), total, high), extra, event.getProjectionMatrix());
        publishHandover(worldPlan);
        if (RVP_DistantHorizonsCompatBootstrap.shouldPrepareDhRoute()
                && !RVP_DhVehicleFrameCoordinator.updatePendingRemote(worldPlan)) {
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
        MARKERS.clear();
        clearWorldPlan();
    }

    // HUD 在 AFTER_LEVEL 之后才读取本帧蓝标。
    private static void clearWorldPlan() {
        // 清除可能因中断而未结算的地形候选。
        RVP_VehicleRender.clearWorldEntities();
        STANDBY.clear();
        loadedHandoverEntities = Map.of();
        worldPlan = null;
    }

    /** 返回本帧远距计划，供热成像通道在热缓冲写入远端热源；不改变普通绘制状态。 */
    static RVP_RemoteVehicleFramePlan framePlanForThermal() {
        return worldPlan;
    }

    /** 热成像通道：复用本帧远距计划，把已选中的远距载具以全亮重画到热缓冲。 */
    static void renderThermalPrepared(RVP_RemoteVehicleFramePlan framePlan, Camera camera) {
        if (framePlan == null || framePlan.selectedCount() == 0 || framePlan.projectionPlan() == null) {
            return;
        }
        ProjectionPlan plan = framePlan.projectionPlan();
        RVP_RemoteWorldRenderPass.renderVehicles(new Matrix4f(RenderSystem.getProjectionMatrix()), plan, camera, true,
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
        RVP_RemoteWorldRenderPass.renderVehicles(new Matrix4f(RenderSystem.getProjectionMatrix()),
                plan, camera, false, () -> renderSelected(framePlan.level(), framePlan.selected(), framePlan.contexts(),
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
                    // 只记录本帧实际绘制的编号；火控仍按当前世界、快照授权和真实实体重新解析。
                    RVP_ClientOpticalState.recordRenderedEntity(
                            loadedHandoverEntities.getOrDefault(candidate.entityId(), context.entry.proxy()));
                }
            }
        } finally {
            // 调用本体模型写入所使用的 RVP 隔离缓冲提交入口，确保扩展状态恢复前完成 GPU 绘制。
            REMOTE_BUFFERS.endBatch();
        }
    }

    /** 直接绘制 LOD 或原模型主体，不进入本体完整 EntityRenderer。 */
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
        int packedLight = normalizeRemoteLight(packedLightOverride >= 0
                ? packedLightOverride : packedLight(level, entry), entry.destroyed());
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
        } else if (lodState.pose != null) {
            // 对动态档使用同一组已插值部件转角，避免代理切档时回到绑定姿态。
            RVP_ClientRemoteVehicleVisualState.applyPartRotations(proxy, entry.rotatableParts());
            lodState.pose.applyRemote(proxy);
            RVP_StateBoneHider.apply(proxy, instance);
            RVP_DistanceBoneHider.apply(proxy, instance, context.cameraDistance);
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

    /** 在基础高模路径应用方案 A 的部件姿态，与显式动态 LOD 共用代理状态。 */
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

    /** 与远景地形一样只取天空光，让光照贴图体现昼夜，不额外给车辆补方块光。 */
    public static int unloadedLight(ClientLevel level) {
        return LightTexture.pack(0, level.dimensionType().hasSkyLight() ? 15 : 0);
    }

    private static int packedLight(ClientLevel level, RVP_ClientRemoteVehicleVisualState.RenderEntry entry) {
        Entity local = loadedHandoverEntities.get(entry.entityId());
        var offset = entry.proxy().centerOffset;
        BlockPos probe = BlockPos.containing(local != null ? local.getLightProbePosition(1.0F)
                : entry.position().add(offset.x, offset.y, offset.z));
        if (level.getChunkSource().getChunkNow(probe.getX() >> 4, probe.getZ() >> 4) == null) {
            return unloadedLight(level);
        }
        return local != null ? Minecraft.getInstance().getEntityRenderDispatcher().getPackedLightCoords(local, 1.0F)
                : LevelRenderer.getLightColor(level, probe);
    }

    /** 与原生载具两遍绘制一致，仅将残骸的两个光照分量各压暗一次。 */
    static int normalizeRemoteLight(int sampledLight, boolean destroyed) {
        if (!destroyed) return sampledLight;
        return LightTexture.pack((int) (LightTexture.block(sampledLight) / 1.5F),
                (int) (LightTexture.sky(sampledLight) / 1.5F));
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

    /** 原生实体未确认前只保存样本、裁剪盒和预热计划。 */
    record Standby(RVP_ClientRemoteVehicleVisualState.RenderEntry entry, AABB bounds, BillboardPlan plan) { }

    /**
     * 已通过预算前裁剪的渲染上下文。
     *
     * @param entry 插值后的代理条目
     * @param cameraDistance 相机到代理的三维距离，单位格
     * @param cullingBox 覆盖静态主体的世界坐标裁剪包围盒
     * @param screenContribution 结构尺寸相对距离得到的屏幕贡献分数
     * @param billboardPlan 服务端策略和本地资源共同生成的 Billboard 计划
     * @param projectionDemand 候选对远平面和离屏近裁剪面的需求
     */
    record CandidateContext(RVP_ClientRemoteVehicleVisualState.RenderEntry entry,
                            double cameraDistance, AABB cullingBox,
                            double screenContribution,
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
