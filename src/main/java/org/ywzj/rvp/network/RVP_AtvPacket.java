package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.guidance.RVP_AtvBindings;
import org.ywzj.rvp.guidance.RVP_AtvBindings.Key;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.List;
import java.util.UUID;

/** 只在切换和编辑时同步有序的游戏图鉴条目，容量由服务端确定。 */
public final class RVP_AtvPacket {
    private RVP_AtvPacket() {}
    public record Request(UUID vehicle, int sequence, boolean edit, List<Key> keys) {}
    public record Reply(UUID vehicle, int sequence, int limit, List<Key> keys) {}

    private static void write(FriendlyByteBuf out, List<Key> keys) {
        out.writeVarInt(keys.size());
        for (Key key : keys) {
            out.writeBoolean(key.vehicle());
            out.writeResourceLocation(key.id());
        }
    }

    private static List<Key> read(FriendlyByteBuf in) {
        int count = in.readVarInt();
        if (count < 0 || count > RVP_AtvBindings.MAX)
            throw new io.netty.handler.codec.DecoderException("Invalid ATV list size");
        var keys = new java.util.ArrayList<Key>(count);
        for (int i = 0; i < count; i++) keys.add(new Key(in.readBoolean(), in.readResourceLocation()));
        return List.copyOf(keys);
    }

    public static int register(int id, java.util.function.Consumer<Reply> receiver) {
        var channel = RVP_Network.CHANNEL;
        channel.messageBuilder(Request.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder((m,b) -> {
                    b.writeUUID(m.vehicle).writeInt(m.sequence).writeBoolean(m.edit);
                    write(b, m.keys);
                }).decoder(b -> new Request(b.readUUID(), b.readInt(), b.readBoolean(), read(b)))
                .consumerMainThread((m,c) -> {
                    var player = c.get().getSender();
                    if (player == null || !(player.getVehicle() instanceof AbstractVehicle vehicle)
                            || !vehicle.getUUID().equals(m.vehicle)
                            || !(vehicle.getOwnOperatorUnit(player) instanceof WeaponUnit unit)) return;
                    var weapon = RVP_WeaponResolveHelper.currentPrimaryRvp(unit);
                    if (weapon == null || weapon.getData().getGuidanceData().getGuidanceType() != RVP_EnumGuidanceType.ATV) return;
                    var type = vehicle.getVehicleId();
                    int limit = RVP_AtvBindings.limit(type);
                    if (m.edit && m.keys.size() <= limit && m.keys.stream().allMatch(Key::available))
                        RVP_AtvBindings.write(player, type, m.keys);
                    channel.send(PacketDistributor.PLAYER.with(() -> player),
                            new Reply(m.vehicle, m.sequence, limit, RVP_AtvBindings.read(player, type)));
                }).add();
        channel.messageBuilder(Reply.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m,b) -> {
                    b.writeUUID(m.vehicle).writeInt(m.sequence).writeByte(m.limit);
                    write(b, m.keys);
                }).decoder(b -> new Reply(b.readUUID(), b.readInt(), b.readUnsignedByte(), read(b)))
                .consumerMainThread((m,c) -> receiver.accept(m)).add();
        return id;
    }
}
