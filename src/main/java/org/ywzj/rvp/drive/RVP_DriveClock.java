package org.ywzj.rvp.drive;

/** 增强 TCP 与固定端口试验使用专服的单调时间。同机临时端口保留原有毫秒采样口径。 */
public final class RVP_DriveClock {
    /** 专服启动时的毫秒标尺，之后不受系统校时影响。 */
    private static final long ORIGIN = System.currentTimeMillis() - System.nanoTime() / 1_000_000L;
    /** 最近一次校准时专服已经到达的时刻。 */
    private long serverMs;
    /** 对应的本机接收时刻，不能与专服的 nanoTime 直接相减。 */
    private long receivedNs;

    public static long serverNow() {
        return ORIGIN + System.nanoTime() / 1_000_000L;
    }

    public void sync(long stamp, long nowNs) {
        // 下行排队只能让输入更早失效。积压后到达的旧校准不能把时间往回拨。
        if (stamp <= 0 || (serverMs != 0 && stamp <= estimate(nowNs))) return;
        serverMs = stamp;
        receivedNs = nowNs;
    }

    public long estimate(long nowNs) {
        // 校准之间每秒留出约 1 ms 的时钟漂移余量，避免客户端快钟长期累积成未来输入。
        return serverMs == 0 ? System.currentTimeMillis() : serverMs + (nowNs - receivedNs) / 1_001_000L;
    }
}
