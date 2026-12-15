package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import org.ywzj.rvp.ecm.RVP_UavJamManager;

import java.util.function.Supplier;

/**
 * 服务端 → 客户端：部署式车载无人机被主动 ECM 干扰的状态同步。
 *
 * <p>只携带目标实体 ID 和剩余 Tick；客户端按自己的客户端 Tick 本地递减，不跨世界比较
 * gameTime，避免不同世界刻导致雪花滤镜/干扰状态一直持续。</p>
 *
 * @param entityId       被干扰的无人机实体 ID
 * @param remainingTicks 剩余干扰 Tick；0 表示立即结束
 */
public record S2CUavJamSync(int entityId, int remainingTicks) {

    public static void encode(S2CUavJamSync msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.entityId);
        buf.writeVarInt(Math.max(0, msg.remainingTicks));
    }

    public static S2CUavJamSync decode(FriendlyByteBuf buf) {
        return new S2CUavJamSync(buf.readVarInt(), Math.max(0, buf.readVarInt()));
    }

    public static void handle(S2CUavJamSync msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.setPacketHandled(true);
        ctx.enqueueWork(() -> RVP_UavJamManager.applyClientSync(msg.entityId, msg.remainingTicks));
    }
}
