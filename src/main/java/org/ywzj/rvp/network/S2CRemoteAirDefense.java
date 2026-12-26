package org.ywzj.rvp.network;

import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;

/** 母子实体号、战斗列表及选中下标、余弹、剩余装填刻、指示与硬锁目标、快捷待发和操作回执。 */
public record S2CRemoteAirDefense(int childId, int parentId, List<Component> weapons, int selected,
                                  int ammo, int reload, int requested, int locked, boolean pending, long revision) {
    /** 结束遥控后清空客户端授权。 */
    public static final S2CRemoteAirDefense EMPTY = new S2CRemoteAirDefense(-1, -1, List.of(), -1,
            0, 0, Integer.MIN_VALUE, Integer.MIN_VALUE, false, 0);

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(childId);
        buf.writeVarInt(parentId);
        buf.writeCollection(weapons, FriendlyByteBuf::writeComponent);
        buf.writeVarInt(selected);
        buf.writeVarInt(ammo);
        buf.writeVarInt(reload);
        buf.writeVarInt(requested);
        buf.writeVarInt(locked);
        buf.writeBoolean(pending);
        buf.writeVarLong(revision);
    }

    public static S2CRemoteAirDefense decode(FriendlyByteBuf buf) {
        return new S2CRemoteAirDefense(buf.readVarInt(), buf.readVarInt(), buf.readList(FriendlyByteBuf::readComponent),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                buf.readBoolean(), buf.readVarLong());
    }
}
