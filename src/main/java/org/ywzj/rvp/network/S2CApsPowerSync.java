package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 服务端 → 客户端：整车 APS 总开关状态同步。
 *
 * <p>客户端反辐射导引头 HUD 需要知道目标载具 APS 是否开启，才能按“开启才可被锁定、
 * 关闭不显示 APS 辐射源”的规则扫描；服务端在切换、玩家开始追踪载具时推送本包。</p>
 *
 * @param vehicleId 载具实体 ID
 * @param on        整车 APS 总开关（全部探测器统一）
 */
public record S2CApsPowerSync(int vehicleId, boolean on) {

    public static void encode(S2CApsPowerSync msg, FriendlyByteBuf buf) {
        buf.writeInt(msg.vehicleId());
        buf.writeBoolean(msg.on());
    }

    public static S2CApsPowerSync decode(FriendlyByteBuf buf) {
        return new S2CApsPowerSync(buf.readInt(), buf.readBoolean());
    }

    public static void handle(S2CApsPowerSync msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.setPacketHandled(true);
        // 只在物理客户端加载镜像状态，专用服务端不接触客户端类。
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                org.ywzj.rvp.client.state.RVP_ClientApsPowerState.apply(msg)));
    }
}
