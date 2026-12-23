package org.ywzj.rvp.entity.projectile;

import java.util.Arrays;
import java.util.List;

/** 滑动窗口统计每 Tick 转向角；只保留最近容量个样本并按时间顺序交接。 */
final class RVP_ManeuverWindow {

    private double[] samples = new double[0];
    private int count;
    private int next;
    private double sum;

    /** 按新容量清空窗口。 */
    void reset(int capacity) {
        int size = Math.max(capacity, 1);
        if (samples.length != size) {
            samples = new double[size];
        } else {
            Arrays.fill(samples, 0.0);
        }
        count = 0;
        next = 0;
        sum = 0.0;
    }

    /** 容量变化时保留最近的样本，供窗口长度热更新或快照恢复后继续统计。 */
    void ensureCapacity(int capacity) {
        int size = Math.max(capacity, 1);
        if (samples.length == size) {
            return;
        }
        double[] previous = snapshot();
        reset(size);
        int start = Math.max(0, previous.length - size);
        for (int i = start; i < previous.length; i++) {
            record(previous[i]);
        }
    }

    /** 追加一个样本；非有限值按 0 计，负值按 0 计。 */
    void record(double sample) {
        if (samples.length == 0) {
            reset(1);
        }
        double value = Double.isFinite(sample) ? Math.max(sample, 0.0) : 0.0;
        if (count < samples.length) {
            samples[next] = value;
            sum += value;
            count++;
        } else {
            sum += value - samples[next];
            samples[next] = value;
        }
        next = (next + 1) % samples.length;
    }

    /** @return 样本数是否已达到窗口长度。 */
    boolean isFull() {
        return samples.length > 0 && count >= samples.length;
    }

    /** @return 当前窗口平均值；没有样本时为 0。 */
    double average() {
        return count == 0 ? 0.0 : sum / count;
    }

    /** @return 当前样本数。 */
    int count() {
        return count;
    }

    /** @return 按时间顺序复制当前样本。 */
    double[] snapshot() {
        double[] out = new double[count];
        int start = count < samples.length ? 0 : next;
        for (int i = 0; i < count; i++) {
            out[i] = samples[(start + i) % samples.length];
        }
        return out;
    }

    /** @return 按时间顺序复制的不可变列表，供快照记录与 NBT 保存。 */
    List<Double> snapshotList() {
        double[] copy = snapshot();
        Double[] boxed = new Double[copy.length];
        for (int i = 0; i < copy.length; i++) {
            boxed[i] = copy[i];
        }
        return List.of(boxed);
    }

    /** 用时间顺序的样本恢复窗口；只保留容量内最近的样本。 */
    void restore(List<Double> source) {
        if (source == null || source.isEmpty()) {
            reset(Math.max(samples.length, 1));
            return;
        }
        reset(Math.max(source.size(), 1));
        int start = Math.max(0, source.size() - samples.length);
        for (int i = start; i < source.size(); i++) {
            Double value = source.get(i);
            record(value == null ? 0.0 : value);
        }
    }
}
