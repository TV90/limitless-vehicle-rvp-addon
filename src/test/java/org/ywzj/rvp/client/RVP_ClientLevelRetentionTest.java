package org.ywzj.rvp.client;

import com.sighs.apricityui.layout.LayoutMeasureCache;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.parser.HTML;
import com.sighs.apricityui.registry.ApricityUIRegistry;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.client.screen.RVP_AuiVariantScreen;
import org.ywzj.rvp.client.state.RVP_MachinegunLeadState;
import org.ywzj.rvp.client.state.RVP_ScopeViewSyncClient;
import org.ywzj.rvp.client.visual.vehicle.RVP_DelayedMuzzleSmokeEmitter;

import java.util.Collection;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** L1：不依赖载具包，模拟连续切换维度和断线后的重复清理。 */
class RVP_ClientLevelRetentionTest {
    private static Object field(Class<?> owner, String name) throws ReflectiveOperationException {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void directWorldSwitchDropsOldTargetsAndDelayedShots() throws ReflectiveOperationException {
        var smoke = RVP_DelayedMuzzleSmokeEmitter.class;
        var scope = RVP_ScopeViewSyncClient.class;
        var caches = new Map<?, ?>[]{(Map<?, ?>) field(smoke, "LAST_SCHEDULE_TICKS"),
                (Map<?, ?>) field(scope, "INTENT_AIM_DIR"), (Map<?, ?>) field(scope, "LAST_CROSSHAIR_HIT"),
                (Map<?, ?>) field(RVP_MachinegunLeadState.class, "STATES")};
        var queue = (Collection<Object>) field(smoke, "PENDING_EMISSIONS");
        for (int i = 0; i < 64; i++) {
            Object previous = new Object();
            for (var cache : caches) ((Map<Object, Object>) cache).put(previous, previous);
            queue.add(previous);
            // 不依赖两局之间出现空世界或等待下一次开火。
            RVP_DelayedMuzzleSmokeEmitter.clearPendingEmissions();
            RVP_ScopeViewSyncClient.reset();
            RVP_MachinegunLeadState.clearAll();
            assertTrue(queue.isEmpty());
            for (var cache : caches) assertTrue(cache.isEmpty());
        }
    }

    @Test
    void onlyUnregistersClosedWorkshopElements() throws ReflectiveOperationException {
        String first = "retention-first.html", second = "retention-second.html";
        HTML.putTemple(first, "<html><body><div id='old'></div></body></html>");
        HTML.putTemple(second, "<html><body><div id='active'></div></body></html>");
        Document closed = Document.create(first);
        Document active = Document.create(second);
        var registry = ApricityUIRegistry.ELEMENTS;
        var release = RVP_AuiVariantScreen.class.getDeclaredMethod("releaseDocument", Document.class);
        release.setAccessible(true);
        try {
            // 离屏测试没有 Forge 的标签注册阶段，显式登记两个文档各自的离树节点。
            registry.add(closed.createElement("div"));
            registry.add(active.createElement("div"));
            assertTrue(registry.stream().anyMatch(e -> e.getOwnerDocument() == closed));
            long kept = registry.stream().filter(e -> e.getOwnerDocument() == active).count();
            assertTrue(kept > 0);
            // 模拟父类 removed 移除文档后的清理，不能干扰其他页面。
            closed.remove();
            release.invoke(null, closed);
            assertFalse(registry.stream().anyMatch(e -> e.getOwnerDocument() == closed));
            assertEquals(kept, registry.stream().filter(e -> e.getOwnerDocument() == active).count());
        } finally {
            active.remove();
            closed.remove();
            registry.removeIf(e -> e.getOwnerDocument() == closed || e.getOwnerDocument() == active);
        }
    }

    @Test
    void layoutCanFinishAndRebuildAfterWorldChange() throws ReflectiveOperationException {
        var local = (ThreadLocal<?>) field(LayoutMeasureCache.class, "STATE");
        LayoutMeasureCache.begin();
        Object active = local.get();
        try {
            // 正在排版时不能销毁当前缓存。
            RVP_ClientStateCleanupEvents.releaseLayoutCache();
            assertSame(active, local.get());
            assertTrue(LayoutMeasureCache.isActive());
        } finally {
            LayoutMeasureCache.end();
        }
        // 卸载、登出连续发生时重复释放也安全。
        RVP_ClientStateCleanupEvents.releaseLayoutCache();
        RVP_ClientStateCleanupEvents.releaseLayoutCache();
        assertNull(local.get());
        LayoutMeasureCache.begin();
        try {
            assertNotSame(active, local.get());
            assertTrue(LayoutMeasureCache.isActive());
        } finally {
            LayoutMeasureCache.end();
            RVP_ClientStateCleanupEvents.releaseLayoutCache();
        }
    }
}
