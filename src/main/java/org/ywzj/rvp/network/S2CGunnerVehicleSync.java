package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.client.state.RVP_ClientGunnerVehicleState;
import org.ywzj.rvp.entity.gunner.ai.profile.RVP_EnumGunnerFaction;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 服务端 → 客户端：Gunner 驾驶的载具阵营与航向同步。
 *
 * <p>替代被删 {@code AbstractVehicleGunnerDataMixin}（原注入本体 {@code writeData/readData} 同步
 * 远程实体的 faction / yRot / xRot）。非 mixin 方案：RVP 自建低频广播，客户端侧表按 entityId 存储。</p>
 */
public class S2CGunnerVehicleSync {
    /** 观察方的身份版本，切局后不能沿用旧车姿态。 */
    public RVP_IffScope scope = RVP_IffScope.DEFAULT;
    /** 车辆所在维度。 */
    public ResourceLocation dimension = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    /** 本次需要更新的车辆。 */
    public List<Entry> entries = List.of();

    public S2CGunnerVehicleSync() {}

    public S2CGunnerVehicleSync(ResourceLocation dimension, RVP_IffScope scope, List<Entry> entries) {
        this.scope = scope;
        this.dimension = dimension;
        this.entries = entries;
    }

    /**
     * @param entityId 对应的载具实体编号
     * @param yRot 航向角，单位度
     * @param xRot 俯仰角，单位度
     * @param faction 仅独立存档使用的档案阵营，活动对局仅传姿态
     */
    public record Entry(int entityId, float yRot, float xRot, @Nullable RVP_EnumGunnerFaction faction) {}

    public static void encode(S2CGunnerVehicleSync msg, FriendlyByteBuf buf) {
        buf.writeResourceLocation(msg.dimension);
        // 沿用战术快照的对局版本，活动对局禁止发送固定档案阵营。
        msg.scope.write(buf);
        buf.writeVarInt(msg.entries.size());
        for (Entry entry : msg.entries) {
            buf.writeInt(entry.entityId());
            buf.writeFloat(entry.yRot());
            buf.writeFloat(entry.xRot());
            if (!msg.scope.managed()) buf.writeEnum(entry.faction());
        }
    }

    public static S2CGunnerVehicleSync decode(FriendlyByteBuf buf) {
        S2CGunnerVehicleSync msg = new S2CGunnerVehicleSync();
        msg.dimension = buf.readResourceLocation();
        // 先核对身份版本和剩余数据长度，再分配列表。
        msg.scope = RVP_IffScope.read(buf);
        int size = RVP_IffScope.count(buf, msg.scope.managed() ? 12 : 13);
        List<Entry> entries = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            entries.add(new Entry(
                    buf.readInt(),
                    buf.readFloat(),
                    buf.readFloat(),
                    msg.scope.managed() ? null : buf.readEnum(RVP_EnumGunnerFaction.class)
            ));
        }
        msg.entries = entries;
        return msg;
    }

    public static void handle(S2CGunnerVehicleSync msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.setPacketHandled(true);
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                RVP_ClientGunnerVehicleState.applySnapshot(msg)));
    }
}
