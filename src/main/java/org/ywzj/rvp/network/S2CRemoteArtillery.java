package org.ywzj.rvp.network;

import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** 母车实际状态。撤销资格只发负编号，姿态更新不重复下发车型、武器名或任何预测结果。 */
public record S2CRemoteArtillery(int childId, int parentId, @Nullable Mount mount, Pose pose,
                                 int selected, int ammo, int reload, boolean pending, long revision) {
    /** 武器站和炮闩均按母车的本体顺序编号。首次授权、换弹或轮换炮口时更新。 */
    public record Mount(ResourceLocation vehicle, ResourceLocation weapon, int turn, int launcher,
                        int bolt, List<Component> names) {
        void write(FriendlyByteBuf buf) {
            buf.writeResourceLocation(vehicle);
            buf.writeResourceLocation(weapon);
            buf.writeVarInt(turn).writeVarInt(launcher).writeVarInt(bolt);
            buf.writeCollection(names, FriendlyByteBuf::writeComponent);
        }

        static Mount read(FriendlyByteBuf buf) {
            return new Mount(buf.readResourceLocation(), buf.readResourceLocation(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readList(FriendlyByteBuf::readComponent));
        }
    }

    /** 世界位置、每刻位移、车身欧拉角和两轴的实际角度，单位为度。 */
    public record Pose(Vec3 position, Vec3 velocity, float x, float y, float z,
                       float turnX, float turnY, float launchX, float launchY) {
        void write(FriendlyByteBuf buf) {
            C2SRemoteArtillery.writePoint(buf, position);
            buf.writeFloat((float) velocity.x).writeFloat((float) velocity.y).writeFloat((float) velocity.z);
            buf.writeFloat(x).writeFloat(y).writeFloat(z);
            buf.writeFloat(turnX).writeFloat(turnY).writeFloat(launchX).writeFloat(launchY);
        }

        static Pose read(FriendlyByteBuf buf) {
            return new Pose(C2SRemoteArtillery.readPoint(buf), new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat()),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat());
        }
    }

    public static S2CRemoteArtillery revoke() {
        return new S2CRemoteArtillery(-1, -1, null, null, -1, 0, 0, false, 0);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(parentId);
        if (parentId < 0) return;
        buf.writeVarInt(childId);
        buf.writeNullable(mount, (b, m) -> m.write(b));
        pose.write(buf);
        buf.writeVarInt(selected).writeVarInt(ammo).writeVarInt(reload);
        buf.writeBoolean(pending);
        buf.writeVarLong(revision);
    }

    public static S2CRemoteArtillery decode(FriendlyByteBuf buf) {
        int parent = buf.readVarInt();
        if (parent < 0) return revoke();
        return new S2CRemoteArtillery(buf.readVarInt(), parent, buf.readNullable(Mount::read), Pose.read(buf),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), buf.readVarLong());
    }
}
