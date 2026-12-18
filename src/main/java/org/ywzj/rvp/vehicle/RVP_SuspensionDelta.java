package org.ywzj.rvp.vehicle;

import org.ywzj.vehicle.custom.sync.SyncDataEntry;

import java.util.List;

/** 每轮只有一次增量广播。两个端点足以界定所有观察者上次收到的行程，无需维护玩家表。 */
final class RVP_SuspensionDelta {
    // 本体 0.6.3 先定义三个通用字段，再定义悬挂行程和接地。
    private static final int COMPRESSION = 3, GROUNDED = 4;
    // 行程单位为格。等于阈值时发送。
    private static final float LIMIT = 0.005f;
    // 最近一次广播与此后各次单人全量的行程范围。离开者最多使下一次广播提前。
    private float low = Float.POSITIVE_INFINITY, high = Float.NEGATIVE_INFINITY;
    // 保留本体最新行程条目，接地单独变化时沿用其原始版本。
    private SyncDataEntry<?> latest;

    void reset() {
        low = Float.POSITIVE_INFINITY;
        high = Float.NEGATIVE_INFINITY;
        latest = null;
    }

    void includeFull(List<SyncDataEntry<?>> entries) {
        for (var entry : entries) {
            if (entry.index() == COMPRESSION) {
                latest = entry;
                float value = (float) entry.value();
                low = Math.min(low, value);
                high = Math.max(high, value);
                return;
            }
        }
    }

    void filter(List<SyncDataEntry<?>> entries) {
        if (entries.isEmpty()) return;
        int travel = -1, contact = -1;
        for (int i = 0; i < entries.size(); i++) {
            int field = entries.get(i).index();
            if (field == COMPRESSION) travel = i;
            if (field == GROUNDED) contact = i;
        }
        if (travel >= 0) latest = entries.get(travel);
        if (latest == null || (travel < 0 && contact < 0)) return;
        float value = (float) latest.value();
        // 每一位接收者都仍在误差范围内才可省略。只修改本次 packDirty 新建的列表。
        if (contact < 0 && Math.abs(value - low) < LIMIT && Math.abs(value - high) < LIMIT) {
            entries.remove(travel);
            return;
        }
        if (travel < 0) entries.add(contact, latest);
        low = high = value;
    }
}
