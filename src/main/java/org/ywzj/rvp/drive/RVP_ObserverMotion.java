package org.ywzj.rvp.drive;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.RVP_TacticalRevealSyncService;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 同一登录内的只读观察，复用运动边界，绝不签发输入代次和密钥。 */
public final class RVP_ObserverMotion {
    /** 绑定车辆的实际对象，编号复用后不继承旧关系。 */
    private final AbstractVehicle vehicle;
    /** 只读跟踪及运动代次。 */
    private final RVP_DriveLink.Binding binding;
    /** 仅收到实体就绪后开始影子发送。 */
    private RVP_MotionServer stream;

    /** tracking 为本次观察的代次，撤销也必须匹配同一连接和代次。 */
    public record Notice(RVP_DriveLink.Binding binding, long stamp, boolean open) {
        public static void encode(Notice notice, FriendlyByteBuf buf) {
            var b = notice.binding;
            buf.writeLong(b.link());
            buf.writeResourceLocation(b.dimension());
            buf.writeUUID(b.vehicle());
            buf.writeInt(b.entity()).writeLong(b.tracking()).writeLong(b.motion()).writeLong(b.baseline());
            buf.writeLong(notice.stamp).writeBoolean(notice.open);
        }

        public static Notice decode(FriendlyByteBuf buf) {
            var b = new RVP_DriveLink.Binding(buf.readLong(), buf.readResourceLocation(), buf.readUUID(),
                    buf.readInt(), -1, 0, buf.readLong(), buf.readLong(), buf.readLong(), false);
            long stamp = buf.readLong();
            int flag = buf.readUnsignedByte();
            if (buf.isReadable() || flag > 1 || b.link() == 0 || b.entity() < 0 || b.tracking() <= 0
                    || b.motion() <= 0 || stamp <= 0 || b.baseline() < 0 || b.baseline() > Integer.MAX_VALUE)
                throw new IllegalArgumentException("invalid observation");
            return new Notice(b, stamp, flag == 1);
        }
    }

    RVP_ObserverMotion(ServerPlayer player, AbstractVehicle car, RVP_DriveLink.Binding binding) {
        this.vehicle = car;
        this.binding = binding;
        notice(player, true);
    }

    private void notice(ServerPlayer player, boolean open) {
        if (Boolean.getBoolean("rvp.driveTrace"))
            com.mojang.logging.LogUtils.getLogger().info("RVP_OBSERVER open={} ms={} receiver={} entity={} tracking={} passenger={}",
                    open, System.currentTimeMillis(), player.getId(), binding.entity(), binding.tracking(), player.getVehicle() == vehicle);
        // 始终由当前可靠连接建立和撤销，不按 UDP 的实体号寻找车辆。
        RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new Notice(binding, RVP_DriveClock.serverNow(), open));
    }

    boolean confirm(RVP_DriveLink link, RVP_DriveLink.Confirm reply) {
        if (reply.tracking() != binding.tracking()) return true;
        if (reply.signal() == RVP_DriveLink.Signal.LOST && binding.matches(reply)) return false;
        if (reply.signal() == RVP_DriveLink.Signal.BOUND && stream == null && binding.matches(reply))
            stream = new RVP_MotionServer(link, binding);
        else if (stream != null && (reply.signal() == RVP_DriveLink.Signal.TAKEOVER
                || reply.signal() == RVP_DriveLink.Signal.FALLBACK || reply.signal() == RVP_DriveLink.Signal.CORRECT))
            stream.request(reply);
        return true;
    }

    void close(ServerPlayer player) {
        // 客户端先退出拦截，再处理过滤器补齐的相对位移和普通速度。
        notice(player, false);
        if (stream != null) stream.revoke(player.connection.connection, player, vehicle);
    }

    /** 乘员保留座车，其他观察者只接收原本可见的近距行驶车辆。 */
    static boolean eligible(boolean riding, double distanceSqr, double speedSqr, boolean retained) {
        return riding || distanceSqr <= (retained ? 72 * 72 : 64 * 64)
                && speedSqr >= (retained ? .0025 : .04);
    }

    static boolean visible(ServerPlayer player, AbstractVehicle car, boolean retained) {
        // 先按已有配对和实际位置筛选，再查原版 seenBy，绝不扩大可见范围。
        return (player.getVehicle() == car || car.getDriver() instanceof ServerPlayer other && RVP_DriveServer.driving(other))
                && car.isAlive() && !car.isDestroyed() && car.level() == player.level() && car.getDriver() != player
                && eligible(player.getVehicle() == car, player.distanceToSqr(car), car.getDeltaMovement().lengthSqr(), retained)
                && RVP_TacticalRevealSyncService.isTrackingVehicle(player, car)
                && RVP_MotionServer.tracker(player, car) != null;
    }

    /** 仅已接管的邻车可捎带。与独立发送一样，逐次复核实际跟踪权限。 */
    RVP_DriveSnapshot paired(ServerPlayer player) {
        if (stream == null || !stream.canPair(vehicle) || !visible(player, vehicle, true)) return null;
        return stream.paired(vehicle);
    }

    boolean advance(ServerPlayer player) {
        if (!visible(player, vehicle, true) || (player.getVehicle() != null && player.getVehicle() != vehicle
                && !RVP_DriveServer.driving(player)))
            return false;
        if (stream != null) stream.tick(player, vehicle, 0);
        return true;
    }
}
