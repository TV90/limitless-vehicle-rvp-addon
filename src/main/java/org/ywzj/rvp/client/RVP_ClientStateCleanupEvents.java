package org.ywzj.rvp.client;

import com.mojang.logging.LogUtils;
import com.sighs.apricityui.layout.LayoutMeasureCache;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.render.RVP_CustomMountRenderLogic;
import org.ywzj.rvp.client.shader.RVP_EodasRenderer;
import org.ywzj.rvp.client.state.RVP_ClientIff;
import org.ywzj.rvp.client.state.RVP_ClientHitlState;
import org.ywzj.rvp.client.state.RVP_EodasState;
import org.ywzj.rvp.client.visual.vehicle.RVP_MuzzleSmokeEmitter;
import org.ywzj.rvp.event.RVP_StateCleanupEvents;
import org.ywzj.rvp.guidance.RVP_OpticalConfidenceFormula;
import org.ywzj.rvp.guidance.RVP_OpticalConfidenceRuntime;
import org.ywzj.vehicle.all.AllItems;

/**
 * [RVP] 客户端运行期缓存清理入口。
 *
 * <p>只在客户端世界卸载或断线时触发；模型/贴图资源缓存由资源 reload 监听器负责，
 * 本类只清按实体或客户端会话积累的运行期数据。</p>
 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_ClientStateCleanupEvents {

    private RVP_ClientStateCleanupEvents() {
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            // 切世界后仍保留连接身份版本，防止旧包重新填入缓存。
            RVP_ClientIff.onUnload(event.getLevel());
            // 客户端维度切换也会触发 Unload，这里只清客户端自己的实体级缓存；
            // 共享侧表（GPS/空爆测距等）留到真正断线/退出世界再清，避免误删用户设置。
            clearClientLevelCaches();
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        // 退出连接后恢复默认公式，维度切换时继续使用当前服务端下发的设置。
        RVP_OpticalConfidenceRuntime.setClient(RVP_OpticalConfidenceFormula.DEFAULT);
        // 只有退出连接时才允许从较低的版本重新接收。
        RVP_ClientIff.disconnect();
        // 只有物理断线才销毁玩家级 UDP 通路。
        org.ywzj.rvp.client.drive.RVP_DriveClient.disconnect();
        clearClientLevelCaches();
        // 断线/退出世界：单人模式与集成服务端同 JVM，一并清掉共享运行期侧表。
        RVP_StateCleanupEvents.clearAll();
    }

    /** 降落伞物品常驻注册表，其渲染器记住最后一个穿戴者，下次穿戴时由本体重新创建。 */
    private static void releaseParachuteRenderer() {
        if (!AllItems.PARACHUTE_PACK.isPresent()) return;
        // 只处理降落伞扩展，避免调用盔甲模型接口触发构造。
        var extension = IClientItemExtensions.of(AllItems.PARACHUTE_PACK.get());
        try {
            var renderer = extension.getClass().getDeclaredField("renderer");
            renderer.setAccessible(true);
            renderer.set(extension, null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LogUtils.getLogger().warn("[RVP] 无法释放降落伞渲染器", e);
        }
    }

    /** 未登记到全局表的下拉框也会被渲染线程的测量结果保留。只丢弃闲置的尺寸缓存。 */
    static void releaseLayoutCache() {
        try {
            if (LayoutMeasureCache.isActive()) return;
            var state = LayoutMeasureCache.class.getDeclaredField("STATE");
            state.setAccessible(true);
            ((ThreadLocal<?>) state.get(null)).remove();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            LogUtils.getLogger().warn("[RVP] 无法释放 Apricity 旧布局缓存", e);
        }
    }

    private static void clearClientLevelCaches() {
        // 载具实体编号可能在重连后复用，旧世界的告警和声音一并清除。
        org.ywzj.rvp.client.state.RVP_ClientMissileTrackAlert.clear();
        // 地点和延迟减速板输入只属于原客户端世界。
        org.ywzj.rvp.client.state.RVP_AircraftMark.INSTANCE.clear();
        // 每次换世界或退出释放本车驾驶凭证和回环端口。
        org.ywzj.rvp.client.drive.RVP_DriveClient.clear();
        // 电视导弹会话与右键保护均绑定客户端世界，卸载时一起释放。
        RVP_ClientHitlState.clearForWorldChange();
        RVP_EodasState.reset();
        RVP_EodasRenderer.clear();
        // 炮口烟节流表的 value 反向引用载具 key，必须显式清空。
        RVP_MuzzleSmokeEmitter.clearAll();
        // 直接切换维度也要丢弃旧载具的待发烟、瞄准采样和提前量目标。
        org.ywzj.rvp.client.visual.vehicle.RVP_DelayedMuzzleSmokeEmitter.clearPendingEmissions();
        org.ywzj.rvp.client.state.RVP_ScopeViewSyncClient.reset();
        org.ywzj.rvp.client.state.RVP_MachinegunLeadState.clearAll();
        // 解除物品渲染缓存经穿戴者和枪械物品栈指向旧世界的引用。
        releaseParachuteRenderer();
        // 不干预当前文档与控件，留待下一次布局时重新测量。
        releaseLayoutCache();
        org.ywzj.rvp.client.compat.RVP_TaczClientCompat.clearRenderedStacks();
        // 挂架弹药预测按实体 id 记录，断线/换世界后无恢复意义。
        RVP_CustomMountRenderLogic.clearPredictedAmmo();
        // 雷达主控快照按实体 id 记录，旧 id 不应跨世界残留。
        RVP_ClientEvents.clearRadarSnapshots();
        // 母车地图资格绑定本世界的子机实体编号。
        org.ywzj.rvp.client.state.RVP_RemoteArtilleryClient.clear();
        org.ywzj.rvp.client.state.RVP_RemoteAirDefenseClient.clear();
        org.ywzj.rvp.client.state.RVP_ClientRadarTargetHeights.clear();
        // APS 总开关镜像按实体 ID 记录，换世界/断线后不能遗留到下一局。
        org.ywzj.rvp.client.state.RVP_ClientApsPowerState.clear();
        // 部署式车载无人机干扰镜像按实体 ID 记录，换世界/断线必须清空。
        org.ywzj.rvp.ecm.RVP_UavJamManager.clearClientState();
    }
}
