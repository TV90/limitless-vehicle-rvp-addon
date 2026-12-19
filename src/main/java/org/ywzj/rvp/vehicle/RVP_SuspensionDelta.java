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
    /** 下一次可以单独广播行程的载具物理刻。 */
    private int nextTick;
    /** 上次被推迟的行程仍需在到期时复查，即使本体没有新的变化。 */
    private boolean pending;

    void reset() {
        low = Float.POSITIVE_INFINITY;
        high = Float.NEGATIVE_INFINITY;
        latest = null;
        nextTick = 0;
        pending = false;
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

    void filter(List<SyncDataEntry<?>> entries, int tick, boolean shared) {
        if (entries.isEmpty() && !pending) return;
        int travel = -1, contact = -1;
        for (int i = 0; i < entries.size(); i++) {
            int field = entries.get(i).index();
            if (field == COMPRESSION) travel = i;
            if (field == GROUNDED) contact = i;
        }
        if (travel >= 0) latest = entries.get(travel);
        if (latest == null || (travel < 0 && contact < 0 && !pending)) return;
        float value = (float) latest.value();
        // 每一位接收者都仍在误差范围内才可省略。只修改本次 packDirty 新建的列表。
        if (contact < 0 && Math.abs(value - low) < LIMIT && Math.abs(value - high) < LIMIT) {
            if (travel >= 0) entries.remove(travel);
            pending = false;
            return;
        }
        // 仅合并纯行程。接地边沿、混合状态、首次广播保留当刻原值和版本。
        if (shared && tick < nextTick && (entries.isEmpty() || entries.size() == 1 && travel == 0)) {
            if (travel >= 0) entries.remove(travel);
            pending = true;
            return;
        }
        if (travel < 0) entries.add(contact < 0 ? entries.size() : contact, latest);
        pending = false;
        nextTick = tick + 3;
        low = high = value;
    }
}
