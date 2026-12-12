package org.ywzj.rvp.network;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * 各战术包共用的观察者身份版本，离局也会递增。
 * @param matchId 活动对局，局外为 null
 * @param version 连接内单调递增的身份版本
 */
public record RVP_IffScope(@Nullable UUID matchId, long version) {
    /** 独立存档首次同步前的空状态。 */
    public static final RVP_IffScope DEFAULT = new RVP_IffScope(null, 0);

    public boolean managed() {
        return matchId != null;
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeBoolean(matchId != null);
        if (matchId != null) buf.writeUUID(matchId);
        buf.writeVarLong(version);
    }

    public static RVP_IffScope read(FriendlyByteBuf buf) {
        UUID id = buf.readBoolean() ? buf.readUUID() : null;
        long version = buf.readVarLong();
        if (version < 0) throw new DecoderException("Invalid observer version");
        return new RVP_IffScope(id, version);
    }

    /** 先验证剩余字节再分配，防止无效计数引发巨量分配。 */
    static int count(FriendlyByteBuf buf, int minBytes) {
        int size = buf.readVarInt();
        if (size < 0 || size > buf.readableBytes() / minBytes) throw new DecoderException("Invalid tactical entry count");
        return size;
    }
}
