package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 烟花饰品战果事件：服务端只广播载具实体 ID 与饰品单元键，
 * 客户端按该饰品当前显示模型骨位生成一枚竖直向上的原版小烟花（纯视觉、无伤害）。
 *
 * @param vehicleId        触发战果的载具实体 ID（客户端本地实体的 ID）
 * @param decorationUnitId 载具上烟花饰品的装饰单元键（对应 {@code vehicle.getDecorationUnits()}）
 */
public record S2COrnamentFirework(int vehicleId, String decorationUnitId) {

    public S2COrnamentFirework {
        Objects.requireNonNull(decorationUnitId, "decorationUnitId");
    }

    /** 编码载具 ID 与饰品单元键。 */
    public static void encode(S2COrnamentFirework message, FriendlyByteBuf buffer) {
        buffer.writeInt(message.vehicleId());
        buffer.writeUtf(message.decorationUnitId());
    }

    /** 解码载具 ID 与饰品单元键。 */
    public static S2COrnamentFirework decode(FriendlyByteBuf buffer) {
        return new S2COrnamentFirework(buffer.readInt(), buffer.readUtf());
    }

    /** 主线程转交双端安全桥，公共网络类不引用客户端烟花实现。 */
    public static void handle(S2COrnamentFirework message, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        // 调用 RVP 安全桥，在客户端主线程按饰品当前位置生成原版烟花视觉。
        context.enqueueWork(() -> org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.acceptOrnamentFirework(message));
        context.setPacketHandled(true);
    }
}
