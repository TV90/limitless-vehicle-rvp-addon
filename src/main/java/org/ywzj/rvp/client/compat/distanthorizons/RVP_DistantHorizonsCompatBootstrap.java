package org.ywzj.rvp.client.compat.distanthorizons;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.minecraftforge.fml.ModList;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.ywzj.rvp.client.compat.distanthorizons.realvehicleprotect.RVP_DhTrackedVehicleModelCache;
import org.ywzj.rvp.config.RVP_ClientConfig;

import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.CompletableFuture;

/**
 * 不引用任何 DH 类型的客户端可选依赖入口。
 *
 * <p>只有确认模组存在后才反射加载强类型 API 7 桥，保证无 DH 与专用服务器不会解析 DH 常量池。</p>
 */
public final class RVP_DistantHorizonsCompatBootstrap {
    /** Distant Horizons Forge 模组 ID。 */
    private static final String DH_MOD_ID = "distanthorizons";
    /** 唯一直接引用 DH API 类型的桥接类名。 */
    private static final String BRIDGE_CLASS_NAME =
            "org.ywzj.rvp.client.compat.distanthorizons.RVP_DhApi7Bridge";
    /** 客户端兼容初始化日志。 */
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 当前运行期是否安装了 DH。 */
    private static boolean dhLoaded;
    /** 反射桥是否已成功进入等待/监听状态。 */
    private static boolean bridgeInstalled;
    /** DH 强类型桥的运行期能力与永久失败原因。 */
    private static final RVP_DhCompatAvailability AVAILABILITY = new RVP_DhCompatAvailability();
    /** DH 官方配置当前是否启用 LOD 渲染；桥初始化前保守视为启用。 */
    private static volatile boolean dhRenderingEnabled = true;
    /** DH 初始化后安装的远景选点入口；未安装 DH 时保持 null，不加载 API 类型。 */
    private static volatile FocusTerrainRaycaster focusTerrainRaycaster;

    private RVP_DistantHorizonsCompatBootstrap() {
    }

    /** 只有强类型桥校验版本成功后才安装公开地形查询，不依赖深度合成是否启用。 */
    public static void installFocusTerrainRaycaster(FocusTerrainRaycaster raycaster) {
        focusTerrainRaycaster = raycaster;
    }

    /** 返回远景选点是否可用；未安装或未完成 DH 初始化时不进行后台查询。 */
    public static boolean canRaycastFocusTerrain() {
        // 调用已有 DH 渲染状态查询，不将 RVP 深度合成开关误当成远景数据开关。
        return focusTerrainRaycaster != null && isDhRenderingEnabled();
    }

    /** 异步查询远景真实表面；可选依赖不可用时返回已完成的空结果。 */
    public static CompletableFuture<Vec3> raycastFocusTerrain(Level level, Vec3 origin,
                                                              Vec3 direction, int maxDistance) {
        // 调用能力检查，无 DH 环境不会解析强类型桥或启动后台线程。
        if (!canRaycastFocusTerrain()) {
            return CompletableFuture.completedFuture(null);
        }
        try {
            // 调用已安装的官方 API 桥，结果由焦点服务按世界、武器站和输入代次验证。
            return focusTerrainRaycaster.raycast(level, origin, direction, maxDistance);
        } catch (RuntimeException | LinkageError unavailable) {
            return CompletableFuture.completedFuture(null);
        }
    }

    /** 不暴露任何 DH 类型的可选远景射线接口。 */
    @FunctionalInterface
    public interface FocusTerrainRaycaster {
        /** 查询指定世界中射线前方的真实远景表面，距离单位为方块。 */
        CompletableFuture<Vec3> raycast(Level level, Vec3 origin, Vec3 direction, int maxDistance);
    }

