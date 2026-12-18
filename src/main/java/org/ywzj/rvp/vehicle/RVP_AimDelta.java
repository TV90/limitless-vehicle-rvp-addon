package org.ywzj.rvp.vehicle;

import org.ywzj.vehicle.custom.sync.SyncDataEntry;

import java.util.List;

/** 一个标准武器站的一条瞄准轴。保留本体条目，补发时不伪造字段版本。 */
final class RVP_AimDelta {
    // 本体 0.6.3 的俯仰和偏航在三个通用字段之后。
    private final int index;
    // 最后一次向所有跟踪者实际放行的原始角度和载具刻。
    private float sent = Float.NaN;
    private int sentTick;
    // 只保留最新微差。不能让连续微差推迟末次校正。
    private SyncDataEntry<?> pending;

    RVP_AimDelta(int index) {
        this.index = index;
    }

    void update(List<SyncDataEntry<?>> entries, int tick, boolean flush) {
        int pos = 0;
        while (pos < entries.size() && entries.get(pos).index() < index) pos++;
        boolean changed = pos < entries.size() && entries.get(pos).index() == index;
        if (!changed && pending == null) return;

        var latest = changed ? entries.get(pos) : pending;
        float angle = (float) latest.value();
        // 首值直发。无新变化的第一刻即补发，连续抖动最多等到上次广播后第 4 刻。
        if (!flush && changed && tick - sentTick < 4
                && Math.abs(Math.IEEEremainder((double) angle - sent, 360.0)) < 0.05) {
            pending = entries.remove(pos);
            return;
        }
        if (!changed) entries.add(pos, latest);
        sent = angle;
        sentTick = tick;
        pending = null;
    }
}
