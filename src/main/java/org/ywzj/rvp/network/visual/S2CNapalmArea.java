package org.ywzj.rvp.network.visual;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;
import org.ywzj.rvp.weapon.data.RVP_NapalmData;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 一次性同步火场地表及起止时间，供客户端本地生成火星。 */
public record S2CNapalmArea(ResourceLocation dimension, UUID id, Vec3 center, float radius,
                            long start, long end, List<Surface> surfaces, boolean groundOnly) {
    public S2CNapalmArea(ResourceLocation dimension, UUID id, Vec3 center, float radius,
                         long start, long end, List<Surface> surfaces) {
        this(dimension, id, center, radius, start, end, surfaces, false);
    }
    /** 地面火场快照的双端显示距离，单位格。 */
    public static final int VIEW_DISTANCE = 1024;
    /** 半径上限内，整个采样正方形的最大列数。 */
    private static final int MAX_CELLS = (2 * RVP_NapalmData.MAX_RADIUS + 1) * (2 * RVP_NapalmData.MAX_RADIUS + 1);
    /** 公共侧缺省接收器。仅客户端注册绘制逻辑。 */
    private static Consumer<S2CNapalmArea> receiver = message -> {};

    /** 地面单元的整数列坐标及实际碰撞面高度，支持半砖。 */
    public record Surface(int x, int z, double y) {}

    public static void install(Consumer<S2CNapalmArea> clientReceiver) {
        receiver = clientReceiver;
    }

    public static void encode(S2CNapalmArea packet, FriendlyByteBuf buf) {
        buf.writeResourceLocation(packet.dimension);
        buf.writeUUID(packet.id);
        buf.writeDouble(packet.center.x);
        buf.writeDouble(packet.center.y);
        buf.writeDouble(packet.center.z);
        buf.writeFloat(packet.radius);
        buf.writeLong(packet.start);
        buf.writeLong(packet.end);
        buf.writeVarInt(packet.surfaces.size());
        int x0 = net.minecraft.util.Mth.floor(packet.center.x);
        int z0 = net.minecraft.util.Mth.floor(packet.center.z);
        for (Surface cell : packet.surfaces) {
            buf.writeByte(cell.x - x0);
            buf.writeByte(cell.z - z0);
            buf.writeFloat((float) (cell.y - packet.center.y));
        }
        // 普通燃烧弹沿用原格式。核爆分片只画地表，分片中心并非真实爆心。
        if (packet.groundOnly) buf.writeBoolean(true);
    }

    public static S2CNapalmArea decode(FriendlyByteBuf buf) {
        ResourceLocation dimension = buf.readResourceLocation();
        UUID id = buf.readUUID();
        Vec3 pos = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
        float radius = buf.readFloat();
        long start = buf.readLong();
        long end = buf.readLong();
        int count = buf.readVarInt();
        if (!Double.isFinite(pos.x) || !Double.isFinite(pos.y) || !Double.isFinite(pos.z)
                || !Float.isFinite(radius) || radius <= 0 || radius > RVP_NapalmData.MAX_RADIUS
                || start < 0 || end <= start || end - start > RVP_NapalmData.MAX_AREA_DURATION
                || count < 0 || count > MAX_CELLS || buf.readableBytes() < count * 6) {
            throw new DecoderException("Invalid RVP napalm area");
        }
        int x0 = net.minecraft.util.Mth.floor(pos.x);
        int z0 = net.minecraft.util.Mth.floor(pos.z);
        List<Surface> surfaces = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int dx = buf.readByte();
            int dz = buf.readByte();
            float dy = buf.readFloat();
            if (Math.abs(dx) > RVP_NapalmData.MAX_RADIUS || Math.abs(dz) > RVP_NapalmData.MAX_RADIUS
                    || !Float.isFinite(dy) || Math.abs(dy) > RVP_NapalmData.MAX_RADIUS) {
                throw new DecoderException("Invalid RVP napalm surface");
            }
            surfaces.add(new Surface(x0 + dx, z0 + dz, pos.y + dy));
        }
        boolean groundOnly = buf.isReadable() && buf.readBoolean();
        return new S2CNapalmArea(dimension, id, pos, radius, start, end, List.copyOf(surfaces), groundOnly);
    }

    public static void handle(S2CNapalmArea packet, Supplier<NetworkEvent.Context> context) {
        receiver.accept(packet);
        context.get().setPacketHandled(true);
    }
}
