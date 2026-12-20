package org.ywzj.rvp.network;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import org.ywzj.vehicle.api.custom.sync.SyncDataSerializers;
import org.ywzj.vehicle.custom.sync.SyncDataEntry;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** 同一载具同一物理刻的可靠悬挂更新。实体编号与 UUID 一起校验，不能跨车复用。 */
public record S2CSuspensionFrame(int entity, UUID vehicle, List<Wheel> wheels) {
    /** 超过此数量的车辆继续用本体逐轮同步。 */
    public static final int MAX_WHEELS = 64;

    /** 本体部件索引、行程及可选接地边沿。两字段各自持有原版版本号。 */
    public record Wheel(int part, SyncDataEntry<?> travel, SyncDataEntry<?> contact) {
        public List<SyncDataEntry<?>> fields() {
            return contact == null ? List.of(travel) : List.of(travel, contact);
        }
    }

    public static void encode(S2CSuspensionFrame frame, FriendlyByteBuf out) {
        out.writeVarInt(frame.entity).writeUUID(frame.vehicle).writeVarInt(frame.wheels.size());
        for (var w : frame.wheels) {
            out.writeVarInt(w.part).writeVarInt(w.travel.version()).writeFloat((float) w.travel.value());
            out.writeByte(w.contact == null ? 0 : (boolean) w.contact.value() ? 2 : 1);
            if (w.contact != null) out.writeVarInt(w.contact.version());
        }
    }

    public static S2CSuspensionFrame decode(FriendlyByteBuf in) {
        int entity = in.readVarInt();
        var vehicle = in.readUUID();
        int count = in.readVarInt();
        if (entity < 0 || count < 2 || count > MAX_WHEELS) throw new DecoderException("Invalid wheel batch");
        var wheels = new ArrayList<Wheel>(count);
        var seen = new HashSet<Integer>();
        for (int i = 0; i < count; i++) {
            int part = in.readVarInt(), version = in.readVarInt();
            float travel = in.readFloat();
            int state = in.readUnsignedByte();
            if (part < 0 || !seen.add(part) || version < 0 || !Float.isFinite(travel) || state > 2)
                throw new DecoderException("Invalid wheel state");
            int contact = state == 0 ? 0 : in.readVarInt();
            if (contact < 0) throw new DecoderException("Invalid contact version");
            // 恢复本体 0.6.3 的原字段，客户端仍走原有版本比较与插值。
            wheels.add(new Wheel(part, new SyncDataEntry<>(3, SyncDataSerializers.FLOAT, travel, version),
                state == 0 ? null : new SyncDataEntry<>(4, SyncDataSerializers.BOOLEAN, state == 2, contact)));
        }
        if (in.isReadable()) throw new DecoderException("Trailing wheel data");
        return new S2CSuspensionFrame(entity, vehicle, wheels);
    }
}
