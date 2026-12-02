package org.ywzj.rvp.client.render.remotevisibility;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.state.RVP_ClientProjectileRenderInterpolator;
import org.ywzj.rvp.client.state.RVP_ClientHitlState;
import org.ywzj.rvp.client.particle.RVP_ParticleProjectileEmitter;
import org.ywzj.rvp.client.particle.RVP_TrailLifetimeGate;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteAmmoVisualState;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientVirtualMissileVisualState;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteViewDistance;
import org.ywzj.rvp.client.render.RVP_BedrockProjectileEntityRenderer;
import org.ywzj.rvp.client.render.RVP_BulletEntityRenderer;
import org.ywzj.rvp.entity.projectile.RVP_BombEntity;
import org.ywzj.rvp.entity.projectile.RVP_BulletEntity;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.entity.projectile.RVP_RocketEntity;
import org.ywzj.rvp.weapon.data.RVP_EffectsData;
import org.ywzj.rvp.weapon.visual.RVP_RocketFlameRuntimeTuning;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.client.resource.ClientAssetsManager;
import org.ywzj.vehicle.all.AllConfigs;
import org.ywzj.vehicle.client.resource.InternalAssets;
import org.ywzj.vehicle.client.resource.vehicle.VehicleDisplay;
import org.ywzj.vehicle.entity.weapon.AmmoEntity;
import org.ywzj.vehicle.resource.BedrockModelLoader;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.weapon.MissileEntity;
import org.ywzj.vehicle.entity.weapon.RocketEntity;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection.FarPlaneDemand;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteVehicleProjection.ProjectionPlan;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

