package org.ywzj.rvp.drive;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import org.ywzj.vehicle.custom.sync.SyncDataEntry;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.network.message.ServerEntityDataUpdate;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** 单车单连接的下行试验，只筛同版武器站的两个瞄准轴。 */
final class AimFilter {
    // 零为原样放行组，角度单位为度。
    private final float degrees;
    // 分部件分轴记录上次写出的数值，换车时重建。
    private final Map<Integer, float[]> sent = new HashMap<>();

    AimFilter(AbstractVehicle car, float degrees) {
        this.degrees = degrees;
        // 只在主线程用实车装配查索引，排除车长机枪。
        for (var p : car.getPartUnits()) {
            if (p instanceof WeaponUnit && ("turret".equals(p.getId()) || "missile".equals(p.getId())))
                sent.put(p.getIndex(), new float[]{Float.NaN, Float.NaN});
        }
        if (sent.size() != 2) throw new IllegalStateException("LAV-25 aim parts");
    }

    static void sample(AbstractVehicle car, long ms) {
        // 从主炮塔读服务端采纳的目标与限速转动后的实际角。
        if (car.getOwnOperatorUnit(car.getDriver()) instanceof WeaponUnit w)
            System.out.println("AIM_SERVER " + ms + " " + car.m_19879_() + " " + w.getIndex()
                    + " " + w.getXAimRot() + " " + w.getYAimRot() + " " + w.getXRot() + " " + w.getYRot());
    }

    ClientboundCustomPayloadPacket apply(ClientboundCustomPayloadPacket packet, ServerEntityDataUpdate update) {
        var last = sent.get(update.partIndex());
        if (last == null) return packet;
        var keep = new ArrayList<SyncDataEntry<?>>();
        long now = System.currentTimeMillis();
        for (var field : update.entries()) {
            int axis = field.index() - 3;
            if ((axis == 0 || axis == 1) && field.value() instanceof Float value) {
                double delta = Math.abs(Math.IEEEremainder((double)value - last[axis], 360));
                boolean drop = delta < degrees;
                System.out.println("AIM_AXIS " + now + " " + update.entityId() + " " + update.partIndex()
                        + " " + field.index() + " " + field.version() + " " + value + " " + last[axis] + " " + drop);
                if (drop) continue;
                last[axis] = value;
            }
            keep.add(field);
        }
        if (keep.size() == update.entries().size()) return packet;
        if (keep.isEmpty()) return null;
        // 保留其余字段原有的版本号、序列化器和顺序。
        var copy = new FriendlyByteBuf(Unpooled.buffer());
        copy.writeByte(106);
        new ServerEntityDataUpdate(update.entityId(), update.partIndex(), keep).encode(copy);
        return new ClientboundCustomPayloadPacket(packet.m_132042_(), copy);
    }
}
