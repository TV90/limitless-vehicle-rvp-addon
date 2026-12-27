package org.ywzj.rvp.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.client.state.RVP_ClientRemoteAmmoState;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public class S2CRemoteAmmoSnapshot {

    /** 由接收者的当前对局和授权决定，禁止沿用上一身份的数据。 */
    public RVP_IffScope scope = RVP_IffScope.DEFAULT;
    public ResourceLocation dimension = new ResourceLocation("minecraft", "overworld");
    public List<Entry> entries = List.of();

    public enum Affiliation {
        OWN,
        FRIEND,
        HOSTILE,
        /** 无权威身份，不能按友方常显。 */
        UNKNOWN
    }

    public record Entry(
            int entityId,
            @Nullable ResourceLocation weaponId,
            String displayName,
            RVP_EnumWeaponKind weaponKind,
            Affiliation affiliation,
            boolean gpsCapable,
            double speedKmh,
            double x,
            double y,
            double z,
            float yaw,
            @Nullable Vec3 guidancePos,
            /** 本弹当前跟踪且观察者获准查看的目标编号，负数有效，空表示不绑定图标。 */
            @Nullable Integer targetId,
            /** 本弹是否实际截获当前目标，仅用于实线与虚线显示。 */
            boolean caught
    ) {}

    public static void encode(S2CRemoteAmmoSnapshot msg, FriendlyByteBuf buf) {
        buf.writeResourceLocation(msg.dimension);
        // 在条目前写入共享身份版本。
        msg.scope.write(buf);
        buf.writeVarInt(msg.entries.size());
        for (Entry entry : msg.entries) {
            buf.writeInt(entry.entityId());
            buf.writeBoolean(entry.weaponId() != null);
            if (entry.weaponId() != null) {
                buf.writeResourceLocation(entry.weaponId());
            }
            buf.writeUtf(entry.displayName());
            buf.writeEnum(entry.weaponKind());
            buf.writeEnum(entry.affiliation());
            buf.writeBoolean(entry.gpsCapable());
            buf.writeDouble(entry.speedKmh());
            buf.writeDouble(entry.x());
            buf.writeDouble(entry.y());
            buf.writeDouble(entry.z());
            buf.writeFloat(entry.yaw());
            // 复用原坐标存在位所在字节，仅有目标时附带编号。
            buf.writeByte((entry.guidancePos() != null ? 1 : 0) | (entry.targetId() != null ? 2 : 0)
                    | (entry.caught() ? 4 : 0));
            if (entry.guidancePos() != null) {
                buf.writeDouble(entry.guidancePos().x);
                buf.writeDouble(entry.guidancePos().y);
                buf.writeDouble(entry.guidancePos().z);
            }
            if (entry.targetId() != null) buf.writeVarInt(entry.targetId());
        }
    }

    public static S2CRemoteAmmoSnapshot decode(FriendlyByteBuf buf) {
        S2CRemoteAmmoSnapshot msg = new S2CRemoteAmmoSnapshot();
        msg.dimension = buf.readResourceLocation();
        // 先读取版本，客户端按观察者拒绝过期批次。
        msg.scope = RVP_IffScope.read(buf);
        int size = RVP_IffScope.count(buf, 46);
        List<Entry> entries = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            int entityId = buf.readInt();
            ResourceLocation weaponId = buf.readBoolean() ? buf.readResourceLocation() : null;
            String displayName = buf.readUtf();
            RVP_EnumWeaponKind weaponKind = buf.readEnum(RVP_EnumWeaponKind.class);
            Affiliation affiliation = buf.readEnum(Affiliation.class);
            boolean gpsCapable = buf.readBoolean();
            double speedKmh = buf.readDouble();
            double x = buf.readDouble();
            double y = buf.readDouble();
            double z = buf.readDouble();
            float yaw = buf.readFloat();
            int flags = buf.readUnsignedByte();
            Vec3 guidancePos = null;
            if ((flags & 1) != 0) {
                guidancePos = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
            }
            Integer targetId = (flags & 2) != 0 ? buf.readVarInt() : null;
            entries.add(new Entry(entityId, weaponId, displayName, weaponKind, affiliation, gpsCapable,
                    speedKmh, x, y, z, yaw, guidancePos, targetId, (flags & 4) != 0));
        }
        msg.entries = entries;
        return msg;
    }

    public static void handle(S2CRemoteAmmoSnapshot msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.setPacketHandled(true);
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                RVP_ClientRemoteAmmoState.applySnapshot(msg)));
    }
}
