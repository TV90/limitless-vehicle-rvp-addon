package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.function.Supplier;

/**
 * 客户端通过本体雷达开关键联动请求设置整车 APS 总开关。
 *
 * <p>{@code on} 是客户端期望的整车 APS 状态；服务端校验玩家为该车乘员后写入车辆级单一状态，
 * 使全部 APS 探测器同时开或关（不提供探测器级错峰开关）。</p>
 */
public class C2SApsPowerToggle {

    /** 目标载具实体 ID。 */
    private final int vehicleId;
    /** 期望的 APS 总开关状态（true=开启）。 */
    private final boolean on;

    public C2SApsPowerToggle(int vehicleId, boolean on) {
        this.vehicleId = vehicleId;
        this.on = on;
    }

    public static void encode(C2SApsPowerToggle msg, FriendlyByteBuf buf) {
        buf.writeInt(msg.vehicleId);
        buf.writeBoolean(msg.on);
    }

    public static C2SApsPowerToggle decode(FriendlyByteBuf buf) {
        return new C2SApsPowerToggle(buf.readInt(), buf.readBoolean());
    }

    public static void handle(C2SApsPowerToggle msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.setPacketHandled(true);
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || !(player.level().getEntity(msg.vehicleId) instanceof AbstractVehicle vehicle)) {
                return;
            }
            // 仅允许车上乘员切换所乘载具的 APS，防止远距离逐车发包开关他人 APS。
            if (player.getVehicle() != vehicle) {
                return;
            }
            // 调用 APS 运行时入口：无 APS 配置的载具直接忽略，设置成功后服务端广播整车状态。
            org.ywzj.rvp.vehicle.RVP_ApsRuntimeManager.setEnabled(vehicle, msg.on);
        });
    }
}
