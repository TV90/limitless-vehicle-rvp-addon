package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;

/** 只上报母子编号、操作、公开槽位下标、目标实体号和单调版本，不接受客户端炮口或锁定结论。 */
public record C2SRemoteAirDefense(int childId, int parentId, Action action, int selected, int target, long revision) {
    /** 指示、解锁、切换、发射、快捷射击、仅取消待发。 */
    public enum Action { LOCK, CLEAR, SWITCH, FIRE, QUICK_FIRE, CANCEL }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(childId);
        buf.writeVarInt(parentId);
        buf.writeEnum(action);
        buf.writeVarInt(selected);
        buf.writeVarInt(target);
        buf.writeVarLong(revision);
    }

    public static C2SRemoteAirDefense decode(FriendlyByteBuf buf) {
        return new C2SRemoteAirDefense(buf.readVarInt(), buf.readVarInt(), buf.readEnum(Action.class),
                buf.readVarInt(), buf.readVarInt(), buf.readVarLong());
    }
}
