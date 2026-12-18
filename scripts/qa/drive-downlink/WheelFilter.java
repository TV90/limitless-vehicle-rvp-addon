package org.ywzj.rvp.drive;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import org.ywzj.vehicle.custom.sync.SyncDataEntry;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.network.message.ServerEntityDataUpdate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 单个隔离驾驶员的出站过滤。只读本体的消息，不动部件、物理或其他接收者。 */
final class WheelFilter {
    // 当前驾驶实体和实测阈值，换车建立独立基准。
    final int entity;
    private final float epsilon;
    // 瞄准对照复用同一次自车部件解码，悬挂分支保持不变。
    AimFilter aim;
    // 主线程按真实悬挂索引建表，发布后只有连接的出站线程访问。
    private final Map<Integer, State> wheels = new HashMap<>();

    private static final class State {
        // 上次实际放行值。首次必发，累计漂移以此为基准。
        float sent = Float.NaN;
        // 保留被略去的最新版本，单发接地状态时一起校正。
        SyncDataEntry<?> pending;
    }

    WheelFilter(AbstractVehicle car, float epsilon) {
        this.entity = car.m_19879_();
        this.epsilon = epsilon;
        // 只选择悬挂。武器瞄准角也使用字段 3、4。
        for (var wheel : car.getSuspensionUnits()) wheels.put(wheel.getIndex(), new State());
    }

    ClientboundCustomPayloadPacket apply(ClientboundCustomPayloadPacket packet) {
        if (!packet.m_132042_().toString().equals("ywzj_vehicle:ywzj_vehicle_channel")) return packet;
        var buf = packet.getInternalData();
        try {
            if (!buf.isReadable() || buf.readUnsignedByte() != 106 || buf.getInt(buf.readerIndex()) != entity) return packet;
            // 使用同版部件解码器，保留原始字段版本。
            var update = ServerEntityDataUpdate.decode(buf);
            int part = update.partIndex();
            var state = wheels.get(part);
            if (state == null && aim != null) return aim.apply(packet, update);
            if (state == null) return packet;
            SyncDataEntry<?> travel = null, contact = null;
            for (var field : update.entries()) {
                if (field.index() == 3) travel = field;
                if (field.index() == 4) contact = field;
            }
            if (contact != null && travel == null && state.pending != null) {
                travel = state.pending;
                // 接地边沿不能等待下一次行程更新，同一个包补上最新被抑制的行程。
                var copy = new FriendlyByteBuf(Unpooled.buffer());
                copy.writeByte(106);
                new ServerEntityDataUpdate(entity, part, List.of(travel, contact)).encode(copy);
                packet = new ClientboundCustomPayloadPacket(packet.m_132042_(), copy);
            }
            if (contact != null) System.out.println("WHEEL_EDGE " + System.currentTimeMillis() + " " + entity
                    + " " + part + " " + contact.version() + " " + contact.value());
            if (travel != null) {
                float value = (float)travel.value();
                float delta = Math.abs(value - state.sent);
                if (update.entries().size() == 1 && contact == null && delta < epsilon) {
                    state.pending = travel;
                    System.out.println("WHEEL_DROP " + System.currentTimeMillis() + " " + entity + " " + part + " " + delta);
                    return null;
                }
                state.sent = value;
                state.pending = null;
            }
            return packet;
        } finally {
            buf.release();
        }
    }
}
