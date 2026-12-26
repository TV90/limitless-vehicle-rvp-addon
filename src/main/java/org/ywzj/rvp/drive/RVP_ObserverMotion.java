package org.ywzj.rvp.drive;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.RVP_TacticalRevealSyncService;
import org.ywzj.rvp.server.hitl.RVP_HitlRemoteViewService;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 同一登录内的只读观察，复用运动边界，绝不签发输入代次和密钥。 */
public final class RVP_ObserverMotion {
    /** 每个接收者的额外上限，不占自车名额。 */
    public static final int DEFAULT_LIMIT = 3;
    /** 同版客户端最多接受的只读关系数，实际名单由服务端裁剪。 */
    public static final int MAX_LIMIT = 16;
    /** 按座车、近距快车、普通车辆依次选择，档内就近。 */
    enum Tier { PASSENGER, NEAR, ORDINARY }
    /** 原始座位用于撤销，不能让同车换座继承旧观察。 */
    private final int seat;
    /** 保留原档位用于边界滞回。 */
    private Tier priority;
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
        this.seat = seat(player, car);
        this.priority = tier(player, car, null);
        this.binding = binding;
        notice(player, true);
    }

    private void notice(ServerPlayer player, boolean open) {
        if (Boolean.getBoolean("rvp.driveTrace"))
            com.mojang.logging.LogUtils.getLogger().info("RVP_OBSERVER open={} ms={} receiver={} entity={} tracking={} passenger={} role={} tier={}",
                    open, System.currentTimeMillis(), player.getId(), binding.entity(), binding.tracking(), seat >= 0,
                    vehicle.getDriver() == null ? "empty" : vehicle.getDriver() instanceof ServerPlayer ? "player" : "ai", priority);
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

    boolean bound() { return stream != null; }

    void close(ServerPlayer player) {
        // 客户端先退出拦截，再处理过滤器补齐的相对位移和普通速度。
        notice(player, false);
        if (stream != null) stream.revoke(player.connection.connection, player, vehicle);
    }

    /** 独立观察只接收正在运动的原有跟踪对象，低速和边界保留滞回。 */
    static Tier tier(boolean riding, double distanceSqr, double speedSqr, Tier previous) {
        if (riding) return Tier.PASSENGER;
        if (distanceSqr <= (previous == Tier.NEAR ? 72 * 72 : 64 * 64) && speedSqr >= (previous == Tier.NEAR ? .0025 : .04))
            return Tier.NEAR;
        if (speedSqr >= (previous != null ? .000625 : .0025))
            return Tier.ORDINARY;
        return null;
    }

    private static int seat(ServerPlayer player, AbstractVehicle car) {
        if (player.getVehicle() == car)
            for (var seat : car.seats) if (seat.passengerId == player.getId()) return seat.seatIndex;
        return -1;
    }

    private static Tier tier(ServerPlayer player, AbstractVehicle car, Tier previous) {
        // 玩家与 AI 均以真实驾驶席为准，不接受战术标记、伪乘员或远程操作员。
        var driver = car.getDriver();
        if (car.level() != player.level() || !car.isAlive() || car.isDestroyed() || driver == player) return null;
        if (player.getVehicle() == car) return seat(player, car) > 0 ? Tier.PASSENGER : null;
        if (driver == null || !driver.isAlive() || driver.getVehicle() != car
                || !(driver instanceof ServerPlayer || driver instanceof net.minecraft.world.entity.Mob)) return null;
        // 普通档沿用实际跟踪，只由遥控视角额外配对的车辆不占身体观察名额。
        if (RVP_HitlRemoteViewService.isRemoteOnly(player, car)) return null;
        return tier(false, player.distanceToSqr(car), car.getDeltaMovement().lengthSqr(), previous);
    }

    /** 只保留排名最高的实际配对，名单变动时未离开的车继续沿用原代次。 */
    static java.util.List<AbstractVehicle> select(ServerPlayer player, java.util.List<RVP_ObserverMotion> current, int limit) {
        record Candidate(AbstractVehicle car, Tier tier, double distance) {}
        return RVP_TacticalRevealSyncService.trackedVehicles(player)
                .map(car -> {
                    Tier previous = null;
                    for (var watch : current) if (watch.vehicle == car) previous = watch.priority;
                    return new Candidate(car, tier(player, car, previous), player.distanceToSqr(car));
                })
                .filter(c -> c.tier != null)
                .sorted(java.util.Comparator.comparing(Candidate::tier).thenComparingDouble(Candidate::distance)
                        .thenComparingInt(c -> c.car.getId()))
                .map(Candidate::car)
                .filter(car -> RVP_MotionServer.tracker(player, car) != null)
                .limit(limit).toList();
    }

    AbstractVehicle vehicle() { return vehicle; }

    boolean current(ServerPlayer player) {
        return seat == seat(player, vehicle) && tier(player, vehicle, priority) != null
                && RVP_TacticalRevealSyncService.isTrackingVehicle(player, vehicle)
                && RVP_MotionServer.tracker(player, vehicle) != null;
    }

    /** 捎带也必须在自车发送当刻重新核对跟踪和座位。 */
    RVP_DriveSnapshot paired(ServerPlayer player) {
        if (stream == null || !stream.canPair(vehicle) || !current(player)) return null;
        return stream.paired(vehicle);
    }

    void advance(ServerPlayer player) {
        // 仅改变采样间隔，不重建观察关系或推进驾驶输入。
        var next = tier(player, vehicle, priority);
        if (next != priority && Boolean.getBoolean("rvp.driveTrace"))
            com.mojang.logging.LogUtils.getLogger().info("RVP_OBSERVER ms={} receiver={} entity={} tracking={} tier={}",
                    System.currentTimeMillis(), player.getId(), vehicle.getId(), binding.tracking(), next);
        priority = next;
        if (stream == null) return;
        stream.observerPeriod(priority == Tier.ORDINARY ? 4 : 2);
        stream.tick(player, vehicle, 0);
    }
}
