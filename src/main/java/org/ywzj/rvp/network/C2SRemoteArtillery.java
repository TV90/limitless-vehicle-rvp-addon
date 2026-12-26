package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;

/** 子机与母车实体号限定本次操作；槽位从零开始，目标为地图世界坐标，版本用于丢弃过期操作。 */
public record C2SRemoteArtillery(int childId, int parentId, Action action, int selected,
                                 Vec3 target, boolean high, long revision) {
    /** 打开地图、悬停或调弹道、手动请求发射、选择武器、关闭地图。 */
    public enum Action { OPEN, AIM, FIRE, SWITCH, CLOSE }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(childId);
        buf.writeVarInt(parentId);
        buf.writeEnum(action);
        buf.writeVarInt(selected);
        buf.writeNullable(target, C2SRemoteArtillery::writePoint);
        buf.writeBoolean(high);
        buf.writeVarLong(revision);
    }

    public static C2SRemoteArtillery decode(FriendlyByteBuf buf) {
        return new C2SRemoteArtillery(buf.readVarInt(), buf.readVarInt(), buf.readEnum(Action.class),
                buf.readVarInt(), buf.readNullable(C2SRemoteArtillery::readPoint), buf.readBoolean(), buf.readVarLong());
    }

    // 地图和落点共用世界坐标精度。
    static void writePoint(FriendlyByteBuf buf, Vec3 point) {
        buf.writeDouble(point.x).writeDouble(point.y).writeDouble(point.z);
    }

    static Vec3 readPoint(FriendlyByteBuf buf) {
        return new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }
}