/** 负责远距弹药绘制、普通克隆纯粒子采样、运动朝向和发动机尾迹。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_RemoteAmmoVisualRenderer {
    /** 无条件弹药可视边界，单位格。 */
    public static final double UNCONDITIONAL_RANGE = 64.0D * 16.0D;
    /** 弹药视觉最远边界，单位格。 */
    public static final double EXTENDED_RANGE = 256.0D * 16.0D;
    /** 弹药视觉最低离地高度，供既有界面展示规则复用。 */
    public static final double MIN_AGL = 100.0D;
    /** 无条件弹药可视边界平方。 */
    private static final double UNCONDITIONAL_RANGE_SQ = UNCONDITIONAL_RANGE * UNCONDITIONAL_RANGE;
    /** 弹药视觉最远边界平方。 */
    private static final double EXTENDED_RANGE_SQ = EXTENDED_RANGE * EXTENDED_RANGE;
    /** 远程弹体及喷口尾迹参与远平面计算的包围半径，单位格。 */
    private static final double REMOTE_AMMO_CULL_RADIUS = 32.0D;
    /** 单次远程补线最多生成的尾迹粒子数，防止位置快照跳变造成瞬时粒子洪峰。 */
    private static final int MAX_TRAIL_PARTICLES_PER_SPAWN = 8;
    /** 单个远程弹药允许缓存的待补尾迹线段数，避免异常断包导致队列无限增长。 */
    private static final int MAX_PENDING_TRAIL_SEGMENTS = 32;
    /** 单个远程弹药允许缓存的待补路径长度，单位格；超过后以当前位置重新播种。 */
    private static final double MAX_PENDING_TRAIL_DISTANCE = 1024.0D;
    /** 路径线段的最小有效长度平方，过滤远程插值产生的浮点噪声。 */
    private static final double MIN_TRAIL_SEGMENT_DISTANCE_SQ = 1.0E-8D;
    /** 尾迹粒子之间的最小安全间距，单位格，防止异常配置造成零步长循环。 */
    private static final double MIN_TRAIL_SPACING = 0.25D;
    /** 远程授权快照缺失后的尾迹宽限时间，单位 Tick。 */
    private static final long TRAIL_AUTHORIZATION_GRACE_TICKS = 10L;
    /** 与本体 serverEntities 清理同源的收包保留倍数，不采用更短的雷达接管窗口。 */
    private static final int REMOTE_SAMPLE_RETENTION_MULTIPLIER = 5;
    /** 按弹药实体 ID 保存的尾迹采样状态。 */
    private static final Map<Integer, TrailState> TRAIL_STATES = new HashMap<>();
    /** 当前尾迹状态所属维度。 */
    private static ResourceLocation trailDimension;
    /** 弹体专用缓冲，不能在离屏投影下提交普通实体遗留的顶点。 */
    private static final MultiBufferSource.BufferSource REMOTE_BUFFERS =
            MultiBufferSource.immediate(new BufferBuilder(256));
    /** 本帧是否存在需要让粒子阶段使用远平面的远程弹药或尾迹状态。 */
    private static boolean remoteAmmoProjectionNeeded;
    /** 已排出的远距粒子可在模型撤销后继续消散，这段时间仍需粒子远平面。 */
    private static long particleFarPlaneUntilTick = Long.MIN_VALUE;
    /** 纯粒子按消散到期刻合并真实采样位置；移动相机时重算距离，近来源不续期旧远范围。 */
    private static final Map<Long, AABB> particleProjectionBounds = new HashMap<>();
    /** 落地后计时的尾迹在实际寿命门打开前保持位置范围；门对象隔离旧来源，禁止重入重新冻结。 */
    private static final Map<RVP_TrailLifetimeGate, ParticleProjectionHold> frozenParticleProjectionBounds = new HashMap<>();
    /** 虚拟显示最大视觉距离，真实远程分支的授权范围仍保持原值。 */
    private static final double VIRTUAL_VISUAL_RANGE = 8192;
    /** 本帧实际模型与仍在消散的历史尾迹需要的三维距离，单位格；不代表授权半径。 */
    private static double projectionDistance;
    /** 本帧交给扩展远平面绘制的真实弹药；对象引用保证同编号的远程克隆不被误隐藏。 */
    private static Map<Integer, Entity> loadedHandoverEntities = Map.of();
    /** 实体阶段前冻结的普通来源与显示位置；投影规划和实际模型提交共用这份采样。 */
    private static List<AmmoRenderEntry> preparedAmmoEntries = List.of();
    /** 模型阶段冻结的完整需求；远粒子阶段原样复用距离、半径与安全余量。 */
    private static List<FarPlaneDemand> frameProjectionDemands = List.of();

    private RVP_RemoteAmmoVisualRenderer() {
    }

    /** 在正常实体之后绘制服务端授权的远程弹药克隆。 */
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            // 调用帧前交接准备，在正常实体绘制之前选择唯一显示来源。
            prepareLoadedHandover(event);
            return;
        }
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            // 调用帧末清理，之后的离屏预览不沿用本帧真实弹药引用。
            clearHandover();
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }
        Vec3 cameraPos = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = REMOTE_BUFFERS;
        EntityRenderDispatcher dispatcher = minecraft.getEntityRenderDispatcher();
        ResourceLocation currentDimension = minecraft.level.dimension().location();
        if (!currentDimension.equals(trailDimension)) {
            TRAIL_STATES.clear();
            trailDimension = currentDimension;
        }

        // 调用统一姿态的实际三维距离，8192 只是水平授权边界，不能裁掉正上方的高空弹。
        double virtualDistance = RVP_ClientVirtualMissileVisualState.farPlaneDistance(cameraPos, event.getPartialTick());
        // 调用相同需求保持入口，先保持既有虚拟来源与已排出尾迹的规则。
        projectionDistance = resolveProjectionDistance(ordinaryProjectionDistance(cameraPos, preparedAmmoEntries),
                virtualDistance, projectionDistance,
                org.ywzj.rvp.client.light.RVP_RocketTrailManager.INSTANCE.hasActive()
                        || minecraft.level.getGameTime() <= particleFarPlaneUntilTick);

        // 调用既有唯一来源选择一次，并让后续绘制复用结果；空批次无需执行全屏复制和合成。
        var virtualSources = RVP_ClientVirtualMissileVisualState.renderSources(event.getPartialTick());
        // 调用位置需求入口；每份需求直接来自随后提交的冻结位置，较近虚拟模型也不能被新 near 裁掉。
        List<FarPlaneDemand> demands = new ArrayList<>(ordinaryProjectionDemands(cameraPos,
                event.getPoseStack().last().pose(), preparedAmmoEntries));
        for (var visual : virtualSources) {
            demands.add(RVP_RemoteVehicleProjection.demandForPosition(visual.entity().position(),
                    cameraPos, event.getPoseStack().last().pose(), REMOTE_AMMO_CULL_RADIUS));
        }
        // 历史尾迹与虚拟来源独立规则只抬高 far，不参与本批模型的最近前缘计算。
        demands.add(new FarPlaneDemand(projectionDistance, REMOTE_AMMO_CULL_RADIUS));
        // 纯粒子按各自的到期窗口保持实际距离，复用同一帧模型/远粒子需求，不延续过期大 far。
        demands.add(new FarPlaneDemand(retainedParticleProjectionDistance(minecraft.level.getGameTime(), cameraPos), REMOTE_AMMO_CULL_RADIUS));
        frameProjectionDemands = List.copyOf(demands);
        // 调用现有规划器，按实际位置计入三维距离、现有模型半径和安全余量。
        Optional<ProjectionPlan> projectionPlan = RVP_RemoteVehicleProjection.plan(
                event.getProjectionMatrix(), frameProjectionDemands);
        for (AmmoRenderEntry entry : preparedAmmoEntries) {
            if (entry.loaded()) {
                // 真实高空纯粒子只登记消散投影；本帧没有模型顶点也不重复发射。
                retainParticleProjection(entry, minecraft.level.getGameTime());
            } else {
                // 采样不依赖普通模型提交或离屏绘制是否成功；真实实体的粒子继续只由实体 Tick 生成。
                emitAuthorizedParticleClone(minecraft, entry, currentDimension);
            }
        }
        boolean hasAmmoSources = !virtualSources.isEmpty() || !preparedAmmoEntries.isEmpty();
        remoteAmmoProjectionNeeded = false;
        Runnable draw = () -> {
            try {
                remoteAmmoProjectionNeeded = renderRemoteAmmoEntities(minecraft, cameraPos, poseStack,
                        buffers, dispatcher, currentDimension, event, virtualSources);
            } finally {
                // 调用隔离缓冲最终提交；本体喷焰也可能写进这里，异常时仍在匹配的投影/FBO 内清空批次。
                buffers.endBatch();
            }
        };
        if (hasAmmoSources && projectionPlan.isPresent()) {
            // 调用共用离屏通道，先准备前景遮挡，再覆盖模型和立即提交喷焰的实际绘制窗口。
            RVP_RemoteWorldRenderPass.render(event.getProjectionMatrix(), projectionPlan.get(), event.getCamera(), draw);
        } else if (hasAmmoSources) {
            // 非标准投影无法安全扩展时保留原绘制路径，不因投影诊断失败阻断近距弹体显示。
            draw.run();
        }
        // 虚拟弹步行也绘制；已经排出的体积烟/粒子不能随模型退出而被远平面裁掉。
        remoteAmmoProjectionNeeded = needsParticleProjection(hasAmmoSources, remoteAmmoProjectionNeeded, !TRAIL_STATES.isEmpty()
                || org.ywzj.rvp.client.light.RVP_RocketTrailManager.INSTANCE.hasActive()
                || retainsParticleProjection(minecraft.level.getGameTime()));
        Iterator<Integer> trailIterator = TRAIL_STATES.keySet().iterator();
        while (trailIterator.hasNext()) {
            int id = trailIterator.next();
            TrailState trail = TRAIL_STATES.get(id);
            var remote = LocalVehiclePlayer.instance.serverEntities.get(id);
            boolean virtual = RVP_ClientVirtualMissileVisualState.hasIdentity(id, trail.flightUuid);
            boolean real = remote != null && remote.entity != null && remote.entity.getUUID().equals(trail.flightUuid)
                    && RVP_ClientRemoteAmmoVisualState.containsForTrail(currentDimension, id, minecraft.level.getGameTime());
            if (!virtual && !real) {
                trailIterator.remove();
            }
        }
    }

    /** 原版粒子保持原投影；补绘 far 外区间，避免 Fabulous 后绑 particlesTarget 覆盖自有目标。 */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRenderDistantParticles(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || !remoteAmmoProjectionNeeded) {
            return;
        }
        remoteAmmoProjectionNeeded = false;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }
        // 调用区间投影规划器，以原世界 far 为 near；近景已经由原版提交，不能再次混合。
        Optional<ProjectionPlan> projectionPlan = RVP_RemoteVehicleProjection.planDistantParticles(
                event.getProjectionMatrix(), frameProjectionDemands);
        if (projectionPlan.isEmpty()) {
            return;
        }
        ProjectionPlan plan = projectionPlan.get();
        Vec3 camera = event.getCamera().getPosition();
        Frustum frustum = new Frustum(event.getPoseStack().last().pose(), plan.offscreenProjection());
        frustum.prepare(camera.x, camera.y, camera.z);
        // 调用共用通道，保留载具/弹体深度；正常和异常都在本次事件内完成恢复。
        RVP_RemoteWorldRenderPass.render(event.getProjectionMatrix(), plan, event.getCamera(), () -> {
            PoseStack modelView = RenderSystem.getModelViewStack();
            PoseStack.Pose originalPose = modelView.last();
            try {
                // 调用真实粒子引擎，仅再次取样并按原 RenderType 提交，不 Tick、不克隆或生成粒子。
                minecraft.particleEngine.render(event.getPoseStack(), REMOTE_BUFFERS,
                        minecraft.gameRenderer.lightTexture(), event.getCamera(), event.getPartialTick(), frustum);
            } finally {
                try {
                    // 调用隔离提交出口，CUSTOM 粒子留下的实体顶点也必须在离屏作用域内提交。
                    REMOTE_BUFFERS.endBatch();
                } finally {
                    // 原版引擎抛出粒子异常时不会自行 pop；只弹出本次新增层，不破坏调用方的栈。
                    while (modelView.last() != originalPose) modelView.popPose();
                    RenderSystem.applyModelViewMatrix();
                    minecraft.gameRenderer.lightTexture().turnOffLightLayer();
                    // 调用半成品批次清理，粒子异常不能让下一次全屏 begin 留在 Already building 状态。
                    discardParticleBatch();
                }
            }
        });
    }

    /** 只清理本次未完成的粒子批次；discard 自身不会结束 BufferBuilder 的 building 状态。 */
    static void discardParticleBatch() {
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        if (builder.building()) {
            BufferBuilder.RenderedBuffer unfinished = builder.endOrDiscardIfEmpty();
            if (unfinished != null) unfinished.release();
            builder.discard();
        }
    }

    /** 普通显示距离、虚拟来源和仍在消散的尾迹共同决定本帧投影需求，单位格。 */
    static double resolveProjectionDistance(double ordinaryDistance, double virtualDistance,
                                            double previousDistance, boolean retainTrailProjection) {
        double required = Double.isFinite(ordinaryDistance) ? Math.max(0, ordinaryDistance) : 0;
        if (Double.isFinite(virtualDistance) && virtualDistance > 0) {
            required = Math.max(required, Math.max(VIRTUAL_VISUAL_RANGE, virtualDistance));
            retainTrailProjection = true;
        }
        return retainTrailProjection && Double.isFinite(previousDistance)
                ? Math.max(required, previousDistance) : required;
    }

    /** 从实际提交使用的冻结位置读取最远三维距离，不重新插值或外推一次。 */
    static double ordinaryProjectionDistance(Vec3 camera, List<AmmoRenderEntry> entries) {
        return entries.stream().mapToDouble(entry -> entry.position().distanceTo(camera))
                .filter(Double::isFinite).max().orElse(0);
    }

    /** 读取同一冻结位置的三维距离和正向前缘，让远端模型保留可用的深度精度。 */
    static List<FarPlaneDemand> ordinaryProjectionDemands(Vec3 camera, Matrix4f view,
                                                        List<AmmoRenderEntry> entries) {
        return entries.stream().map(entry -> RVP_RemoteVehicleProjection.demandForPosition(
                entry.position(), camera, view, REMOTE_AMMO_CULL_RADIUS)).toList();
    }

    /** 纯粒子没有模型顶点也需要远区间补绘；旧粒子只延续投影，不恢复来源授权。 */
    static boolean needsParticleProjection(boolean hasSources, boolean submittedGeometry, boolean lingeringParticles) {
        return hasSources || submittedGeometry || lingeringParticles;
    }

    /** 在当前远平面作用域消费弹体绘制来源；纯粒子来源可能没有模型顶点。 */
    private static boolean renderRemoteAmmoEntities(Minecraft minecraft, Vec3 cameraPos, PoseStack poseStack,
                                                    MultiBufferSource.BufferSource buffers,
                                                    EntityRenderDispatcher dispatcher,
                                                    ResourceLocation currentDimension,
                                                    RenderLevelStageEvent event,
                                                    List<RVP_ClientVirtualMissileVisualState.Visual> virtualSources) {
        // 独立显示分支先选唯一来源，不受乘车或原生实体加载距离限制。
        boolean rendered = renderVirtualMissiles(minecraft, cameraPos, poseStack, buffers, dispatcher, event, virtualSources);
        for (AmmoRenderEntry entry : preparedAmmoEntries) {
            Entity entity = entry.entity();
            Vec3 renderPos = entry.position();
            if (entry.loaded()) {
                // 调用同一光效与实体分派器，复用冻结位置、真实姿态和本地尾烟，不重复生成远程尾烟。
                org.ywzj.rvp.client.light.RVP_RocketEngineLightQuery.update(entity, renderPos, event.getPartialTick());
                dispatcher.render(entity, renderPos.x - cameraPos.x, renderPos.y - cameraPos.y,
                        renderPos.z - cameraPos.z, entity.getYRot(), event.getPartialTick(),
                        poseStack, buffers, LightTexture.FULL_BRIGHT);
                rendered = true;
                continue;
            }
            // 调用真实远程分支既有尾迹入口，模型、喷口和需求使用同一份位置。
            spawnRemoteTrail(minecraft, entity, renderPos, cameraPos, currentDimension);

            Vec3 oldPos = entity.position();
            double oldX = entity.xo;
            double oldY = entity.yo;
            double oldZ = entity.zo;
            float oldXRot = entity.getXRot();
            float oldYRot = entity.getYRot();
            float oldXRotO = entity.xRotO;
            float oldYRotO = entity.yRotO;
            applyMotionFacing(entity);
            entity.setPos(renderPos);
            entity.xo = renderPos.x;
            entity.yo = renderPos.y;
            entity.zo = renderPos.z;
            try {
                // 调用共用环境光/程序喷焰入口；先采用本帧远端模型朝向，防止喷流用上一快照方向而转错。
                org.ywzj.rvp.client.light.RVP_RocketEngineLightQuery.update(entity, renderPos, event.getPartialTick());
                // 调用本体实体渲染分派器，使用已注册的 RVP 类型化弹体渲染器绘制远程弹药克隆。
                dispatcher.render(entity,
                        renderPos.x - cameraPos.x,
                        renderPos.y - cameraPos.y,
                        renderPos.z - cameraPos.z,
                        entity.getYRot(), event.getPartialTick(), poseStack, buffers, LightTexture.FULL_BRIGHT);
                rendered = true;
            } finally {
                // 还原插值的前一刻坐标，扩展远平面绘制不应改变下一帧或 HUD 读到的快照。
                entity.xo = oldX;
                entity.yo = oldY;
                entity.zo = oldZ;
                entity.setPos(oldPos);
                entity.setXRot(oldXRot);
                entity.setYRot(oldYRot);
                entity.xRotO = oldXRotO;
                entity.yRotO = oldYRotO;
            }
        }
        return rendered;
    }

    /** 重新核对冻结条目的授权、对象和收包窗口，再把同一显示位置交给原发射器。 */
    private static void emitAuthorizedParticleClone(Minecraft minecraft, AmmoRenderEntry entry, ResourceLocation dimension) {
        Entity entity = entry.entity();
        if (!(entity instanceof RVP_BaseBullet)) return;
        var remote = LocalVehiclePlayer.instance.serverEntities.get(entity.getId());
        boolean fresh = remote != null && remote.entity == entity && entity.level() == minecraft.level
                && isFreshParticleSample(minecraft.player.tickCount, remote.updateTick,
                        AllConfigs.server.serverBroadcastEntitiesInterval.get());
        // 调用现有完整集合/10 Tick 宽限；这里不增加授权，不修改历史表。
        boolean authorized = LocalVehiclePlayer.instance.onVehicle()
                && RVP_ClientRemoteAmmoVisualState.containsForTrail(dimension, entity.getId(), minecraft.level.getGameTime())
                && !RVP_ClientVirtualMissileVisualState.takesPrecedence(entity);
        // 调用生产来源门，提交口可捕获实际位置；不另写一套外推或粒子算法。
        if (emitParticleClone(entry, minecraft.level.getEntity(entity.getId()), authorized, fresh,
                (bullet, position) -> RVP_ParticleProjectileEmitter.tick(
                        bullet, position, RVP_ParticleProjectileEmitter.visualTick()))) {
            // 调用与真实高空纯粒子相同的投影保持，不依赖普通模型是否提交顶点。
            retainParticleProjection(entry, minecraft.level.getGameTime());
        }
    }

    /** 两种普通来源共用旧粒子消散窗口；只登记投影需求，不代表有权继续发射。 */
    static void retainParticleProjection(AmmoRenderEntry entry, long gameTick) {
        if (entry.entity() instanceof RVP_BaseBullet bullet && bullet.isParticleProjectileVisual()) {
            var data = bullet.getParticleProjectileData();
            int lifetime = Math.max(data.getBodyLifetimeTicks(), data.isTrailEnabled() ? data.getTrailLifetimeTicks() : 0);
            Vec3 position = entry.position();
            if (Double.isFinite(position.lengthSqr())) {
                AABB bounds = new AABB(position, position);
                // 调用发射器实际寿命门，不能按出生时长提前裁掉仍在等待落地的尾迹。
                RVP_TrailLifetimeGate gate = RVP_ParticleProjectileEmitter.trailLifetimeGate(bullet);
                if (gate != null && gate.shouldPauseLifetime()) {
                    frozenParticleProjectionBounds.merge(gate, new ParticleProjectionHold(bounds, lifetime),
                            (previous, current) -> new ParticleProjectionHold(previous.bounds().minmax(current.bounds()),
                                    Math.max(previous.lifetimeTicks(), current.lifetimeTicks())));
                    return;
                }
                // 原生来源也记录真实采样距离；加两刻覆盖入队和寿命门释放，但不续期别的远距离。
                particleProjectionBounds.merge(gameTick + lifetime + 2L, bounds, AABB::minmax);
            }
        }
    }

    /** @return 当前是否仍需绘制已排出的粒子，不用于授权或新发射。 */
    static boolean retainsParticleProjection(long gameTick) {
        // 调用寿命窗口推进，只保持已有粒子，不恢复任何发射来源。
        expireParticleProjection(gameTick);
        return gameTick <= particleFarPlaneUntilTick || !particleProjectionBounds.isEmpty()
                || !frozenParticleProjectionBounds.isEmpty();
    }

    /** 仅回收本地纯粒子投影窗口，保留到期刻本身；不读写弹药授权历史表。 */
    static double retainedParticleProjectionDistance(long gameTick, Vec3 camera) {
        // 调用同一窗口推进，暂停寿命与普通到期范围在当前相机下共同覆盖历史粒子。
        expireParticleProjection(gameTick);
        // 包围所有已确认的历史采样点，只换算当前相机距离，不重新外推任何弹体。
        double distanceSquared = Stream.concat(particleProjectionBounds.values().stream(),
                frozenParticleProjectionBounds.values().stream().map(ParticleProjectionHold::bounds)).mapToDouble(bounds -> {
            double x = Math.max(Math.abs(bounds.minX - camera.x), Math.abs(bounds.maxX - camera.x));
            double y = Math.max(Math.abs(bounds.minY - camera.y), Math.abs(bounds.maxY - camera.y));
            double z = Math.max(Math.abs(bounds.minZ - camera.z), Math.abs(bounds.maxZ - camera.z));
            return x * x + y * y + z * z;
        }).filter(Double::isFinite).max().orElse(0);
        return Math.sqrt(distanceSquared);
    }

    /** 寿命门只释放一次：转入自身到期窗口后移除冻结记录，重入的新门不能续期旧路径。 */
    private static void expireParticleProjection(long gameTick) {
        var iterator = frozenParticleProjectionBounds.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (!entry.getKey().shouldPauseLifetime()) {
                ParticleProjectionHold hold = entry.getValue();
                particleProjectionBounds.merge(gameTick + hold.lifetimeTicks() + 2L, hold.bounds(), AABB::minmax);
                iterator.remove();
            }
        }
        particleProjectionBounds.keySet().removeIf(expiry -> expiry < gameTick);
    }

    /**
     * @param bounds 已确认的历史采样范围，世界坐标格
     * @param lifetimeTicks 门打开后的最长粒子寿命，Tick
     */
    private record ParticleProjectionHold(AABB bounds, int lifetimeTicks) { }

    /** 复用本体克隆清理边界，年龄等于 interval×5 仍有效；拒绝缺时间戳和时钟回退。 */
    static boolean isFreshParticleSample(int nowTick, @Nullable Integer receivedTick, int intervalTicks) {
        if (receivedTick == null) return false;
        long age = (long) nowTick - receivedTick;
        return age >= 0 && age <= (long) Math.max(1, intervalTicks) * REMOTE_SAMPLE_RETENTION_MULTIPLIER;
    }

    /** 只有已卸载且仍获授权的新鲜普通克隆能够补发；虚拟来源在调用方保留独立优先级。 */
    static boolean emitParticleClone(AmmoRenderEntry entry, @Nullable Entity loaded,
                                     boolean authorized, boolean fresh,
                                     BiConsumer<RVP_BaseBullet, Vec3> emit) {
        if (entry.loaded() || loaded != null || !authorized || !fresh
                || !(entry.entity() instanceof RVP_BaseBullet bullet) || !bullet.isRemoteVisualClone()
                || !bullet.isAlive() || bullet.isVirtualMidcourseTarget() || !bullet.isParticleProjectileVisual()) {
            if (entry.entity() instanceof RVP_BaseBullet clone && clone.isRemoteVisualClone()) {
                // 调用拒绝来源的断链入口；同一刻授权或配置恢复也不能连接失效前的历史。
                RVP_ParticleProjectileEmitter.stopSource(clone);
            }
            return false;
        }
        emit.accept(bullet, entry.position());
        return true;
    }

    /** 冻结普通弹体的唯一来源；原生投影外的已加载高空目标与水平视距外目标共用授权和资源门。 */
    private static void prepareLoadedHandover(RenderLevelStageEvent event) {
        // 调用帧清理，未通过本帧筛选的真实实体不能沿用旧隐藏名单。
        clearHandover();
        Map<Integer, Entity> handover = new HashMap<>();
        List<AmmoRenderEntry> entries = new ArrayList<>();
        Minecraft minecraft = Minecraft.getInstance();
        Vec3 camera = event.getCamera().getPosition();
        Matrix4f view = new Matrix4f(event.getPoseStack().last().pose());
        if (minecraft.level != null && minecraft.player != null && LocalVehiclePlayer.instance.onVehicle()) {
            ResourceLocation dimension = minecraft.level.dimension().location();
            for (LocalVehiclePlayer.ServerEntity remote : LocalVehiclePlayer.instance.serverEntities.values()) {
                Entity clone = remote.entity;
                if (clone == null || !isSupported(clone)
                        || clone instanceof RVP_BaseBullet bullet && bullet.isVirtualMidcourseTarget()
                        || RVP_ClientVirtualMissileVisualState.takesPrecedence(clone)) {
                    continue;
                }
                Entity local = minecraft.level.getEntity(clone.getId());
                // 同整数 ID 的新飞行不能借用旧克隆的授权或采样，等对应身份的新快照再交接。
                if (local != null && !local.getUUID().equals(clone.getUUID())) continue;
                // 调用现有真实远程授权；本批不改宽限、虚拟来源或乘载具要求。
                if (!RVP_ClientRemoteAmmoVisualState.containsForTrail(
                        dimension, clone.getId(), minecraft.level.getGameTime())) {
                    continue;
                }
                Entity source = local == null ? clone : local;
                // 调用同一位置解析：真实实体采样一次，克隆复用 HUD/雷达共用的受限外推。
                Vec3 position = local == null
                        ? RVP_ClientProjectileRenderInterpolator.resolveRenderOrigin(minecraft, remote, clone, event.getPartialTick())
                        : local.getPosition(event.getPartialTick());
                // 保留既有水平范围采样：真实实体检查当前位置，克隆检查原有外推位置。
                if (!isVisibleAtRange(source, local == null ? position : local.position(), camera)) {
                    TRAIL_STATES.remove(source.getId());
                    continue;
                }
                if (local != null) {
                    // 调用共享原生视锥与来源门，侧面/背面随后仍由最终离屏视锥裁剪。
                    boolean outsideNative = RVP_RemoteVehicleProjection.isOutsideNativeProjection(
                            event.getProjectionMatrix(), view, camera, ammoBounds(position));
                    if (!local.isAlive() || !isSupported(local)
                            || RVP_ClientRemoteViewDistance.keepsNativeSource(false,
                                    RVP_ClientRemoteViewDistance.isBeyondClientRange(local.position()), true, outsideNative)
                            || RVP_ClientHitlState.shouldHideActiveMissileVfx(local)
                            || !isReadyForHandover(local, minecraft.getEntityRenderDispatcher())) {
                        continue;
                    }
                }
                entries.add(new AmmoRenderEntry(source, position, local != null));
            }
        }
        // 调用生产规划器，在发布隐藏名单前确认本帧普通来源独立就能被实际提交投影覆盖。
        var plan = RVP_RemoteVehicleProjection.plan(event.getProjectionMatrix(),
                ordinaryProjectionDemands(camera, view, entries));
        Frustum frustum = plan.map(value -> new Frustum(view, value.offscreenProjection())).orElse(null);
        if (frustum != null) frustum.prepare(camera.x, camera.y, camera.z);
        List<AmmoRenderEntry> selected = new ArrayList<>();
        for (AmmoRenderEntry entry : entries) {
            // 真实实体只在本帧能绘制时接管；克隆继续保留原有屏外尾迹发射，模型由 GPU 裁剪。
            if (entry.loaded() && (frustum == null || !frustum.isVisible(ammoBounds(entry.position())))) continue;
            selected.add(entry);
            if (entry.loaded()) handover.put(entry.entity().getId(), entry.entity());
        }
        preparedAmmoEntries = List.copyOf(selected);
        loadedHandoverEntities = Map.copyOf(handover);
        Set<RVP_BaseBullet> particleClones = Collections.newSetFromMap(new IdentityHashMap<>());
        for (AmmoRenderEntry entry : selected) {
            if (!entry.loaded() && entry.entity() instanceof RVP_BaseBullet bullet) particleClones.add(bullet);
        }
        // 调用克隆采样断链，授权/视距/身份中断即使发生在同一视觉刻内也不连接旧路。
        RVP_ParticleProjectileEmitter.retainRemoteSources(particleClones);
        // 模型本帧来源确认后再提交真实尾迹，禁止未获接管的弹体借其它来源的远投影出烟。
        RVP_ParticleProjectileEmitter.submitRealTrails((source, sampledPosition) -> {
            if (minecraft.level == null || minecraft.player == null || source.level() != minecraft.level) return false;
            boolean outsideNative = RVP_RemoteVehicleProjection.isOutsideNativeProjection(
                    event.getProjectionMatrix(), view, camera, ammoBounds(source.getPosition(event.getPartialTick())));
            // 模型已按实际视距发布 loaded 名单；备用未就绪时仍保留可绘的原生来源，不提前截尾。
            boolean allowed = canSubmitRealTrail(source, minecraft.level.getEntity(source.getId()), outsideNative);
            if (allowed) {
                // 调用同一消散保持入口，记录 Tick 已冻结的位置，不重新外推真实主体或尾迹。
                retainParticleProjection(new AmmoRenderEntry(source, sampledPosition, true), minecraft.level.getGameTime());
            }
            return allowed;
        }, minecraft.isPaused());
    }

    /** 原生仍可绘时保留模型同款回退；超出原生投影时只接受已确认的同对象 loaded 接管。 */
    static boolean canSubmitRealTrail(Entity source, @Nullable Entity currentEntity,
                                      boolean outsideNativeProjection) {
        return source == currentEntity && (ownsLoadedEntity(source) || !outsideNativeProjection);
    }

    /** 采用既有模型/喷口包围半径，保守覆盖本帧实际显示位置。 */
    private static AABB ammoBounds(Vec3 position) {
        return AABB.ofSize(position, REMOTE_AMMO_CULL_RADIUS * 2,
                REMOTE_AMMO_CULL_RADIUS * 2, REMOTE_AMMO_CULL_RADIUS * 2);
    }

    /** 纯粒子确认模式，其余确认已注册渲染器实际模型资源；缺模型时保留真实实体原生来源。 */
    static boolean isReadyForHandover(Entity entity, EntityRenderDispatcher dispatcher) {
        // 类型化 renderer 已按模式隐藏模型；纯粒子来源不需要 display 或 fallback 模型资源。
        if (entity instanceof RVP_BaseBullet bullet && bullet.isParticleProjectileVisual()) return true;
        net.minecraft.client.renderer.entity.EntityRenderer<?> renderer = dispatcher.getRenderer(entity);
        if (renderer instanceof RVP_BedrockProjectileEntityRenderer<?> bedrock && entity instanceof AmmoEntity ammo) {
            // 调用类型化 renderer 的同款 display/fallback 资源查询，避免另维护武器或模型白名单。
            return bedrock.isReadyForRemote(ammo);
        }
        return renderer instanceof RVP_BulletEntityRenderer
                && BedrockModelLoader.getModel(InternalAssets.BASIC_BULLET_MODEL) != null;
    }

    /** 仅隐藏本帧已分配扩展远平面绘制的同一个真实弹药对象。 */
    public static boolean ownsLoadedEntity(Entity entity) {
        return loadedHandoverEntities.get(entity.getId()) == entity;
    }

    /** 清除本帧真实弹药引用，不影响仍需消散的尾烟。 */
    public static void clearHandover() {
        loadedHandoverEntities = Map.of();
        preparedAmmoEntries = List.of();
        frameProjectionDemands = List.of();
    }

    /** 使用专属实例和统一姿态绘制虚拟弹，不调用运动朝向修正或任何实体更新。 */
    private static boolean renderVirtualMissiles(Minecraft minecraft, Vec3 cameraPos, PoseStack poseStack,
            MultiBufferSource.BufferSource buffers, EntityRenderDispatcher dispatcher, RenderLevelStageEvent event,
            List<RVP_ClientVirtualMissileVisualState.Visual> virtualSources) {
        boolean rendered = false;
        for (var visual : virtualSources) {
            RVP_MissileEntity entity = visual.entity();
            Vec3 position = entity.position();
            long animationTick = RVP_ClientVirtualMissileVisualState.animationTick();
            if (!visual.timeline().canEmitTrail(animationTick)) {
                // 暂停、燃尽和断流只停新烟，不删除已经生成的烟。
                spawnTrail(minecraft, entity, position, cameraPos, false, 0);
            } else if (visual.claimTrailTick()) {
                spawnTrail(minecraft, entity, position, cameraPos, true,
                        visual.timeline().trailHoldRemaining(animationTick));
            }
            // 调用已有喷口/程序喷焰/持续光入口，内部按对象引用读取权威燃烧事实。
            org.ywzj.rvp.client.light.RVP_RocketEngineLightQuery.update(entity, position, event.getPartialTick());
            // 双精度先减相机坐标再入矩阵，保留已加载地形的深度遮挡。
            dispatcher.render(entity, position.x - cameraPos.x, position.y - cameraPos.y, position.z - cameraPos.z,
                    entity.getYRot(), event.getPartialTick(), poseStack, buffers, LightTexture.FULL_BRIGHT);
            rendered = true;
        }
        return rendered;
    }

    /** 判断实体是否是只由 RVP 战术地图额外处理的视觉弹药克隆。 */
    public static boolean isVisualOnlyRvpAmmo(Entity entity) {
        return entity instanceof RVP_BulletEntity
                || entity instanceof RVP_MissileEntity
                || entity instanceof RVP_RocketEntity
                || entity instanceof RVP_BombEntity;
    }

    /** 清除世界退出或维度切换后遗留的尾迹状态。 */
    public static void clear() {
        // 调用交接清理，退出世界后不保留旧的真实实体对象。
        clearHandover();
        TRAIL_STATES.clear();
        trailDimension = null;
        particleFarPlaneUntilTick = Long.MIN_VALUE;
        particleProjectionBounds.clear();
        frozenParticleProjectionBounds.clear();
        projectionDistance = 0;
        remoteAmmoProjectionNeeded = false;
        // 调用共用粒子采样清理，换世界/退出后不复用旧来源和同刻声明；不删除已排出粒子。
        RVP_ParticleProjectileEmitter.clear();
    }

    /** 断流、撤销、暂停和身份变化共用断链入口；旧烟保留，粒子补点队列立即丢弃。 */
    public static void stopTrailSource(int entityId, UUID flightUuid) {
        TrailState trail = TRAIL_STATES.get(entityId);
        if (trail != null && trail.flightUuid.equals(flightUuid)) TRAIL_STATES.remove(entityId);
        // 调用带身份核对的体积烟断链，旧对象不能断开新 UUID 的尾烟。
        org.ywzj.rvp.client.light.RVP_RocketTrailManager.INSTANCE.stop(entityId, flightUuid);
    }

    /** 判断远程克隆是否属于支持的弹药实体类型。 */
    private static boolean isSupported(Entity entity) {
        return entity instanceof MissileEntity
                || entity instanceof RocketEntity
                || entity instanceof RVP_BulletEntity
                || entity instanceof RVP_MissileEntity
                || entity instanceof RVP_RocketEntity
                || entity instanceof RVP_BombEntity;
    }

    private static boolean ensureVehicleDisplayInitialized(AbstractVehicle vehicle) {
        if (vehicle.getVehicleModelInstance() != null) {
            return true;
        }
        VehicleDisplay<?, ?> display = ClientAssetsManager.INSTANCE.getVehicleDisplay(vehicle.getDisplayId()).orElse(null);
        if (display == null || display.getModel() == null || display.getTexture() == null) {
            return false;
        }
        vehicle.initDisplayData(display);
        return vehicle.getVehicleModelInstance() != null;
    }

    /** 只应用弹药显示的最远距离；近远接管由服务端授权和真实实体是否仍加载决定。 */
    private static boolean isVisibleAtRange(Entity entity, Vec3 position, Vec3 cameraPos) {
        double dx = position.x - cameraPos.x;
        double dz = position.z - cameraPos.z;
        double distanceSq = dx * dx + dz * dz;
        if (!Double.isFinite(distanceSq) || !Double.isFinite(position.y) || distanceSq > EXTENDED_RANGE_SQ) {
            return false;
        }
        return !(entity instanceof RVP_BulletEntity) || distanceSq <= UNCONDITIONAL_RANGE_SQ;
    }

    /**
     * 本帧普通弹体实际提交数据。
     * @param entity 冻结后的真实实体或远程克隆对象
     * @param position 与投影需求共用的显示位置，单位格
     * @param loaded 是否为已由本帧计划接管的真实实体；该分支不重复生成克隆尾迹
     */
    record AmmoRenderEntry(Entity entity, Vec3 position, boolean loaded) { }

    /** 使用速度方向更新弹药克隆的俯仰和偏航。 */
    private static void applyMotionFacing(Entity entity) {
        // 调用本项目双端攻角门控，攻角导弹使用同步机头姿态，远距渲染不得抹平机头与速度夹角。
        if (entity instanceof org.ywzj.rvp.entity.projectile.RVP_BaseBullet projectile
                && org.ywzj.rvp.entity.projectile.RVP_ProjectileMotion.usesAttackAngle(projectile)) {
            return;
        }
        Vec3 velocity = entity.getDeltaMovement();
        if (velocity.lengthSqr() <= 1.0E-6D) {
            return;
        }
        // 调用本体向量旋转工具，把弹药速度转换为实体渲染朝向。
        Vec2 rotation = VectorUtil.vecToRot(velocity);
        entity.setXRot(rotation.x);
        entity.setYRot(rotation.y);
        entity.xRotO = rotation.x;
        entity.yRotO = rotation.y;
    }

    /** 按距离降采样并补点生成远程导弹或火箭尾迹。 */
    private static void spawnRemoteTrail(Minecraft minecraft, Entity entity, Vec3 renderPos, Vec3 cameraPos,
                                         ResourceLocation dimension) {
        // 真实远程分支继续使用自己的授权表；只将燃烧事实和保持期传给共用发射设施。
        spawnTrail(minecraft, entity, renderPos, cameraPos,
                RVP_ClientRemoteAmmoVisualState.isMotorBurningForTrail(dimension, entity.getId(), minecraft.level.getGameTime()),
                RVP_ClientRemoteAmmoVisualState.getMotorBurnRemainingTicks(dimension, entity.getId()));
    }

    /** 原远程分支和虚拟分支各自完成授权后共用有界尾烟绘制，不覆盖彼此完整集合。 */
    private static void spawnTrail(Minecraft minecraft, Entity entity, Vec3 renderPos, Vec3 cameraPos,
                                  boolean burning, int remainingBurnTicks) {
        if (!(entity instanceof MissileEntity || entity instanceof RocketEntity
                || entity instanceof RVP_MissileEntity || entity instanceof RVP_RocketEntity)) {
            return;
        }
        long gameTick = minecraft.level.getGameTime();
        if (!burning) {
            // 调用体积烟断链，远距快照明确燃尽时不继续连接下一段；已排出的烟保留。
            stopTrailSource(entity.getId(), entity.getUUID());
            return;
        }

        // 调用 RVP 远程克隆配置出口，以同步的 weaponId 读取客户端同款尾迹风格；本体弹保持 null 回退。
        RVP_EffectsData effects = resolveRemoteTrailEffects(entity);
        boolean rocketFlameStyle = effects != null && effects.isMissileNativeTrailRocketFlame();
        // 调用本项目运行时调参入口：远程火箭尾迹也遵守客户端会话级总开关。
        if (effects != null && (!effects.isMissileNativeTrailEnabled()
                || (rocketFlameStyle && !RVP_RocketFlameRuntimeTuning.resolveEnabled(true)))) {
            // 调用体积烟断链，重新开启时从当前位置开始，而不是补出关闭期间的烟。
            stopTrailSource(entity.getId(), entity.getUUID());
            return;
        }

        if (rocketFlameStyle && org.ywzj.rvp.weapon.visual.RVP_RocketTrailParameters.volumeEnabled()
                && entity instanceof RVP_BaseBullet bullet) {
            // 调用同一个世界烟段入口，跳过旧远距粒子补点队列；同步实体编号让近远接管不会重复出烟。
            int remaining = remainingBurnTicks;
            float scale = RVP_RocketFlameRuntimeTuning.resolveParticleScale(effects.getMissileNativeTrailParticleScale());
            // 调用弹体同一发射段加粗曲线，近远接管时尺寸不因换入口突然跳变。
            var virtualVisual = RVP_ClientVirtualMissileVisualState.owned(bullet);
            // 真实弹沿用原曲线；纯显示对象没有本地燃尽历史，改用同一权威时间线的一级窗口。
            scale *= virtualVisual == null ? bullet.resolveLaunchBoostFactor(effects)
                    : virtualVisual.timeline().launchBoostFactor(RVP_RocketFlameRuntimeTuning.resolveLaunchBoost(
                            effects.getMissileNativeTrailLaunchBoost()), RVP_ClientVirtualMissileVisualState.animationTick());
            org.ywzj.rvp.client.light.RVP_RocketTrailEmitter.emit(bullet, effects,
                    remoteNozzlePosition(entity, renderPos, effects), remoteExhaustVelocity(entity), scale, remaining, true);
            TRAIL_STATES.remove(entity.getId());
            return;
        }
        if (rocketFlameStyle && !org.ywzj.rvp.weapon.visual.RVP_RocketTrailParameters.originalParticlesEnabled()) { return; }
        double horizontalDistance = Math.sqrt(horizontalDistanceSqr(renderPos, cameraPos));
        int lodInterval = horizontalDistance < 768.0D ? 1 : horizontalDistance < 1152.0D ? 2 : 3;
        double lodSpacing = horizontalDistance < 768.0D ? 2.0D : horizontalDistance < 1152.0D ? 4.0D : 8.0D;
        int configuredInterval = effects == null
                ? lodInterval : effects.getMissileNativeTrailSpawnIntervalTick();
        if (rocketFlameStyle) {
            // 调用本项目运行时调参入口：让超视距火箭尾迹使用与近距相同的生成频率覆盖。
            configuredInterval = RVP_RocketFlameRuntimeTuning.resolveSpawnInterval(configuredInterval);
        }
        int interval = effects == null ? lodInterval : Math.max(lodInterval, configuredInterval);
        double spacing = lodSpacing;
        if (effects != null) {
            // 调用 RVP 密度/步长解析出口：配置只能让远距尾迹更稀，不能突破远距性能下限。
            float densityScale = effects.getMissileNativeTrailDensityScale();
            if (rocketFlameStyle) {
                // 调用本项目运行时调参入口：让超视距火箭尾迹使用与近距相同的密度覆盖。
                densityScale = RVP_RocketFlameRuntimeTuning.resolveDensityScale(densityScale);
            }
            if (densityScale <= 0.0f) {
                TRAIL_STATES.remove(entity.getId());
                return;
            }
            double configuredStep = effects.getMissileNativeTrailStep();
            if (rocketFlameStyle) {
                // 调用本项目运行时调参入口：让超视距补线使用与近距相同的采样步长覆盖。
                configuredStep = RVP_RocketFlameRuntimeTuning.resolveStep((float) configuredStep);
            }
            spacing = Math.max(lodSpacing, configuredStep / densityScale);
        }

        TrailState state = TRAIL_STATES.get(entity.getId());
        if (state == null || !state.flightUuid.equals(entity.getUUID())) {
            state = new TrailState(entity.getUUID());
            TRAIL_STATES.put(entity.getId(), state);
        }
        if (state.lastSpawnTick == gameTick || gameTick % interval != 0) {
            return;
        }
        Vec3 nozzlePos = remoteNozzlePosition(entity, renderPos, effects);

        Vec3 previous = state.lastPosition;
        state.lastPosition = nozzlePos;
        state.lastSpawnTick = gameTick;
        Vec3 exhaustVelocity = remoteExhaustVelocity(entity);
        // 粒子自行保持消散时也保留远平面；有界上限与现有保持期一致，不关联雷达授权。
        particleFarPlaneUntilTick = Math.max(particleFarPlaneUntilTick, gameTick + remainingBurnTicks + 600L);
        if (previous == null) {
            // 调用 RVP 远程尾迹发射器，为新路径播种首个风格化尾迹点。
            RVP_RemoteMissileTrailEmitter.spawn(
                    minecraft, effects, nozzlePos, exhaustVelocity, remainingBurnTicks);
            return;
        }

        if (!appendPendingTrailSegment(state, previous, nozzlePos)) {
            // 异常长跳点超出有界路径缓存：丢弃旧路径并从当前位置重新播种，避免旧尾迹拖到错误位置。
            state.resetPendingPath();
            // 调用 RVP 远程尾迹发射器，为异常跳点后的新路径播种当前位置。
            RVP_RemoteMissileTrailEmitter.spawn(
                    minecraft, effects, nozzlePos, exhaustVelocity, remainingBurnTicks);
            return;
        }
        drainPendingTrail(minecraft, effects, state, spacing, exhaustVelocity, remainingBurnTicks);
        if (!RVP_RemoteMissileTrailEmitter.usesCustomStyle(effects)
                && horizontalDistance < 768.0D && gameTick % 2L == 0L) {
            Vec3 velocity = entity.getDeltaMovement();
            minecraft.level.addParticle(ParticleTypes.FLAME, true,
                    nozzlePos.x, nozzlePos.y, nozzlePos.z,
                    -velocity.x * 0.01D, -velocity.y * 0.01D, -velocity.z * 0.01D);
        }
    }

    /** 根据弹体速度估算远程尾喷口世界位置。 */
    private static Vec3 remoteNozzlePosition(Entity entity, Vec3 renderPos,
                                             @Nullable RVP_EffectsData effects) {
        Vec3 velocity = entity.getDeltaMovement();
        Vec3 rear = velocity.lengthSqr() > 1.0E-6D ? velocity.normalize().scale(-1.0D) : Vec3.ZERO;
        // 虚拟弹用已统一插值的机头方向，机头不沿速度飞行时喷口和模型仍然对齐。
        if (entity instanceof RVP_BaseBullet bullet && RVP_ClientVirtualMissileVisualState.owned(entity) != null)
            rear = org.ywzj.rvp.client.light.RVP_RocketEngineLightQuery.exhaustDirection(bullet, 1);
        double offset;
        if (effects != null && (entity instanceof RVP_MissileEntity || entity instanceof RVP_RocketEntity)) {
            // 调用 RVP 效果数据出口，使远程导弹/火箭尾喷口与近距配置完全同源。
            offset = effects.getMissileNativeTrailOffset();
            if (effects.isMissileNativeTrailRocketFlame()) {
                // 调用本项目运行时调参入口：让超视距尾喷口位置与近距尾迹同步调节。
                offset = RVP_RocketFlameRuntimeTuning.resolveOffset((float) offset);
            }
        } else {
            offset = entity instanceof RocketEntity || entity instanceof RVP_RocketEntity ? 1.0D : 2.0D;
        }
        return renderPos.add(rear.scale(offset));
    }

    /** 以克隆速度方向构造 HBM 尾迹需要的反向单位尾喷初速。 */
    private static Vec3 remoteExhaustVelocity(Entity entity) {
        // 独立显示对象始终使用模型局部尾轴，不按速度重新计算姿态。
        if (entity instanceof RVP_BaseBullet bullet && RVP_ClientVirtualMissileVisualState.owned(entity) != null)
            return org.ywzj.rvp.client.light.RVP_RocketEngineLightQuery.exhaustDirection(bullet, 1);
        Vec3 velocity = entity.getDeltaMovement();
        return velocity.lengthSqr() > 1.0E-6D ? velocity.normalize().scale(-1.0D) : Vec3.ZERO;
    }

    /** 从 RVP 远程导弹/火箭克隆恢复效果配置；本体弹或资源尚未就绪时返回 null。 */
    @Nullable
    private static RVP_EffectsData resolveRemoteTrailEffects(Entity entity) {
        if (!(entity instanceof RVP_BaseBullet bullet)) {
            return null;
        }
        // 调用本项目弹体公共配置解析出口，按远程广播同步的 weaponId 查询武器数据。
        RVP_WeaponData config = bullet.getResolvedWeaponConfig();
        return config == null ? null : config.getEffectsData();
    }

    /** 计算两个位置的水平距离平方。 */
    private static double horizontalDistanceSqr(Vec3 first, Vec3 second) {
        double dx = first.x - second.x;
        double dz = first.z - second.z;
        return dx * dx + dz * dz;
    }

    /**
     * 把两个连续远程采样点加入待补路径；超出有界缓存时返回 false，让调用方从当前位置重新播种。
     *
     * @param state 当前弹药尾迹状态
     * @param start 上一个路径采样位置
     * @param end 当前路径采样位置
     * @return 是否成功保留该路径线段
     */
    private static boolean appendPendingTrailSegment(TrailState state, Vec3 start, Vec3 end) {
        if (start.distanceToSqr(end) <= MIN_TRAIL_SEGMENT_DISTANCE_SQ) {
            return true;
        }
        state.pendingSegments.addLast(new TrailSegment(start, end));
        if (state.pendingSegments.size() > MAX_PENDING_TRAIL_SEGMENTS
                || pendingTrailDistance(state) > MAX_PENDING_TRAIL_DISTANCE) {
            return false;
        }
        return true;
    }

    /**
     * 按当前距离 LOD 间距消化待补路径，每次最多生成固定数量的粒子；未消化路径留给后续 Tick。
     *
     * @param minecraft 当前客户端实例
     * @param effects 当前导弹效果配置
     * @param state 当前弹药尾迹状态
     * @param spacing 当前 LOD 下尾迹粒子间距，单位格
     * @param exhaustVelocity 尾喷反向初速
     * @param remainingBurnTicks 服务端同步的距发动机燃尽剩余 Tick
     */
    private static void drainPendingTrail(Minecraft minecraft, @Nullable RVP_EffectsData effects,
                                          TrailState state, double spacing, Vec3 exhaustVelocity,
                                          int remainingBurnTicks) {
        double safeSpacing = Math.max(spacing, MIN_TRAIL_SPACING);
        int spawned = 0;
        while (!state.pendingSegments.isEmpty() && spawned < MAX_TRAIL_PARTICLES_PER_SPAWN) {
            TrailSegment segment = state.pendingSegments.peekFirst();
            double remainingDistance = segment.remainingDistance();
            if (remainingDistance <= MIN_TRAIL_SPACING * 0.01D) {
                state.pendingSegments.removeFirst();
                continue;
            }

            double distanceToNext = safeSpacing - state.distanceSinceLastParticle;
            double travel = Math.max(distanceToNext, 0.0D);
            if (travel > remainingDistance) {
                state.distanceSinceLastParticle += remainingDistance;
                state.pendingSegments.removeFirst();
                continue;
            }

            Vec3 particlePosition = segment.positionAfter(travel);
            segment.advance(travel);
            state.distanceSinceLastParticle = 0.0D;
            // 调用 RVP 远程尾迹发射器，对路径上的补采样点复用同一风格与燃尽保持时间。
            RVP_RemoteMissileTrailEmitter.spawn(minecraft, effects, particlePosition,
                    exhaustVelocity, remainingBurnTicks);
            spawned++;
            if (segment.remainingDistance() <= MIN_TRAIL_SPACING * 0.01D) {
                state.pendingSegments.removeFirst();
            }
        }
    }

    /** 计算当前弹药尚未生成粒子的待补路径总长度，单位格。 */
    private static double pendingTrailDistance(TrailState state) {
        double total = 0.0D;
        for (TrailSegment segment : state.pendingSegments) {
            total += segment.remainingDistance();
        }
        return total;
    }

    /** 单个弹药实体的尾迹采样状态。 */
    private static final class TrailState {
        /** 同一会话编号当前对应的 UUID，编号复用时从当前位置重新播种。 */
        private final UUID flightUuid;
        /** 上一个尾喷口采样位置。 */
        private Vec3 lastPosition;
        /** 上一次生成尾迹的客户端世界 tick。 */
        private long lastSpawnTick = Long.MIN_VALUE;
        /** 尚未按 LOD 间距生成粒子的路径线段队列。 */
        private final ArrayDeque<TrailSegment> pendingSegments = new ArrayDeque<>();
        /** 上一个已生成尾迹点之后累计的未满间距路径长度，单位格。 */
        private double distanceSinceLastParticle;

        /** 创建与稳定身份绑定的补点状态，不共享别的弹的旧路径。 */
        private TrailState(UUID flightUuid) { this.flightUuid = flightUuid; }

        /** 清空待补路径并重置间距累计，供异常跳点和边界切换重新播种。 */
        private void resetPendingPath() {
            this.pendingSegments.clear();
            this.distanceSinceLastParticle = 0.0D;
        }
    }

    /** 一段可被限额逐步消化的远程尾迹路径。 */
    private static final class TrailSegment {
        /** 线段起点世界坐标。 */
        private final Vec3 start;
        /** 线段方向向量，终点减起点。 */
        private final Vec3 delta;
        /** 线段总长度，单位格。 */
        private final double length;
        /** 已从线段起点消化的距离，单位格。 */
        private double consumedDistance;

        /** 创建一段可按距离推进的直线路径。 */
        private TrailSegment(Vec3 start, Vec3 end) {
            this.start = start;
            this.delta = end.subtract(start);
            this.length = this.delta.length();
        }

        /** 返回线段尚未消化的长度，单位格。 */
        private double remainingDistance() {
            return Math.max(this.length - this.consumedDistance, 0.0D);
        }

        /** 返回从当前消化游标继续前进指定距离后的位置。 */
        private Vec3 positionAfter(double distance) {
            if (this.length <= MIN_TRAIL_SPACING * 0.01D) {
                return this.start;
            }
            double ratio = Math.min((this.consumedDistance + Math.max(distance, 0.0D)) / this.length, 1.0D);
            return this.start.add(this.delta.scale(ratio));
        }

        /** 推进线段消化游标。 */
        private void advance(double distance) {
            this.consumedDistance = Math.min(this.length,
                    this.consumedDistance + Math.max(distance, 0.0D));
        }
    }
}
