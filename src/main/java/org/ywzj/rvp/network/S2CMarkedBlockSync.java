package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import org.ywzj.rvp.client.state.RVP_ClientMarkedBlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * S2C 方块标记同步包。同步当前维度内所有有效方块标记的坐标和标记者。
 */
public class S2CMarkedBlockSync {

    /** 由接收者的当前对局和授权决定，禁止沿用上一身份的数据。 */
    public RVP_IffScope scope = RVP_IffScope.DEFAULT;
    public ResourceLocation dimension = new ResourceLocation("minecraft", "overworld");
    public List<MarkedBlockEntry> blocks = List.of();

    public record MarkedBlockEntry(float x, float y, float z, String markerName) {}

    public static void encode(S2CMarkedBlockSync msg, FriendlyByteBuf buf) {
        buf.writeResourceLocation(msg.dimension);
        // 在条目前写入共享身份版本。
        msg.scope.write(buf);
        buf.writeVarInt(msg.blocks.size());
        for (MarkedBlockEntry entry : msg.blocks) {
            buf.writeFloat(entry.x);
            buf.writeFloat(entry.y);
            buf.writeFloat(entry.z);
            buf.writeUtf(entry.markerName);
        }
    }

    public static S2CMarkedBlockSync decode(FriendlyByteBuf buf) {
        S2CMarkedBlockSync msg = new S2CMarkedBlockSync();
        msg.dimension = buf.readResourceLocation();
        // 先读取版本，客户端按观察者拒绝过期批次。
        msg.scope = RVP_IffScope.read(buf);
        int size = RVP_IffScope.count(buf, 13);
        List<MarkedBlockEntry> blocks = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            blocks.add(new MarkedBlockEntry(
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readUtf(64)));
        }
        msg.blocks = blocks;
        return msg;
    }

    public static void handle(S2CMarkedBlockSync msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.setPacketHandled(true);
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                RVP_ClientMarkedBlockState.applySnapshot(msg)));
    }
}
