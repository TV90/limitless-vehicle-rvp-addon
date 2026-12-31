package org.ywzj.rvp.client.resource.vehicle;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.pojo.BedrockModelPOJO;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedGeometryChunk;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakerOptions;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedBedrockModel;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedGeometryChunkRenderer;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BoneState;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.ywzj.rvp.client.compat.acceleratedrendering.RVP_AcceleratedMeshCompat;
import org.ywzj.rvp.client.light.RVP_SmokeLightPass;
import org.ywzj.rvp.client.particle.RVP_ThermalParticleChannel;
import org.ywzj.rvp.client.performance.RVP_RenderPerformance;
import org.ywzj.rvp.client.performance.RVP_RenderStage;
import org.ywzj.rvp.client.compat.acceleratedrendering.RVP_SharedOpaqueMesh;
import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.cache.StaticMeshCache;
import org.ywzj.rvp.client.render.RVP_HitPanelMesh;
import org.ywzj.rvp.client.render.RVP_RenderTypes;
import org.ywzj.rvp.client.render.RVP_ThermalVehicleFrame;
import org.ywzj.rvp.config.RVP_ClientConfig;
import org.ywzj.vehicle.client.render.ModRenderTypes;
import org.ywzj.vehicle.client.resource.vehicle.SpecialBoneEffect;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;
import org.ywzj.vehicle.client.shader.ThermalHandler;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** RVP 模型保留本体动画与特殊骨绘制，通过顶点转发补上炮口贴图的屏幕空间受光。 */
public class RVP_VehicleBedrockModel extends VehicleBedrockModel {

    // 仅追踪外部创建的实例。弱键不会延长载具、远景代理、回放或预览的生命周期。
    private final Map<BakedModelInstance, Boolean> instances =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    @Override
    public BakedModelInstance createBakedInstance() {
        // 由本体初始化特殊骨后再登记，模型自带的默认实例不参与计数。
        BakedModelInstance instance = super.createBakedInstance();
        if (instance != null) instances.put(instance, Boolean.TRUE);
        return instance;
    }

    boolean hasLiveInstances() {
        return !instances.isEmpty();
    }

    /** 资源加载时冻结的特殊骨条目；只读取类型和贴图，不根据武器或骨骼名称猜测炮口。 */
    private final List<SpecialBoneEffect> effects;
    /** 资源加载时统计的最大 mesh 顶点数，避免小模型逐帧创建加速包装。 */
    private final int largestMeshVertexCount;
    /** 主体共用的静态骨索引和姿态工作区，未启用 baked 模型时为 null。 */
    private RVP_BakedMeshPass bodyPass;
    /** 最近一次实例绑定的 baked 版本，资源重载后旧实例不能混用新骨索引。 */
    private BakedBedrockModel bodyModel;
    /** 标准世界的大网格可走 SBM，AR 和其他包装器仍沿用原消费者。 */
    private enum Target { WORLD, SHARED_WORLD, THERMAL, PANEL }
    /** 与本体同规则筛出的特殊骨；主体绘制时隐藏，随后仍交给本体独立材质通道。 */
    private int[] specialBoneIndices;
    /** 缺省为 null，单图模型仍走原来的快速路径。 */
    private RVP_BoneTextures boneTextures;

    void bindTextures(Map<String, ResourceLocation> rules) {
        if (bodyModel == null || rules.isEmpty()) return;
        boneTextures = new RVP_BoneTextures(bodyModel, rules);
        boneTextures.setNoCull(bodyModel, RVP_DisplayBackendUtil.getNoCullBones(this));
    }

    private RenderType meshMaterial(BakedGeometryChunk chunk, ResourceLocation base, RenderType fallback) {
        if (boneTextures == null) return fallback;
        ResourceLocation id = boneTextures.resolve(chunk, base);
        if (boneTextures.noCull(chunk)) return RVP_RenderTypes.polyMeshCutoutNoCull(id);
        return id == base ? fallback : RVP_RenderTypes.polyMeshCutout(id);
    }
    /** 弹药/武器 display：同屏大量重复模型，共享 mesh 不再按顶点阈值筛选。 */
    private final boolean unconditionalSharedMesh;

