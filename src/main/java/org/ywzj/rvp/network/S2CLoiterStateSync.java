package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import org.ywzj.rvp.client.state.RVP_ClientLoiterState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 服务端按观察者权限同步战术地图盘旋圆，空列表撤销之前的坐标。
 */
public class S2CLoiterStateSync {

    /** 当前观察者的世界。 */
    public ResourceLocation dimension;
    /** 观察者身份版本。 */
    public RVP_IffScope scope = RVP_IffScope.DEFAULT;
    /** 服务端授权的盘旋圆。 */
    public List<LoiterCircle> circles = List.of();

    /**
     * @param dimension 盘旋载具所在维度
     * @param centerX 圆心 X（格）
     * @param centerZ 圆心 Z（格）
     * @param radius 半径（格）
     * @param active 是否启用
     * @param vehicleEntityId 当前世界中的载具实体编号
     */
    public record LoiterCircle(ResourceLocation dimension, double centerX, double centerZ,
                               double radius, boolean active, int vehicleEntityId) {}

    public static void encode(S2CLoiterStateSync msg, FriendlyByteBuf buf) {
        buf.writeResourceLocation(msg.dimension);
        // 和其他战术包共享连接内的身份版本。
        msg.scope.write(buf);
        buf.writeVarInt(msg.circles.size());
        for (LoiterCircle c : msg.circles) {
            buf.writeResourceLocation(c.dimension());
            buf.writeDouble(c.centerX());
            buf.writeDouble(c.centerZ());
            buf.writeDouble(c.radius());
            buf.writeBoolean(c.active());
            buf.writeInt(c.vehicleEntityId());
        }
    }

    public static S2CLoiterStateSync decode(FriendlyByteBuf buf) {
        S2CLoiterStateSync msg = new S2CLoiterStateSync();
        msg.dimension = buf.readResourceLocation();
        // 先校验身份版本和每条记录的最小长度，再分配列表。
        msg.scope = RVP_IffScope.read(buf);
        int size = RVP_IffScope.count(buf, 30);
        List<LoiterCircle> list = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ResourceLocation dim = buf.readResourceLocation();
            double cx = buf.readDouble();
            double cz = buf.readDouble();
            double r = buf.readDouble();
            boolean active = buf.readBoolean();
            int vehicleId = buf.readInt();
            list.add(new LoiterCircle(dim, cx, cz, r, active, vehicleId));
        }
        msg.circles = list;
        return msg;
    }

    public static void handle(S2CLoiterStateSync msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.setPacketHandled(true);
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                RVP_ClientLoiterState.applySnapshot(msg)));
    }
}
