package org.ywzj.rvp.drive;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;

/** 主连接有序边界。切回时基准是跟踪器编码原点，不能拿插值中的显示坐标代替。 */
public record RVP_MotionRoute(long link, long previous, Reason reason, Vec3 base, RVP_DriveSnapshot state,
                              int trackerDelay) {
    /** 原版 ServerEntity 在 ++teleportDelay > 400 时改发绝对位置。 */
    public static final int CALIBRATION = 401;
    public enum Reason { UDP, LOSS, CORRECTION, STOP }

    /** 邻车可在 5 Hz 下跨过一次漏帧，座车和自车仍按原时限。单帧时效独立校验。 */
    public static boolean stalled(long gapNs, boolean observer, boolean aboard) {
        return gapNs >= (observer && !aboard ? 500_000_000L : 250_000_000L);
    }

    /** 两端从同一可靠标记确定观察节奏。回环对照组可保留原频率，线上不接受客户端选速。 */
    public static int shadowTicks(Reason reason) {
        if (reason != Reason.LOSS && reason != Reason.STOP) return 1;
        return RVP_DriveLink.LOCAL && Boolean.getBoolean("rvp.driveFullShadowQA") ? 1 : 10;
    }

    public static void encode(RVP_MotionRoute marker, FriendlyByteBuf out) {
        var s = marker.state;
        out.writeLong(marker.link).writeLong(marker.previous).writeByte(marker.reason.ordinal());
        out.writeDouble(marker.base.x).writeDouble(marker.base.y).writeDouble(marker.base.z);
        out.writeInt(s.entity()).writeLong(s.tracking()).writeLong(s.motion()).writeInt(s.tick())
                .writeLong(s.sentMs()).writeLong(s.input());
        out.writeDouble(s.x()).writeDouble(s.y()).writeDouble(s.z())
                .writeDouble(s.vx()).writeDouble(s.vy()).writeDouble(s.vz());
        out.writeFloat(s.pitch()).writeFloat(s.yaw()).writeFloat(s.bank()).writeBoolean(s.grounded()).writeShort(marker.trackerDelay);
    }

    public static RVP_MotionRoute decode(FriendlyByteBuf in) {
        if (in.readableBytes() != 144) throw new IllegalArgumentException("drive marker length");
        long link = in.readLong(), previous = in.readLong();
        int reason = in.readUnsignedByte();
        var base = new Vec3(in.readDouble(), in.readDouble(), in.readDouble());
        var s = new RVP_DriveSnapshot(in.readInt(), in.readLong(), in.readLong(), in.readInt(), in.readLong(), in.readLong(),
                in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(),
                in.readFloat(), in.readFloat(), in.readFloat(), in.readBoolean());
        int delay = in.readUnsignedShort();
        if (link == 0 || previous <= 0 || delay >= CALIBRATION || reason >= Reason.values().length || s.tracking() <= 0 || s.entity() < 0
                || s.tick() < 0 || s.sentMs() <= 0 || s.input() < 0
                || (reason == Reason.UDP.ordinal() ? s.motion() != previous : s.motion() <= previous)
                || !finite(base, s)) throw new IllegalArgumentException("invalid drive marker");
        return new RVP_MotionRoute(link, previous, Reason.values()[reason], base, s, delay);
    }

    static boolean finite(Vec3 base, RVP_DriveSnapshot s) {
        return Double.isFinite(base.x) && Double.isFinite(base.y) && Double.isFinite(base.z)
                && Double.isFinite(s.x()) && Double.isFinite(s.y()) && Double.isFinite(s.z())
                && Double.isFinite(s.vx()) && Double.isFinite(s.vy()) && Double.isFinite(s.vz())
                && Float.isFinite(s.pitch()) && Float.isFinite(s.yaw()) && Float.isFinite(s.bank());
    }
}
