package org.ywzj.rvp.client.screen;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.guidance.RVP_AtvBindings.Key;

import static org.junit.jupiter.api.Assertions.*;

class RVP_AtvPreviewQueueTest {
    private static final long MS = 1_000_000;
    private final RVP_AtvPreviewQueue<Integer> queue = new RVP_AtvPreviewQueue<>();

    @Test void vehicleIconsNeverRequestCacheOrBuildEntities() {
        // 无游戏实例、世界和图形上下文时也必须安全跳过，包含缺少图标的第三方载具。
        var vehicle = new Key(true, ResourceLocation.tryParse("test:no_icon"));
        try (var previews = new RVP_AtvThumbnails()) {
            assertFalse(previews.request(vehicle));
            assertFalse(previews.canBuild(vehicle));
            assertFalse(previews.onDisk(vehicle));
            previews.build(vehicle);
            assertFalse(previews.has(vehicle));
        }
    }

    @Test void hoverFirstAndNoDuplicates() {
        queue.reset(0);
        queue.add(1);
        queue.add(1);
        queue.add(2);
        for (int i = 0; i < 250; i += 10) assertNull(queue.poll(i * MS, 2));
        assertEquals(2, queue.poll(250 * MS, 2));
        for (int i = 260; i < 350; i += 10) assertNull(queue.poll(i * MS, 2));
        assertEquals(1, queue.poll(350 * MS, 2));
        assertNull(queue.poll(450 * MS, null));
    }

    @Test void navigationDiscardsPreviousJobsAndDebounces() {
        queue.reset(0);
        queue.add(1);
        queue.reset(240 * MS);
        queue.add(3);
        for (int i = 240; i < 490; i += 10) assertNull(queue.poll(i * MS, 1));
        assertEquals(3, queue.poll(490 * MS, 1));
        assertNull(queue.poll(590 * MS, null));
    }

    @Test void expensiveBuildAndStalledFrameDoNotCauseCatchUp() {
        queue.reset(0);
        queue.add(1);
        queue.add(2);
        assertNull(queue.poll(500 * MS, null));
        assertEquals(1, queue.poll(510 * MS, null));
        queue.completed(510 * MS, 540 * MS);
        for (int i = 550; i < 1140; i += 10) assertNull(queue.poll(i * MS, null));
        assertEquals(2, queue.poll(1140 * MS, null));
    }

    @Test void pageMatchesPhysicalPixelsUntilCapped() {
        var grid = RVP_AtvGrid.fit(0, 0, 810, 460, 2);
        assertEquals(grid.width() * 2, grid.pixelWidth());
        assertEquals(grid.height() * 2, grid.pixelHeight());
        for (int w : new int[]{3000, 7680, 16000}) {
            var large = RVP_AtvGrid.fit(0, 0, w, 3000, 2);
            assertTrue(large.pixelWidth() <= 4096);
            assertTrue(large.pixelHeight() <= 2048);
            assertEquals(large.width() * large.pageScale(), large.pixelWidth(), .51);
            assertEquals(large.height() * large.pageScale(), large.pixelHeight(), .51);
        }
    }
}
