package org.ywzj.rvp.client.state;

import org.ywzj.rvp.network.S2CMissileTrackAlert;

/** 单辆车的告警有效期。多枚同类弹只续期，使用客户端单调毫秒时钟。 */
public final class RVP_ClientLockWarningState {
    /** 每四刻刷新一次，允许丢一个刷新周期，随后停止告警。 */
    private static final long TRACK_MS = 500L;
    /** 当前驾驶载具，换车时整组丢弃。 */
    final int vehicleId;
    /** 主动雷达弹来袭。 */
    private long arhUntil = Long.MIN_VALUE;
    /** IR 和 AIR 共用一行。 */
    private long irUntil = Long.MIN_VALUE;
    /** 电视制导单独显示，但与红外共用声音。 */
    private long hitlUntil = Long.MIN_VALUE;
    /** 激光照射沿用原提示时长。 */
    private long laserUntil = Long.MIN_VALUE;
    /** 激光短音效约 490 毫秒，防止多路同时叠音。 */
    private long laserReadyAt = Long.MIN_VALUE;

    RVP_ClientLockWarningState(int vehicleId) {
        this.vehicleId = vehicleId;
    }

    void refresh(byte type, long now) {
        switch (type) {
            case S2CMissileTrackAlert.TYPE_ARH -> arhUntil = now + TRACK_MS;
            case S2CMissileTrackAlert.TYPE_AIR, S2CMissileTrackAlert.TYPE_IR -> irUntil = now + TRACK_MS;
            case S2CMissileTrackAlert.TYPE_HITL_TV -> hitlUntil = now + TRACK_MS;
            case S2CMissileTrackAlert.TYPE_LASER -> laserUntil = now + 1500L;
        }
    }

    boolean needsIrTone(long now) {
        return isIrTrack(now) || isHitlTvTrack(now);
    }

    boolean startLaserTone(long now) {
        if (now < laserReadyAt) return false;
        laserReadyAt = now + 500L;
        return true;
    }

    public boolean isArhTrack(long now) {
        return now < arhUntil;
    }

    public boolean isIrTrack(long now) {
        return now < irUntil;
    }

    public boolean isLaserTrack(long now) {
        return now < laserUntil;
    }

    public boolean isHitlTvTrack(long now) {
        return now < hitlUntil;
    }
}
