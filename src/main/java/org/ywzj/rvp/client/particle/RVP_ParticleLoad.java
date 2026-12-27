package org.ywzj.rvp.client.particle;

/**
 * 按实际请求量调节新增粒子。各类效果独立计数，不让长寿命烟柱用完命中火花的额度。
 * 不记录弹体或世界引用，不影响弹道、碰撞、爆炸和网络同步。
 */
final class RVP_ParticleLoad {
    enum Kind {
        // 目标为每刻的常态密集场景采样数，峰值为突发硬上限，最后一项为单段上限。
        SMOKE(76, 184, 24),
        FLAME(192, 416, 28),
        ENGINE(64, 154, 22),
        // 贴地烟浪单发每刻八枚，至少六个发射源维持原量。
        WASH(48, 120, 16),
        HIT(132, 248, 32),
        IMPACT(96, 160, 32),
        COOKOFF(116, 240, 32),
        // 一辆车原上限 48，至少两辆车的火柱保留完整分层。
        ROOF(104, 192, 32);

        /** 按粒子持续时间和绘制成本分配的每刻目标。 */
        final int target;
        /** 保护首个突发刻的绝对上限。 */
        final int ceiling;
        /** 限制单个高速来源的占比。 */
        final int perSource;

        Kind(int target, int ceiling, int perSource) {
            this.target = target;
            this.ceiling = ceiling;
            this.perSource = perSource;
        }
    }

    /** 单类计数器常驻，热路径不创建集合。 */
    private final Window[] windows = new Window[Kind.values().length];
    /** 上次采样所在客户端游戏刻。 */
    private long tick = Long.MIN_VALUE;
    /** 只在密集场景下使用的低帧率修正，低负载时保持原样。 */
    private double capacity = 1;

    RVP_ParticleLoad() {
        for (int i = 0; i < windows.length; i++) windows[i] = new Window();
    }

    private static final class Window {
        /** 记录裁剪前的合理需求，避免本刻少发导致下一刻过量反弹。 */
        int requested;
        /** 本刻已出现的批次数，短轨迹也要按一条轨迹计。 */
        int batches;
        /** 上一刻的批次规模，供首批请求估计同时在飞的弹药数量。 */
        int previousBatches;
        /** 本刻已批准的实际生成数。 */
        int emitted;
        /** 需求突增立即响应，回落时短暂平滑。 */
        double recent;
    }

    void advance(long now, int fps) {
        if (tick == now) return;
        boolean adjacent = tick != Long.MIN_VALUE && now == tick + 1;
        for (Window w : windows) {
            w.recent = adjacent ? Math.max(w.requested, w.recent * 0.78) : 0;
            w.previousBatches = adjacent ? w.batches : 0;
            w.requested = w.emitted = w.batches = 0;
        }
        tick = now;
        double target = fps <= 0 || fps >= 55 ? 1 : Math.max(.65, fps / 55.0);
        capacity = adjacent ? capacity + (target - capacity) * .18 : target;
    }

    /** 采用稳定的按源、按刻舍入，让尾迹沿整段均匀分布，多个发射口轮换获得余量。 */
    int take(Kind kind, int count, double distanceSq, int source) {
        if (count <= 0) return 0;
        Window w = windows[kind.ordinal()];
        int asked = Math.min(count, kind.perSource);
        w.requested = Math.min(65536, w.requested + asked);
        w.batches++;
        int available = kind.ceiling - w.emitted;
        if (available <= 0) return 0;

        double pressure = Math.max(w.recent, w.requested) / kind.target;
        // 少量轨迹和零星命中保留原有采样。仅在多源竞争时压低远处密度。
        if (pressure > 1) {
            double near = distanceSq <= 48 * 48 ? 1.22 : distanceSq <= 128 * 128 ? 1 : .79;
            double scale = Math.min(1, near * capacity / pressure);
            // 首次突发时没有上一刻的齐射规模可参考，先为尚未遍历到的弹药留出余量。
            double prior = Math.max(w.recent, kind.target);
            if (w.requested > prior) {
                double ratio = prior / w.requested;
                scale *= ratio * ratio;
            }
            double desired = asked * scale;
            if (kind == Kind.SMOKE || kind == Kind.ENGINE || kind == Kind.FLAME || kind == Kind.IMPACT) {
                // 一般规模的齐射至少保留本刻的弹尾或首颗命中火星。过载时轮换采样。
                double sources = Math.max(w.previousBatches, w.batches);
                desired = Math.max(desired, Math.min(1, kind.ceiling * .76 / sources));
            }
            asked = (int) (desired + fraction(source, tick));
        }
        int granted = Math.min(available, asked);
        w.emitted += granted;
        return granted;
    }

    /** 同一游戏刻内的点粒子以不同序号采样，避免整片火星一起闪烁。 */
    boolean point(Kind kind, double distanceSq) {
        return take(kind, 1, distanceSq, windows[kind.ordinal()].requested) > 0;
    }

    /** 均匀打散连续实体 ID，不消耗世界随机数。 */
    private static double fraction(int id, long tick) {
        int v = id * 0x9e3779b9 + (int) tick * 0x6d2b79f5;
        v ^= v >>> 16;
        v *= 0x7feb352d;
        return ((v ^ (v >>> 15)) & 0xffff) / 65536.0;
    }
}
