package org.ywzj.rvp.drive;

import java.nio.ByteBuffer;

/**
 * 自车同一物理刻的绝对状态。实体编号和两种代次须与可靠绑定匹配。
 * tick 为载具物理刻，sentMs 为专服单调毫秒，input 为最后采纳的输入序号（0 表示尚无输入）。
 * x/y/z 单位为格，vx/vy/vz 为格每刻，pitch/yaw/bank 为度，grounded 为接地状态。
 */
public record RVP_DriveSnapshot(int entity, long tracking, long motion, int tick, long sentMs, long input,
                                double x, double y, double z, double vx, double vy, double vz,
                                float pitch, float yaw, float bank, boolean grounded) {
    /** 40 字节身份及进度，25 字节位置、速度、三轴姿态和接地位。 */
    static final int BYTES = 65;
    /** 绝对位置按每格 4096 级保存为有符号整数。 */
    private static final int POS = 4096;
    /** 速度按每格每刻 1024 级保存为有符号短整数。 */
    private static final int VEL = 1024;
    /** 一圈 65536 级，跨 ±180° 按同一圆周量化。 */
    private static final double DEG = 360.0 / 65536;

    public boolean fresh(long nowMs) {
        // TCP 校时可能略慢于 UDP 抵达。只判断快照年龄，断流另按实际采用进度计时。
        long age = nowMs - sentMs;
        return nowMs > 0 && sentMs > 0 && age >= -100 && age <= 250;
    }

    private static boolean fits(double value, int scale, int min, int max) {
        long units = Math.round(value * scale);
        return Double.isFinite(value) && units >= min && units <= max;
    }

    public boolean encodable() {
        return entity >= 0 && tracking > 0 && motion > 0 && tick >= 0 && sentMs > 0 && input >= 0
                && fits(x, POS, Integer.MIN_VALUE, Integer.MAX_VALUE)
                && fits(y, POS, Integer.MIN_VALUE, Integer.MAX_VALUE)
                && fits(z, POS, Integer.MIN_VALUE, Integer.MAX_VALUE)
                && fits(vx, VEL, Short.MIN_VALUE, Short.MAX_VALUE)
                && fits(vy, VEL, Short.MIN_VALUE, Short.MAX_VALUE)
                && fits(vz, VEL, Short.MIN_VALUE, Short.MAX_VALUE)
                && Float.isFinite(pitch) && Float.isFinite(yaw) && Float.isFinite(bank);
    }

    private static short angle(float degrees) {
        long units = Math.round((degrees % 360.0) / DEG);
        return (short)(Math.floorMod(units + 32768, 65536) - 32768);
    }

    byte[] encode() {
        if (!encodable()) throw new IllegalArgumentException("drive snapshot out of range");
        return ByteBuffer.allocate(BYTES).putInt(entity).putLong(tracking).putLong(motion).putInt(tick)
                .putLong(sentMs).putLong(input)
                .putInt((int)Math.round(x * POS)).putInt((int)Math.round(y * POS)).putInt((int)Math.round(z * POS))
                .putShort((short)Math.round(vx * VEL)).putShort((short)Math.round(vy * VEL)).putShort((short)Math.round(vz * VEL))
                .putShort(angle(pitch)).putShort(angle(yaw)).putShort(angle(bank)).put((byte)(grounded ? 1 : 0)).array();
    }

    static RVP_DriveSnapshot decode(ByteBuffer data) {
        if (data.remaining() != BYTES || Byte.toUnsignedInt(data.get(data.limit() - 1)) > 1) return null;
        var result = new RVP_DriveSnapshot(data.getInt(), data.getLong(), data.getLong(), data.getInt(),
                data.getLong(), data.getLong(),
                data.getInt() / (double)POS, data.getInt() / (double)POS, data.getInt() / (double)POS,
                data.getShort() / (double)VEL, data.getShort() / (double)VEL, data.getShort() / (double)VEL,
                (float)(data.getShort() * DEG), (float)(data.getShort() * DEG), (float)(data.getShort() * DEG),
                data.get() == 1);
        return result.encodable() ? result : null;
    }
}