    /** 两遍共用的临时顶点流。独立源未绑定 AR 世界层，回退的三角形与方块不会被延迟到热缓冲之后。 */
    private static final class ThermalStream {
        /** 首次配对时分配，按模型冲刷，保留 SBM 已上传的主体共享网格。 */
        private static final MultiBufferSource.BufferSource BUFFERS = MultiBufferSource.immediate(new BufferBuilder(256));
    }

    public RVP_VehicleBedrockModel(BedrockModelPOJO pojo, List<SpecialBoneEffect> specialBoneEffects) {
        this(pojo, specialBoneEffects, null);
    }

    public RVP_VehicleBedrockModel(BedrockModelPOJO pojo,
                                   List<SpecialBoneEffect> specialBoneEffects,
                                   BakerOptions bakerOptions) {
        this(pojo, specialBoneEffects, bakerOptions, false);
    }

    public RVP_VehicleBedrockModel(BedrockModelPOJO pojo,
                                   List<SpecialBoneEffect> specialBoneEffects,
                                   BakerOptions bakerOptions,
                                   boolean unconditionalSharedMesh) {
        super(pojo, specialBoneEffects, bakerOptions);
        this.unconditionalSharedMesh = unconditionalSharedMesh;
        this.effects = specialBoneEffects == null ? List.of() : List.copyOf(specialBoneEffects);
        int largest = 0;
        // 调用本体的 baked 模型入口，只读取静态几何规模，不改骨架、可见性或缓存。
        if (hasBakedModel()) {
            for (var chunk : getBakedModel().meshChunks()) {
                largest = Math.max(largest, chunk.vertices().vertexCount());
            }
        }
        this.largestMeshVertexCount = largest;
        this.bodyModel = getBakedModel();
        this.bodyPass = hasBakedModel() ? new RVP_BakedMeshPass(bodyModel) : null;
        this.specialBoneIndices = hasBakedModel() ? effects.stream().filter(SpecialBoneEffect::isValid)
                .mapToInt(effect -> getBakedModel().getIndex(effect.bone)).filter(index -> index >= 0)
                .distinct().toArray() : new int[0];
    }

    /** 加载页在目标维度预备几何。关闭批次仅释放临时提交，不绘制车辆，也不占用动画实例。 */
    void warmWorldMeshes(ResourceLocation texture) {
        warmWorldMeshes(texture, 0);
    }

    int warmWorldMeshes(ResourceLocation texture, int resume) {
        if (bodyModel == null || unconditionalSharedMesh || !RVP_SharedOpaqueMesh.isEnabled()
                || largestMeshVertexCount < RVP_ClientConfig.getAcceleratedDenseMinVertices()
                || !RVP_SharedOpaqueMesh.canPrepareWorld()) return 0;
        // 沿用 SBM 的捕获与上传预算。缺少批次时不得走即时绘制。
        try (var batch = RVP_SharedOpaqueMesh.openOpaqueBatch()) {
            if (batch == null) return 0;
            var material = RVP_RenderTypes.polyMeshCutout(texture);
            var pose = new PoseStack();
            int minimum = RVP_SharedOpaqueMesh.prepareMinVertices();
            int index = 0;
            for (var chunk : bodyModel.meshChunks()) {
                if (++index < resume || chunk.vertices().vertexCount() < minimum) continue;
                // 本帧额度耗尽时不能丢掉同一辆车的其余网格。
                if (!StaticMeshCache.captureBudgetAvailable(System.nanoTime())) return index;
                RVP_SharedOpaqueMesh.submitOpaque(batch, chunk, meshMaterial(chunk, texture, material), pose, LightTexture.FULL_BRIGHT);
            }
        }
        return 0;
    }

