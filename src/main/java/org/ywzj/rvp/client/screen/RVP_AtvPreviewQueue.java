package org.ywzj.rvp.client.screen;

import java.util.LinkedHashSet;

/** 仅由渲染线程消费。按实际帧间隔限速，不在卡顿后追赶积压任务。时间单位为纳秒。 */
final class RVP_AtvPreviewQueue<T> {
    /** 当前页去重后的候选，正常按屏幕顺序填充。 */
    private final LinkedHashSet<T> pending = new LinkedHashSet<>();
    /** 页面稳定时间及上次补图后的冷却截止点。 */
    private long readyAt;
    /** 上一帧进入图鉴的时间，用于在低帧率下主动降速。 */
    private long lastFrame;

    void reset(long now) {
        pending.clear();
        lastFrame = now;
        readyAt = now + 250_000_000L;
    }

    void add(T item) { pending.add(item); }

    /** 读盘命中的条目直接上传，不占用慢速建模名额。 */
    T takeCached(java.util.function.Predicate<T> ready) {
        var iterator = pending.iterator();
        while (iterator.hasNext()) {
            var item = iterator.next();
            if (ready.test(item)) {
                iterator.remove();
                return item;
            }
        }
        return null;
    }

    T poll(long now, T hovered) {
        long frame = now - lastFrame;
        lastFrame = now;
        if (pending.isEmpty() || now < readyAt || frame > 100_000_000L) return null;
        T next = pending.contains(hovered) ? hovered : pending.iterator().next();
        pending.remove(next);
        // 常规帧率最多每秒十张，帧率较低时至少隔六帧。
        readyAt = now + Math.max(100_000_000L, frame * 6);
        return next;
    }

    void completed(long start, long end) {
        // 复杂模型的单次开销越大，后续任务留出的空档越长，最多延后 1 秒。
        readyAt = Math.max(readyAt, end + Math.min(1_000_000_000L, (end - start) * 20));
    }
}
