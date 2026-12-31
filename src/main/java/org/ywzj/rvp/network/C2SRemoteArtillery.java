package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** 母车操作。仅调炮、开火带局部目标角。GPS 点用于核对授权，鼠标坐标不离开客户端。 */
public record C2SRemoteArtillery(int childId, int parentId, Action action, int selected,
                                 long revision, float yaw, float pitch, @Nullable Vec3 gps) {
    /** 打开、调整目标角、单发、换弹、关闭。 */
    public enum Action { OPEN, AIM, FIRE, SWITCH, CLOSE }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(childId);
        buf.writeVarInt(parentId);
        buf.writeEnum(action);
        buf.writeVarInt(selected);
        buf.writeVarLong(revision);
        if (action == Action.AIM || action == Action.FIRE) {
            buf.writeFloat(yaw).writeFloat(pitch);
            buf.writeNullable(gps, C2SRemoteArtillery::writePoint);
        }
    }

    public static C2SRemoteArtillery decode(FriendlyByteBuf buf) {
        int child = buf.readVarInt(), parent = buf.readVarInt();
        Action action = buf.readEnum(Action.class);
        int slot = buf.readVarInt();
        long revision = buf.readVarLong();
        boolean aim = action == Action.AIM || action == Action.FIRE;
        return new C2SRemoteArtillery(child, parent, action, slot, revision,
                aim ? buf.readFloat() : 0, aim ? buf.readFloat() : 0,
                aim ? buf.readNullable(C2SRemoteArtillery::readPoint) : null);
    }

    static void writePoint(FriendlyByteBuf buf, Vec3 point) {
        buf.writeDouble(point.x).writeDouble(point.y).writeDouble(point.z);
    }

    static Vec3 readPoint(FriendlyByteBuf buf) {
        return new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }
}
