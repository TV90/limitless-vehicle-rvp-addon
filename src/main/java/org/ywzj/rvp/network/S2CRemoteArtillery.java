package org.ywzj.rvp.network;

import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/** 母车地图快照。负母车编号撤销资格；武器名按槽位排列，装填按刻，目标和落点可空，仰角无解为 NaN。 */
public record S2CRemoteArtillery(int childId, int parentId, Vec3 position, List<Component> weapons,
                                 int selected, int ammo, int reload, Vec3 target, Vec3 impact,
                                 double elevation, boolean exact, boolean pending, boolean high, long revision) {
    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(childId);
        buf.writeVarInt(parentId);
        // 复用请求包的世界坐标格式。
        C2SRemoteArtillery.writePoint(buf, position);
        buf.writeCollection(weapons, FriendlyByteBuf::writeComponent);
        buf.writeVarInt(selected);
        buf.writeVarInt(ammo);
        buf.writeVarInt(reload);
        buf.writeNullable(target, C2SRemoteArtillery::writePoint);
        buf.writeNullable(impact, C2SRemoteArtillery::writePoint);
        buf.writeDouble(elevation);
        buf.writeBoolean(exact).writeBoolean(pending).writeBoolean(high);
        buf.writeVarLong(revision);
    }

    public static S2CRemoteArtillery decode(FriendlyByteBuf buf) {
        // 按武器列表顺序恢复母车槽位，坐标与请求共用解码。
        return new S2CRemoteArtillery(buf.readVarInt(), buf.readVarInt(), C2SRemoteArtillery.readPoint(buf),
                buf.readList(FriendlyByteBuf::readComponent), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                buf.readNullable(C2SRemoteArtillery::readPoint), buf.readNullable(C2SRemoteArtillery::readPoint),
                buf.readDouble(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readVarLong());
    }
}
