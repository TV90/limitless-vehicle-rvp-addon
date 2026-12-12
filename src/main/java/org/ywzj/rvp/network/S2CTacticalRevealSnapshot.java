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

    /** 由接收者的当前对局和授权决定，禁止沿用上一身份的数据。 */
    public RVP_IffScope scope = RVP_IffScope.DEFAULT;
    public ResourceLocation dimension = new ResourceLocation("minecraft", "overworld");
    public List<Integer> fireRevealIds = List.of();
    /** 接收玩家在服务端已确认的友军玩家和载具。 */
    public List<Integer> friendlyEntityIds = List.of();
    /** 当前观察者已有追踪或情报权限的确认敌方，无坐标。 */
    public List<Integer> hostileEntityIds = List.of();
    /** 当前观察者拥有的已追踪对象，无坐标。 */
    public List<Integer> ownEntityIds = List.of();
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
        // 在条目前写入共享身份版本。
        msg.scope.write(buf);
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
        for (var ids : List.of(msg.friendlyEntityIds, msg.hostileEntityIds, msg.ownEntityIds)) {
            buf.writeVarInt(ids.size());
            for (int id : ids) buf.writeVarInt(id);
        }
    }

    public static S2CTacticalRevealSnapshot decode(FriendlyByteBuf buf) {
        S2CTacticalRevealSnapshot msg = new S2CTacticalRevealSnapshot();
        msg.dimension = buf.readResourceLocation();
        // 先读取版本，客户端按观察者拒绝过期批次。
        msg.scope = RVP_IffScope.read(buf);
        int fireSize = RVP_IffScope.count(buf, 4);
        List<Integer> fireIds = new ArrayList<>(fireSize);
        for (int i = 0; i < fireSize; i++) {
            fireIds.add(buf.readInt());
        }
        int markedSize = RVP_IffScope.count(buf, 29);
        List<MarkedEntry> entries = new ArrayList<>(markedSize);
        for (int i = 0; i < markedSize; i++) {
            int entityId = buf.readInt();
            int iffType = buf.readByte();
            entries.add(new MarkedEntry(entityId, iffType,
                    new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble())));
        }
        msg.fireRevealIds = fireIds;
        msg.markedEntries = entries;
        // 三组关系分别编码，未出现的编号视为未知。
        msg.friendlyEntityIds = readIds(buf);
        msg.hostileEntityIds = readIds(buf);
        msg.ownEntityIds = readIds(buf);
        return msg;
    }

    private static List<Integer> readIds(FriendlyByteBuf buf) {
        // 每个编号最少占一个字节。
        int count = RVP_IffScope.count(buf, 1);
        List<Integer> ids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) ids.add(buf.readVarInt());
        return ids;
    }

    public static void handle(S2CTacticalRevealSnapshot msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.setPacketHandled(true);
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                RVP_ClientTacticalRevealState.applySnapshot(msg)));
    }
}