    @Override
    public void renderToBuffer(BakedModelInstance instance, PoseStack poseStack,
                               MultiBufferSource source, ResourceLocation texture, int packedLight) {
        // 热缓冲由实际渲染目标识别；本体会压暗残骸和脱落部件，亮度不能用来判断绘制阶段。
        if (bodyPass != null && texture != null && largestMeshVertexCount > 0
                && ThermalHandler.isActive()
                && RVP_SharedOpaqueMesh.canDrawThermal()) {
            // 两遍都用同一个 SBM 批次入口。主画面若经 AR 阈值筛选，小骨和拆分矩阵会产生不同的深度。
            var frame = RVP_ThermalVehicleFrame.current(source);
            if (frame != null) {
                // 帧内两次车身提交分别统计，包含私有缓冲的最终冲刷。
                try (var ignored = RVP_RenderPerformance.scope(frame.isReplay()
                        ? RVP_RenderStage.MESH_HEAT : RVP_RenderStage.MESH_BASE)) {
                    try {
                        renderBody(instance, poseStack, ThermalStream.BUFFERS, texture, packedLight, Target.THERMAL, frame);
                    } finally {
                        // 只提交本次主体的回退几何和双面补画，不触碰世界缓冲内的其他实体。
                        ThermalStream.BUFFERS.endBatch();
                    }
                }
                return;
            }
            MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
            if ((source == buffers || RVP_AcceleratedMeshCompat.isPanelSource(source, buffers))
                    && RVP_ThermalParticleChannel.isWritingThermalBuffer()) {
                renderBody(instance, poseStack, buffers, texture, packedLight, Target.THERMAL, null);
                return;
            }
        }
        // 调用显式展板窗口；不改 AR 阶段标记，非标准缓冲与其它界面保持原提交语义。
        if (bodyPass != null && texture != null && RVP_HitPanelMesh.accepts(source)
                && RVP_SharedOpaqueMesh.isEnabled()
                && (unconditionalSharedMesh
                || largestMeshVertexCount >= RVP_ClientConfig.getAcceleratedDenseMinVertices())) {
            renderBody(instance, poseStack, source, texture, packedLight, Target.PANEL, null);
            return;
        }
        // 调用可选 AR 桥，仅包装主体的不透明三角形提交。
        MultiBufferSource meshSource = RVP_AcceleratedMeshCompat.wrapOpaqueMeshSource(
                source, texture, largestMeshVertexCount, unconditionalSharedMesh);
        // 只对标准世界缓冲复用姿态工作区。光影、描边和其它离屏绘制继续走本体。
        if (bodyPass != null && largestMeshVertexCount > 0 && texture != null && RVP_SharedOpaqueMesh.isEnabled()) {
            var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
            if (source == buffers || RVP_AcceleratedMeshCompat.isPanelSource(source, buffers)) {
                // 外部消费者可延迟冲刷，普通世界只测提交耗时。
                try (var ignored = RVP_RenderPerformance.cpu(RVP_RenderStage.MESH_WORLD)) {
                    // 未安装 AR 时没有消费者拦截网格，直接复用 SBM 的不透明批次。
                    boolean shared = meshSource == buffers && !unconditionalSharedMesh
                            && largestMeshVertexCount >= RVP_ClientConfig.getAcceleratedDenseMinVertices()
                            && RVP_SharedOpaqueMesh.canBatchWorld();
                    renderBody(instance, poseStack, meshSource, texture, packedLight,
                            shared ? Target.SHARED_WORLD : Target.WORLD, null);
                }
                return;
            }
        }
        // 光影、描边、离屏预览及禁用共享缓存时也要逐块绑定材质。
        if (boneTextures != null && texture != null) {
            renderBody(instance, poseStack, meshSource, texture, packedLight, Target.WORLD, null);
            return;
        }
        super.renderToBuffer(instance, poseStack, meshSource, texture, packedLight);
    }

