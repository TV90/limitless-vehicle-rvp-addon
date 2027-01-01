package org.ywzj.rvp.client.compat.acceleratedrendering;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.ywzj.rvp.client.light.RVP_LightingCompatibility;
import org.ywzj.rvp.client.render.RVP_HitPanelMesh;
import org.ywzj.rvp.client.render.RVP_RenderTypes;
import org.ywzj.rvp.client.shader.RVP_EodasRenderer;
import org.ywzj.rvp.config.RVP_ClientConfig;
import org.ywzj.vehicle.client.shader.ThermalHandler;

/** 可选 AR 的客户端入口；本类不在常量池中引用任何 AR 类型。 */
public final class RVP_AcceleratedMeshCompat {
    /** 只选择 AR 提交身份，不把原本由本体绘制的舰艇改交 SBM 共享通道。 */
    static final int DENSE_ONLY = -1;
    /** 只有检测到 AR 后才加载的强类型桥。 */
    private static final String BRIDGE_CLASS =
            "org.ywzj.rvp.client.compat.acceleratedrendering.RVP_AcceleratedMeshBridge";
    /** 初始化失败只记录一次，随后沿用原有 SBM 提交。 */
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 是否已检查可选依赖；只由渲染线程访问。 */
    private static boolean initialized;
    /** 兼容接口可用时的消费者包装器；缺少依赖或初始化失败时为 null。 */
    private static ConsumerWrapper wrapper;

    /** 通过 Minecraft 类型隔离可选 AR 类加载。 */
    public interface ConsumerWrapper {
        /** 保留原消费者的绘制语义，只调整达到阈值的 mesh 提交策略。 */
        VertexConsumer wrap(VertexConsumer consumer, int minVertices);
        /** 普通世界阶段才允许车体使用独立 dense 门槛。 */
        boolean isWorldPass();
        /** dense 仍按原阈值，共享几何可单独放开到更小的 mesh（弹药 display）。 */
        default VertexConsumer wrap(VertexConsumer consumer, int minVertices, int sharedMinVertices,
                                    boolean mainTargetDuringThermal) {
            return wrap(consumer, minVertices);
        }
        /** 只认可不增加材质/顶点语义的 AR GUI 包装，未知包装一律不旁路。 */
        default boolean isPanelSource(MultiBufferSource source, MultiBufferSource expected) { return false; }

        default void withOwnshipLayer(MultiBufferSource world, MultiBufferSource.BufferSource fallback,
                                      Runnable before, Runnable after, Runnable submit) {
            submit.run();
        }
    }

    private RVP_AcceleratedMeshCompat() {}

    /** 本体舰艇不经过 RVP 车体模型入口，仅对主世界的普通 AR 消费者选择 dense。 */
    public static MultiBufferSource wrapVesselMeshSource(MultiBufferSource source, ResourceLocation texture,
                                                         int minVertices) {
        // 调用本体热像和 RVP 光影状态，额外变换和特殊渲染阶段均由原路径处理。
        if (texture == null || minVertices <= 0 || ThermalHandler.isActive() || RVP_LightingCompatibility.shadersActive()) {
            return source;
        }
        // 调用可选桥检查，限制到主缓冲或 AR 对它的透明转发，不剥离描边等包装。
        ConsumerWrapper active = getWrapper();
        if (active == null) return source;
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        if (source != buffers && !active.isPanelSource(source, buffers)) return source;
        // 材质按实例匹配，透明、双面和特殊骨骼继续使用原来的消费者。
        return wrapCutout(source, RVP_RenderTypes.polyMeshCutout(texture), active, minVertices, DENSE_ONLY, false);
    }

    /** 只包装主体单面 cutout mesh；其它材质与未加速消费者原样返回。 */
    public static MultiBufferSource wrapOpaqueMeshSource(MultiBufferSource source,
                                                         ResourceLocation texture,
                                                         int largestMeshVertices) {
        return wrapOpaqueMeshSource(source, texture, largestMeshVertices, false);
    }