    /** 在客户端 setup 队列中检查可选依赖并安装强类型桥。 */
    public static void initialize() {
        dhLoaded = ModList.get().isLoaded(DH_MOD_ID);
        if (!dhLoaded) {
            return;
        }
        // 调用本项目兼容可用性状态，标记等待 DH 初始化回调的过渡阶段。
        AVAILABILITY.markUnavailable(RVP_DhCompatAvailability.BRIDGE_INITIALIZING);
        try {
            Class<?> bridgeClass = Class.forName(BRIDGE_CLASS_NAME, true,
                    RVP_DistantHorizonsCompatBootstrap.class.getClassLoader());
            // 调用本项目强类型桥初始化入口，并读取初始化事件是否实际绑定成功。
            Object installResult = bridgeClass.getMethod("initialize").invoke(null);
            bridgeInstalled = Boolean.TRUE.equals(installResult);
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException
                 | InvocationTargetException | LinkageError exception) {
            bridgeInstalled = false;
            // 调用本项目兼容可用性状态，保留反射边界加载失败原因供后续帧降级。
            AVAILABILITY.markUnavailable("DH_BRIDGE_LOAD_FAILED");
            LOGGER.warn("RVP DH compat: state=FALLBACK reason=DH_BRIDGE_LOAD_FAILED", exception);
        }
    }

    /** 只要 DH 已安装且用户未关闭兼容，就在 AFTER_SKY 建立可降级计划。 */
    public static boolean shouldPrepareDhRoute() {
        return dhLoaded
                && dhRenderingEnabled
                && RVP_ClientConfig.getDistantHorizonsCompatMode()
                != RVP_ClientConfig.DistantHorizonsCompatMode.OFF;
    }

    /** 由已隔离的强类型桥同步 DH 官方 renderingEnabled 配置。 */
    public static void updateDhRenderingEnabled(boolean enabled) {
        dhRenderingEnabled = enabled;
    }

    /** 查询 DH 是否安装且开启地形渲染；RVP 兼容模式 OFF 不代表 DH 自身关闭。 */
    public static boolean isDhRenderingEnabled() {
        return dhLoaded && dhRenderingEnabled;
    }

    /** 由强类型桥记录已观察到的 DH API 版本。 */
    public static void updateApiVersion(String version) {
        // 调用本项目兼容可用性状态，使成功与失败日志输出运行期真实 API 版本。
        AVAILABILITY.updateApiVersion(version);
    }

    /** 由强类型桥在全部能力校验和 before-apply 绑定成功后标记就绪。 */
    public static void markDepthCompositeReady() {
        // 调用本项目兼容可用性状态，只有完成全部校验后才允许逐帧无事件原因。
        AVAILABILITY.markReady();
    }

    /** 由强类型桥保留初始化或事件绑定的明确失败原因。 */
    public static void markDepthCompositeUnavailable(String reason) {
        // 调用本项目兼容可用性状态，跨帧保留初始化或绑定的永久失败原因。
        AVAILABILITY.markUnavailable(reason);
    }

    /** 返回新帧应使用的初始原因，防止永久失败被误报为本帧无事件。 */
    public static String failureReasonForFrame() {
        // 调用本项目兼容可用性状态，为帧协调器提供不会覆盖永久失败的初始原因。
        return AVAILABILITY.failureReasonForFrame();
    }

    /** 返回深度合成桥是否已完成全部校验。 */
    public static boolean isDepthCompositeReady() {
        // 调用本项目兼容可用性状态，阻止未就绪桥进入纹理合成。
        return AVAILABILITY.isDepthCompositeReady();
    }

    /** 返回运行期实际 DH API 版本，供受限诊断日志使用。 */
    public static String getApiVersion() {
        // 调用本项目兼容可用性状态，读取初始化回调记录的实际 API 版本。
        return AVAILABILITY.apiVersion();
    }

    /** 返回强类型 DH 桥是否已安装，供诊断使用。 */
    public static boolean isBridgeInstalled() {
        return bridgeInstalled;
    }

    /** 资源重载、换世界或退出时释放所有 RVP 自有 GL 资源与未消费计划。 */
    public static void clearClientResources() {
        // 调用本项目帧协调器，丢弃旧世界或旧资源代际的候选引用。
        RVP_DhVehicleFrameCoordinator.clear();
        // 调用真实载具保护模型缓存，释放旧世界或旧资源代际的姿态副本引用。
        RVP_DhTrackedVehicleModelCache.clear();
        if (RenderSystem.isOnRenderThread()) {
            // 调用普通远距资源清理，复用既有重载/换世界/退出入口，且不要求安装 DH。
            org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteWorldRenderPass.release();
            RVP_DhDepthCompositeRenderer.release();
        } else {
            // 调用 RenderSystem 渲染队列，确保 GL 对象只在渲染线程删除。
            RenderSystem.recordRenderCall(() -> {
                org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteWorldRenderPass.release();
                RVP_DhDepthCompositeRenderer.release();
            });
        }
    }
}
