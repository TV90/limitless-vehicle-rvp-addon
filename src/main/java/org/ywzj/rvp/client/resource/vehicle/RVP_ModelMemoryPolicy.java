package org.ywzj.rvp.client.resource.vehicle;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** 堆压力与闲置时间的独立策略。每秒采样一次，避免一次临时分配就反复重建。 */
final class RVP_ModelMemoryPolicy {
    // 进入压力区需要连续三次采样，降到低水位后恢复后台预热。
    private int consecutive;
    // 高水位锁定期间即使暂时降到预取线以下，也不立刻重新分配。
    private boolean pressure;

    /** 每轮限制待回收数量，不在渲染帧里触发 GC。 */
    record Budget(int limit, long idleNanos) {
        /** 调用方先排除有引用的条目，再从剩余条目中按实际使用时间排序。 */
        <T> List<Map.Entry<T, Long>> oldest(Map<T, Long> candidates, long now) {
            return candidates.entrySet().stream()
                    .filter(e -> now - e.getValue() >= idleNanos)
                    .sorted(Map.Entry.comparingByValue())
                    .limit(limit).toList();
        }
    }

    boolean allowPrefetch(double used) {
        return !pressure && used < 0.75;
    }

    Budget sample(double used) {
        if (used <= 0.68) pressure = false;
        consecutive = used >= 0.80 ? Math.min(3, consecutive + 1) : 0;
        boolean critical = used >= 0.90;
        if (critical || consecutive == 3) pressure = true;
        return new Budget(critical ? 4 : pressure ? 2 : 0, TimeUnit.SECONDS.toNanos(critical ? 5 : 15));
    }

    void reset() {
        consecutive = 0;
        pressure = false;
    }
}
