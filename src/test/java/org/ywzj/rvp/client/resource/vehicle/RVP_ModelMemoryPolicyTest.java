package org.ywzj.rvp.client.resource.vehicle;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_ModelMemoryPolicyTest {
    @Test
    void skipsTransientSpikesAndStopsPrefetchBeforeTrimming() {
        var policy = new RVP_ModelMemoryPolicy();
        assertTrue(policy.allowPrefetch(.74));
        assertFalse(policy.allowPrefetch(.75));
        assertEquals(0, policy.sample(.83).limit());
        assertEquals(0, policy.sample(.81).limit());
        assertEquals(0, policy.sample(.79).limit());
        assertEquals(0, policy.sample(.80).limit());
        assertEquals(0, policy.sample(.80).limit());
        assertEquals(2, policy.sample(.80).limit());
        assertEquals(2, policy.sample(.70).limit());
        assertFalse(policy.allowPrefetch(.70));
        assertEquals(0, policy.sample(.68).limit());
        assertTrue(policy.allowPrefetch(.69));
    }

    @Test
    void criticalPressureHasAnIdleFloorAndBoundedBatch() {
        var policy = new RVP_ModelMemoryPolicy();
        var budget = policy.sample(.90);
        assertEquals(4, budget.limit());
        assertEquals(seconds(5), budget.idleNanos());
        assertTrue(budget.oldest(Map.of("fresh", seconds(16)), seconds(20)).isEmpty());
        assertEquals(4, budget.oldest(Map.of("a", 0L, "b", 1L, "c", 2L, "d", 3L, "e", 4L), seconds(20)).size());
        policy.reset();
        assertEquals(0, policy.sample(.83).limit());
        assertTrue(policy.allowPrefetch(.72));
    }

    @Test
    void choosesOldestEligibleUsesRegardlessOfIterationOrder() {
        var policy = new RVP_ModelMemoryPolicy();
        var times = Map.of("recent", seconds(22), "old", seconds(3), "oldest", 0L, "eligible", seconds(5));
        assertTrue(policy.sample(.83).oldest(times, seconds(23)).isEmpty());
        policy.sample(.83);
        var budget = policy.sample(.83);
        assertEquals(seconds(15), budget.idleNanos());
        assertEquals(List.of("oldest", "old"),
                budget.oldest(times, seconds(23)).stream().map(Map.Entry::getKey).toList());
        assertTrue(budget.oldest(Map.of("active", seconds(10)), seconds(24)).isEmpty());
    }

    private static long seconds(int seconds) {
        return TimeUnit.SECONDS.toNanos(seconds);
    }
}
