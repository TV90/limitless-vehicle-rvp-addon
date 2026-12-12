package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import org.ywzj.rvp.supply.api.RVP_VehicleSupplyApi.Reason;

import java.util.function.Supplier;

/**
 * 车内玩家的 APS 显示快照。
 * @param vehicleEntityId 当前世界的车辆实体 ID
 * @param ammoCurrent 整车余量
 * @param ammoMax 整车上限，零表示隐藏
 * @param reloadOneTick 单发所需的有效刻数
 * @param reloadProgressTick 本发已累计的有效刻数
 * @param reason 服务端确认的公开暂停原因
 */
public record S2CApsHudSync(int vehicleEntityId, int ammoCurrent, int ammoMax,
                            int reloadOneTick, int reloadProgressTick, Reason reason) {
    public static void encode(S2CApsHudSync msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.vehicleEntityId);
        buf.writeVarInt(msg.ammoCurrent);
        buf.writeVarInt(msg.ammoMax);
        buf.writeVarInt(msg.reloadOneTick);
        buf.writeVarInt(msg.reloadProgressTick);
        buf.writeEnum(msg.reason);
    }

    public static S2CApsHudSync decode(FriendlyByteBuf buf) {
        // 在网络入口保留显示值的下限约束。
        return new S2CApsHudSync(buf.readVarInt(), Math.max(0, buf.readVarInt()), Math.max(0, buf.readVarInt()),
                Math.max(1, buf.readVarInt()), Math.max(0, buf.readVarInt()), buf.readEnum(Reason.class));
    }

    public static void handle(S2CApsHudSync msg, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().setPacketHandled(true);
        // 已注册为主线程消费，通过物理端桥更新显示，专用服务端不加载客户端类。
        org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.acceptApsHud(msg);
    }
}
