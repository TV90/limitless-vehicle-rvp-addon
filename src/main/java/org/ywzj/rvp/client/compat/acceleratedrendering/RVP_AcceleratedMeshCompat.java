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
import org.ywzj.rvp.client.render.RVP_RenderTypes;
import org.ywzj.rvp.config.RVP_ClientConfig;
import org.ywzj.vehicle.client.shader.ThermalHandler;

/** 可选 AR 的客户端入口；本类不在常量池中引用任何 AR 类型。 */
public final class RVP_AcceleratedMeshCompat {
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
        int minVertices = RVP_ClientConfig.getAcceleratedDenseMinVertices();
        if (!unconditionalShared && largestMeshVertices < minVertices) {
            return source;
        }
        ConsumerWrapper active = getWrapper();
        if (active == null) {
            return source;
        }
        int sharedMinVertices = unconditionalShared ? 0 : minVertices;
        // 每次模型提交只核对一次目标。主画面不必因热缓冲的额外重绘失去自己的网格缓存。
        boolean mainTargetDuringThermal = false;
        if (ThermalHandler.isActive() && RVP_SharedOpaqueMesh.canDrawThermal()) {
            Minecraft minecraft = Minecraft.getInstance();
            MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
            mainTargetDuringThermal = (source == buffers || active.isPanelSource(source, buffers))
                    && minecraft.getMainRenderTarget().frameBufferId
                    == GlStateManager._getInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        }
        final boolean shareMainTarget = mainTargetDuringThermal;
        // 调用现有 RenderType 获取同一材质实例，不包装透明、双面、热成像或特殊骨通道。
        RenderType cutoutMesh = RVP_RenderTypes.polyMeshCutout(texture);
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
