package org.ywzj.rvp.client.compat.acceleratedrendering;

import com.github.mcmodderanchor.simplebedrockmodel.v2.client.mesh.cache.MeshCacheResidency;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_SbmIdleCacheTest {
    @Test
    void activeBlocksAreKeptAndOnlyOneOf513IdleBlocksIsEvicted() throws Exception {
        var cache = new HashMap<Integer, Integer>();
        var clock = new AtomicLong();
        var residency = create(cache, clock, 128, 256L << 20);
        assertEquals(512, RVP_SbmIdleCache.configure(residency));
        assertEquals(512, RVP_SbmIdleCache.configure(residency));
        fill(cache, residency, 513);
        assertEquals(513, cache.size());
        residency.beginFrame(3);
        assertEquals(512, cache.size());
        clock.set(Duration.ofSeconds(301).toNanos());
        residency.beginFrame(4);
        assertEquals(0, cache.size());
    }

    @Test
    void byteBudgetStillEvictsAndCustomLimitsArePreserved() throws Exception {
        var cache = new HashMap<Integer, Integer>();
        var clock = new AtomicLong();
        var residency = create(cache, clock, 128, 4);
        assertEquals(512, RVP_SbmIdleCache.configure(residency));
        fill(cache, residency, 8);
        residency.beginFrame(3);
        assertEquals(4, cache.size());
        assertEquals(1024, RVP_SbmIdleCache.configure(create(new HashMap<>(), clock, 1024, 9999)));
    }

    private static MeshCacheResidency<Integer, Integer> create(Map<Integer, Integer> entries,
                                                               AtomicLong clock, int limit, long bytes) {
        return new MeshCacheResidency<>(entries, limit, bytes, clock::get, id -> 0,
                id -> false, id -> 1L, entries::remove);
    }

    private static void fill(Map<Integer, Integer> entries, MeshCacheResidency<Integer, Integer> residency, int count) {
        residency.beginFrame(1);
        for (int i = 0; i < count; i++) {
            Integer key = i;
            entries.put(key, key);
            residency.request(key, key);
        }
        residency.beginFrame(2);
    }
}
