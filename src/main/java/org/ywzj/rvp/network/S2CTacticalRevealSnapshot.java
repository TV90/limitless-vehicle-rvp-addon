package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import org.ywzj.rvp.client.state.RVP_ClientTacticalRevealState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public class S2CTacticalRevealSnapshot {

    public ResourceLocation dimension = new ResourceLocation("minecraft", "overworld");
    public List<Integer> fireRevealIds = List.of();
    /** 接收玩家在服务端已确认的友军玩家和载具。 */
    public List<Integer> friendlyEntityIds = List.of();
    /** 吊舱标记的实体（含 IFF 类型） */
    public List<MarkedEntry> markedEntries = List.of();

    /** 标记实体的 ID、IFF 类型和头顶世界坐标。 */
    public record MarkedEntry(int entityId, int iffType, Vec3 pos) {
        /** iff 常量 */
        public static final int IFF_FRIENDLY = 0;
        public static final int IFF_HOSTILE = 1;
        public static final int IFF_NEUTRAL = 2;
    }

    public static void encode(S2CTacticalRevealSnapshot msg, FriendlyByteBuf buf) {
        buf.writeResourceLocation(msg.dimension);
        buf.writeVarInt(msg.fireRevealIds.size());
        for (Integer entityId : msg.fireRevealIds) {
            buf.writeInt(entityId == null ? Integer.MIN_VALUE : entityId);
        }
        buf.writeVarInt(msg.markedEntries.size());
        for (MarkedEntry entry : msg.markedEntries) {
            buf.writeInt(entry.entityId());
            buf.writeByte(entry.iffType());
            buf.writeDouble(entry.pos().x);
            buf.writeDouble(entry.pos().y);
            buf.writeDouble(entry.pos().z);
        }
        buf.writeVarInt(msg.friendlyEntityIds.size());
        for (int id : msg.friendlyEntityIds) buf.writeVarInt(id);
    }

    public static S2CTacticalRevealSnapshot decode(FriendlyByteBuf buf) {
        S2CTacticalRevealSnapshot msg = new S2CTacticalRevealSnapshot();
        msg.dimension = buf.readResourceLocation();
        int fireSize = buf.readVarInt();
        List<Integer> fireIds = new ArrayList<>(fireSize);
        for (int i = 0; i < fireSize; i++) {
            fireIds.add(buf.readInt());
        }
        int markedSize = buf.readVarInt();
        List<MarkedEntry> entries = new ArrayList<>(markedSize);
        for (int i = 0; i < markedSize; i++) {
            int entityId = buf.readInt();
            int iffType = buf.readByte();
            entries.add(new MarkedEntry(entityId, iffType,
                    new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble())));
        }
        msg.fireRevealIds = fireIds;
        msg.markedEntries = entries;
        int friendlyCount = buf.readVarInt();
        if (friendlyCount < 0 || friendlyCount > buf.readableBytes()) {
            throw new io.netty.handler.codec.DecoderException("Invalid tactical friendly entity count");
        }
        List<Integer> friendlyIds = new ArrayList<>(friendlyCount);
        for (int i = 0; i < friendlyCount; i++) friendlyIds.add(buf.readVarInt());
        msg.friendlyEntityIds = friendlyIds;
        return msg;
    }

    public static void handle(S2CTacticalRevealSnapshot msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.setPacketHandled(true);
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                RVP_ClientTacticalRevealState.applySnapshot(msg)));
    }
}