    private void renderBody(BakedModelInstance instance, PoseStack pose, MultiBufferSource source,
                            ResourceLocation texture, int light, Target target, RVP_ThermalVehicleFrame.Scope frame) {
        // 调用实例自己的定义，与 SBM instance.renderToBuffer 一致；重载不能串用新/旧骨树。
        BakedBedrockModel baked = instance.baseModel();
        if (bodyModel != baked) {
            bodyModel = baked;
            bodyPass = new RVP_BakedMeshPass(baked);
            if (boneTextures != null) bindTextures(boneTextures.rules());
            specialBoneIndices = effects.stream().filter(SpecialBoneEffect::isValid)
                    .mapToInt(effect -> baked.getIndex(effect.bone)).filter(index -> index >= 0).distinct().toArray();
        }
        for (int index : specialBoneIndices) {
            BoneState bone = instance.getBone(index);
            if (bone != null) bone.visible = false;
        }
        // 只允许同帧同车的主体复用姿态，挂件和无配对的模型重新采样。
        Object sample = frame == null ? null : frame.claimPoseSample(instance);
        try (var prepared = bodyPass.prepare(instance, pose, sample)) {
            if (prepared.hasCubes()) {
                // 按 SBM 原先的方块材质与剔除规则输出，避免纯 mesh 空转和无效材质切换。
                RenderType cubeMaterial = RenderType.entityCutout(texture);
                // 消费者切换后旧引用可能已被冲刷，多图模式必须重新取得。
                VertexConsumer cubes = boneTextures == null ? source.getBuffer(cubeMaterial) : null;
                prepared.cubes(light, (chunk, stack, boneLight) -> baked.renderChunkForPass(
                        chunk, stack, cubes != null ? cubes : source.getBuffer(
                                RenderType.entityCutout(boneTextures.resolve(chunk, texture))), boneLight, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1, true, false));
                if (target == Target.THERMAL) {
                    var stream = (MultiBufferSource.BufferSource) source;
                    stream.endBatch(cubeMaterial);
                    if (boneTextures != null) {
                        for (var id : boneTextures.rules().values()) stream.endBatch(RenderType.entityCutout(id));
                    }
                }
            }
            // 展板在即时绘制前仍需冲刷此前积累的几何。
            if (target == Target.PANEL) RVP_HitPanelMesh.flush();
            if (prepared.hasMeshes()) {
                RenderType material = RVP_RenderTypes.polyMeshCutout(texture);
                if (target == Target.WORLD) {
                    // 调用 SBM 原三角形入口，保留 AR 消费者与缓存，整车只取一次材质。
                    VertexConsumer meshes = boneTextures == null ? source.getBuffer(material) : null;
                    if (meshes != null && meshes.getClass() == com.mojang.blaze3d.vertex.BufferBuilder.class
                            && !unconditionalSharedMesh && largestMeshVertexCount >= RVP_ClientConfig.getAcceleratedDenseMinVertices()
                            && RVP_SharedOpaqueMesh.canBatchPlainBuffer()) {
                        renderSharedMeshes(prepared, source, texture, material, light, Target.SHARED_WORLD, null);
                    } else {
                        prepared.meshes(light, (chunk, stack, boneLight) -> baked.renderChunkForPass(
                                chunk, stack, meshes != null ? meshes : source.getBuffer(
                                        meshMaterial(chunk, texture, material)), boneLight, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1, false, false));
                    }
                } else {
                    renderSharedMeshes(prepared, source, texture, material, light, target, frame);
                }
            }
        }
        if (boneTextures != null) return;
        // 调用既有 display no_cull_bones 白名单，严格保留指定薄片补画，其余主体仍单面剔除。
        for (String name : RVP_DisplayBackendUtil.getNoCullBones(this)) {
            int index = baked.getIndex(name);
            if (index >= 0) instance.renderSingleBone(pose, index, source, RenderType.entityCutout(texture),
                    RVP_RenderTypes.polyMeshCutoutNoCull(texture), light, OverlayTexture.NO_OVERLAY,
                    1, 1, 1, 1, false);
        }
    }

