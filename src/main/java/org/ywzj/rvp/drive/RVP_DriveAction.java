package org.ywzj.rvp.drive;

import org.ywzj.vehicle.network.message.ClientVehicleAction;

import java.nio.ByteBuffer;

/** 单次驾驶动作与连续输入分开编号。同一授权内，TCP 补交必须保留原编号和时间。 */
public record RVP_DriveAction(long driving, long number, long sentMs, Type type) {
    /** 只允许驾驶操作，换座、离车、武器及部件交互不进入此路径。 */
    public enum Type { ENGINE, GEAR_UP, GEAR_DOWN, LANDING, AIRBRAKE, HOVER }
    /** 代次、编号、采样时间和操作码。 */
    public static final int BYTES = 25;

    public byte[] encode() {
        return ByteBuffer.allocate(BYTES).putLong(driving).putLong(number).putLong(sentMs).put((byte)type.ordinal()).array();
    }

    public static RVP_DriveAction decode(ByteBuffer in) {
        if (in.remaining() != BYTES) throw new IllegalArgumentException("drive action length");
        long driving = in.getLong(), number = in.getLong(), sent = in.getLong();
        int opcode = Byte.toUnsignedInt(in.get());
        if (driving <= 0 || number <= 0 || sent <= 0 || opcode >= Type.values().length)
            throw new IllegalArgumentException("drive action");
        return new RVP_DriveAction(driving, number, sent, Type.values()[opcode]);
    }

    /** 服务端以当前驾驶授权选择实体，沿用本体动作校验和 RVP 手动覆盖逻辑。 */
    ClientVehicleAction message(int entity) {
        var packet = new ClientVehicleAction();
        packet.vehicleEntityId = entity;
        switch (type) {
            case ENGINE -> packet.toggleEngine = true;
            case GEAR_UP -> packet.gearShift = 1;
            case GEAR_DOWN -> packet.gearShift = -1;
            case LANDING -> packet.toggleLandingGear = true;
            case AIRBRAKE -> packet.toggleAirbrake = true;
            case HOVER -> packet.toggleControlAssist = true;
        }
        return packet;
    }
}