    /** 弹药 display 传入 unconditionalShared，共享几何不再受顶点阈值限制；dense 仍用原阈值。 */
    public static MultiBufferSource wrapOpaqueMeshSource(MultiBufferSource source,
                                                         ResourceLocation texture,
                                                         int largestMeshVertices,
                                                         boolean unconditionalShared) {
        // 调用本项目客户端配置，允许用户独立关闭 dense 优化作 A/B 对照。
        if (texture == null || !RVP_ClientConfig.isAcceleratedDenseMeshEnabled()) {
            return source;
        }
        // 模型准入和共享绘制始终使用原通用门槛，降低单块 dense 阈值不能扩大包装范围。
        int baseMinVertices = RVP_ClientConfig.getAcceleratedDenseMinVertices();
        if (!unconditionalShared && largestMeshVertices < baseMinVertices) {
            return source;
        }
        ConsumerWrapper active = getWrapper();
        if (active == null) {
            return source;
        }
        int sharedMinVertices = unconditionalShared ? 0 : baseMinVertices;
        // 弹药 display 和热像两遍都保留原提交策略，普通车体才读取独立设置。
        boolean thermal = ThermalHandler.isActive();
        int worldMinVertices = unconditionalShared || thermal ? 0 : RVP_ClientConfig.getWorldDenseMinVertices();
        int minVertices = baseMinVertices;
        // 调用已知的渲染阶段、目标和材质检查。未知来源、展板、光影和本机离屏绘制不切换。
        if (worldMinVertices > 0 && worldMinVertices != baseMinVertices && active.isWorldPass()
                && !RVP_LightingCompatibility.shadersActive() && !RVP_EodasRenderer.submittingOwnship()
                && !RVP_HitPanelMesh.accepts(source)) {
            var world = Minecraft.getInstance().renderBuffers().bufferSource();
            // 只认可主缓冲本身和 AR 的无修饰转发，不拆解其他包装。
            if (source == world || active.isPanelSource(source, world)) minVertices = worldMinVertices;
        }
        // 每次模型提交只核对一次目标。主画面不必因热缓冲的额外重绘失去自己的网格缓存。
        boolean mainTargetDuringThermal = false;
        if (thermal && RVP_SharedOpaqueMesh.canDrawThermal()) {
            Minecraft minecraft = Minecraft.getInstance();
            MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
            mainTargetDuringThermal = (source == buffers || active.isPanelSource(source, buffers))
                    && minecraft.getMainRenderTarget().frameBufferId
                    == GlStateManager._getInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        }
        // 调用现有 RenderType 获取同一材质实例，不包装透明、双面、热成像或特殊骨通道。
        return wrapCutout(source, RVP_RenderTypes.polyMeshCutout(texture), active, minVertices,
                sharedMinVertices, mainTargetDuringThermal);
    }

    /** 先通过原来源取得消费者，再按同一材质身份选择提交策略。 */
    static MultiBufferSource wrapCutout(MultiBufferSource source, RenderType cutoutMesh, ConsumerWrapper active,
                                       int minVertices, int sharedMinVertices, boolean shareMainTarget) {
        return type -> {
            VertexConsumer original = source.getBuffer(type);
            return type == cutoutMesh ? active.wrap(original, minVertices, sharedMinVertices, shareMainTarget) : original;
        };
    }

    /** 识别 AR 的透明转发 source，仍保留其正常消费者，不解包 raw builder。 */
    public static boolean isPanelSource(MultiBufferSource source, MultiBufferSource expected) {
        ConsumerWrapper bridge = getWrapper();
        return bridge != null && bridge.isPanelSource(source, expected);
    }

    public static void withOwnshipLayer(MultiBufferSource world, MultiBufferSource.BufferSource fallback,
                                       Runnable before, Runnable after, Runnable submit) {
        ConsumerWrapper bridge = getWrapper();
        if (bridge == null) {
            submit.run();
        } else {
            bridge.withOwnshipLayer(world, fallback, before, after, submit);
        }
    }

    /** 延迟加载公开 AR API；卸载 AR 时既不解析其类型，也不改变原始消费者。 */
    private static ConsumerWrapper getWrapper() {
        if (!initialized) {
            initialized = true;
            if (!ModList.get().isLoaded("acceleratedrendering")) {
                return null;
            }
            try {
                Class<?> bridge = Class.forName(BRIDGE_CLASS, true,
                        RVP_AcceleratedMeshCompat.class.getClassLoader());
                wrapper = (ConsumerWrapper) bridge.getConstructor().newInstance();
            } catch (ReflectiveOperationException | LinkageError | ClassCastException exception) {
                LOGGER.warn("RVP mesh: AR dense 接口不可用，继续使用原有 SBM 渲染", exception);
            }
        }
        return wrapper;
    }
}