    private void renderSharedMeshes(RVP_BakedMeshPass.Prepared prepared, MultiBufferSource source,
                                    ResourceLocation texture, RenderType fallback,
                                    int light, Target target, RVP_ThermalVehicleFrame.Scope frame) {
        int threshold = target == Target.THERMAL || unconditionalSharedMesh ? 0
                : target == Target.SHARED_WORLD ? RVP_SharedOpaqueMesh.worldBatchMinVertices()
                : RVP_ClientConfig.getAcceleratedDenseMinVertices();
        // 在本车绘制结束前冲刷共享网格，特殊骨与透明件继续使用本体的绘制时序。
        try (var batch = target == Target.PANEL ? null : RVP_SharedOpaqueMesh.openOpaqueBatch()) {
            // 提交可见几何，亮度按本次目标计算。
            prepared.meshes(light, (chunk, stack, boneLight) -> {
                RenderType material = meshMaterial(chunk, texture, fallback);
                // 调用当前窗口的静态网格入口；缓存待上传或不支持的骨骼继续走原顶点流。
                boolean drawn = target != Target.PANEL ? chunk.vertices().vertexCount() >= threshold
                        && (frame == null || !frame.useStream(chunk))
                        && RVP_SharedOpaqueMesh.submitOpaque(batch, chunk, material, stack, boneLight)
                        : RVP_SharedOpaqueMesh.tryDrawPanel(chunk, material, stack, boneLight,
                        OverlayTexture.NO_OVERLAY, threshold);
                if (!drawn) {
                    // 记录本次上传回退。即使稍后缓存就绪，热缓冲也沿用主画面的顶点流。
                    if (frame != null) frame.fallback(chunk);
                    renderUncachedMesh(chunk, stack, source, material, boneLight);
                }
            });
            if (batch != null && batch.endBatch().discardedItems() != 0) {
                // 调用原三角网格绘制补回被驱动或缓存丢弃的车身，避免出现热成像缺面。
                prepared.meshes(light, (chunk, stack, boneLight) -> {
                    RenderType material = meshMaterial(chunk, texture, fallback);
                    if (frame != null) frame.fallback(chunk);
                    renderUncachedMesh(chunk, stack, source, material, boneLight);
                });
            }
        }
    }

    private static void renderUncachedMesh(BakedGeometryChunk chunk, PoseStack pose, MultiBufferSource source,
                                           RenderType material, int light) {
        if (!chunk.hasVertices()) return;
        // 沿用 SBM 原顶点布局、深度测试和光照，不拆开 AR 消费者。
        BakedGeometryChunkRenderer.INSTANCE.renderVertexChunk(chunk, pose, source.getBuffer(material),
                light, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
    }

    @Override
    public void renderSpecialBones(BakedModelInstance instance, PoseStack poseStack,
                                   MultiBufferSource source, ResourceLocation texture,
                                   int packedLight, int packedOverlay, List<BoneState> invisibleBones,
                                   boolean isLocalPlayerVehicle) {
        // 调用同帧世界窗口检查，界面预览、光影阴影和无灯画面不记录炮口几何。
        MultiBufferSource lightingSource = source;
        if (RVP_SmokeLightPass.capturesMuzzle()
                && effects.stream().anyMatch(effect -> effect.type == SpecialBoneEffect.SpecialBoneEffectType.MUZZLE_FLASH)) {
            Map<RenderType, ResourceLocation> materials = new IdentityHashMap<>();
            // 调用本体已有的同一材质实例进行识别；它使用 COLOR_WRITE，始终只写颜色、不写深度。
            if (texture != null) { materials.put(ModRenderTypes.muzzleFlash(texture), texture); }
            for (SpecialBoneEffect effect : effects) {
                // 同时登记所有显式贴图，覆盖本体现有特殊骨循环中继承前一条贴图的情形。
                if (effect.texture != null) { materials.put(ModRenderTypes.muzzleFlash(effect.texture), effect.texture); }
            }
            lightingSource = type -> {
                VertexConsumer original = source.getBuffer(type);
                ResourceLocation effectTexture = materials.get(type);
                // 调用共用薄面片受光记录器，只包装真正使用炮口材质的顶点；玻璃和普通车体原样放行。
                return effectTexture == null ? original : RVP_SmokeLightPass.captureMuzzle(original, effectTexture);
            };
        }
        // 调用本体现有特殊骨流程，沿用动画、隐藏骨、脱落、座舱与贴图透明度，不另画一份模型。
        super.renderSpecialBones(instance, poseStack, lightingSource, texture, packedLight, packedOverlay,
                invisibleBones, isLocalPlayerVehicle);
    }
}
