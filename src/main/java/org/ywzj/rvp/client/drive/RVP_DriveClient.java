package org.ywzj.rvp.client.drive;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.drive.RVP_DriveServer;
import org.ywzj.rvp.drive.RVP_DriveLink;
import org.ywzj.rvp.drive.RVP_DriveClock;
import org.ywzj.rvp.drive.RVP_DriveWire;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.control.ControlUnit;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.util.UUID;

/** 通过原版主连接维持驾驶员观察中心，按已确认的驾驶授权分别处理输入和运动下行。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_DriveClient {
    /** 独立于试验通道，客户端可关闭补发以对照原版行为。 */
    private static final boolean PASSENGER_VIEW = Boolean.parseBoolean(System.getProperty("rvp.passengerView", "true"));
    /** 每个客户端只有一名本机驾驶员。 */
    private static final PassengerView view = new PassengerView();
    /** 试验默认走主连接，手动选择 UDP 后才发数据报。 */
    private static boolean udp;
    /** 当前物理登录和驾驶关系，离座撤销。 */
    private static RVP_DriveClient active;
    /** 与登录相连，不随维度或驾驶权更替重开端口。 */
    private static RVP_DriveClientLink link;
    /** 本车单独签发的驾驶和观察关系，旧试验不签发此关系。 */
    private final RVP_DriveLink.Binding binding;
    /** 客户端确认的真实对象。禁止同 ID 重用复活旧观察资格。 */
    private AbstractVehicle observed;
    /** 每个跟踪代次独立的运动来源，车级撤销时释放。 */
    private RVP_MotionClient motion;
    /** 试验签发所在的 TCP 连接。 */
    private final Connection main;
    /** 授权只适用于本车。 */
    private final UUID vehicle;
    /** 本次会话签名。 */
    private final RVP_DriveWire wire;
    /** 只能发往当前主连接对端，跨机时端口也必须由本机显式指定。 */
    private final InetSocketAddress endpoint;
    /** 每次重新驾驶独立校准，不沿用上辆车的时间基准。 */
    private final RVP_DriveClock clock = new RVP_DriveClock();
    /** 按需打开，退出 UDP 时关闭。 */
    private DatagramChannel channel;
    /** 额外一字节用于检测截断。 */
    private final ByteBuffer ack = ByteBuffer.allocate(RVP_DriveWire.ACK_BYTES + 1);
    /** 每次输入递增，两种路径不重置。 */
    private long sequence;
    /** 收到的最新有效 UDP 回执。 */
    private long acknowledged;
    /** 首个 UDP 包或最近一次确认的单调时间。 */
    private long progress;

    private RVP_DriveClient(Connection connection, InetSocketAddress peer, RVP_DriveServer.Offer offer) {
        main = connection;
        binding = offer.binding();
        vehicle = offer.vehicle();
        endpoint = offer.port() == 0 ? null : new InetSocketAddress(peer.getAddress(), offer.port());
        // 以当前主连接签发的专服时间为准，跨机器时不依赖两台主机的系统时间一致。
        clock.sync(offer.stamp(), System.nanoTime());
        wire = new RVP_DriveWire(offer.key());
    }

    public static void welcome(Connection connection, RVP_DriveLink.Welcome offer) {
        var mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.getConnection().getConnection() != connection
                || mc.player == null || !mc.player.getUUID().equals(offer.player()) || offer.id() == 0
                || !(connection.getRemoteAddress() instanceof InetSocketAddress peer) || peer.getAddress() == null
                || (RVP_DriveLink.LOCAL ? !peer.getAddress().isLoopbackAddress() : !connection.isEncrypted())) return;
        if (link != null && link.main == connection && link.wire.id == offer.id()) return;
        disconnect();
        link = new RVP_DriveClientLink(connection, peer, offer);
    }

    public static void offer(Connection connection, RVP_DriveServer.Offer offer) {
        if (Minecraft.getInstance().getConnection() == null
                || Minecraft.getInstance().getConnection().getConnection() != connection
                || !(connection.getRemoteAddress() instanceof InetSocketAddress address)
                || address.getAddress() == null) return;
        var grant = offer.binding();
        if (grant != null && (link == null || link.main != connection || link.wire.id != grant.link()
                || grant.driving() <= 0 || grant.tracking() <= 0 || grant.motion() <= 0 || grant.seat() != 0
                || offer.port() != 0 || offer.stamp() <= 0)) return;
        if (active != null) active.close();
        active = null;
        // 校验两端模式、主连接和可选数据报端口，未达成一致时不接管本体输入。
        if (grant == null && !RVP_DriveServer.MODE.accepts(address.getAddress().isLoopbackAddress(), connection.isEncrypted(),
                RVP_DriveServer.PORT, offer.port(), offer.stamp())) return;
        active = new RVP_DriveClient(connection, address, offer);
    }

    public static void sync(Connection connection, RVP_DriveServer.Sync sample) {
        if (active != null && active.main == connection && active.wire.session == sample.session()) {
            // 校准只影响后续采样，未收到校准也不等待。
            active.clock.sync(sample.stamp(), System.nanoTime());
        }
    }

    public static void motionRoute(Connection connection, org.ywzj.rvp.drive.RVP_MotionRoute marker) {
        if (active != null && active.main == connection && active.motion != null) active.motion.route(marker);
    }

    public static void clear() {
        view.clear();
        if (active != null && active.observed != null && link != null && link.main == active.main
                && active.main.isConnected() && Minecraft.getInstance().getConnection() != null
                && Minecraft.getInstance().getConnection().getConnection() == active.main) {
            // 若实体在客户端单独丢失，老授权不能一直拦住本体可靠输入。
            var b = active.binding;
            RVP_Network.CHANNEL.sendToServer(new RVP_DriveLink.Confirm(b.link(), RVP_DriveLink.Signal.LOST,
                    b.driving(), b.tracking(), b.motion()));
        }
        if (active != null) active.close();
        active = null;
        udp = false;
    }

    public static void disconnect() {
        clear();
        if (link != null) {
            link.close();
            link = null;
            LogUtils.getLogger().info("RVP_LINK event=closed");
        }
    }

    @SubscribeEvent
    public static void linkTick(TickEvent.ClientTickEvent event) {
        if (link == null) return;
        var game = Minecraft.getInstance();
        if (!link.main.isConnected() || game.getConnection() == null || game.getConnection().getConnection() != link.main) {
            disconnect();
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            var receiver = active == null ? null : active.motion;
            link.tick(receiver);
            if (receiver != null) receiver.tick(System.nanoTime());
            return;
        }
        if (active == null || active.binding == null) return;
        var b = active.binding;
        var player = game.player;
        if (player == null || !player.isAlive() || player.isSpectator() || game.level == null
                || !(player.getVehicle() instanceof AbstractVehicle car) || !b.matches(car)
                || car.level() != game.level || game.level.getEntity(b.entity()) != car || !car.isAlive()
                || car.isDestroyed() || car.getDriver() != player) {
            if (active.observed != null) clear();
            return;
        }
        if (active.observed != null) {
            if (active.observed != car) clear();
            return;
        }
        var pos = car.chunkPosition();
        // 地形仅查询已装入的区块，不触发加载或创建代理实体。
        if (org.ywzj.rvp.client.hitl.RVP_ClientHitlRemoteView.nativeChunk(game.level, pos.x, pos.z) == null) return;
        active.observed = car;
        active.motion = new RVP_MotionClient(active.main, car, b, active.clock);
        RVP_Network.CHANNEL.sendToServer(new RVP_DriveLink.Confirm(b.link(), RVP_DriveLink.Signal.BOUND,
                b.driving(), b.tracking(), b.motion()));
        LogUtils.getLogger().info("RVP_LINK event=bound entity={} generation={} source=tcp", b.entity(), b.driving());
    }

    public static void selectUdp(boolean value) {
        udp = value && RVP_DriveServer.MODE == RVP_DriveWire.Mode.UDP_TEST;
        if (!udp && active != null) active.close();
    }

    public static String route() {
        return active != null && active.channel != null ? "udp" : "tcp";
    }

    @SubscribeEvent
    public static void passengerView(TickEvent.ClientTickEvent event) {
        if (!PASSENGER_VIEW || event.phase != TickEvent.Phase.END) return;
        var game = Minecraft.getInstance();
        var player = game.player;
        // 只采样本机存活的实际驾驶员，换座、销毁或失去当前连接时丢弃旧基线。
        if (player == null || !(player.getVehicle() instanceof AbstractVehicle vehicle)
                || game.isPaused() || game.level == null || game.level != player.level() || game.level != vehicle.level()
                || player.connection != game.getConnection() || !player.connection.getConnection().isConnected()
                || !player.isAlive() || player.isSpectator() || !vehicle.isAlive()
                || vehicle.isDestroyed() || vehicle.getDriver() != player) {
            view.clear();
            return;
        }
        if (!view.stalled(player, vehicle, player.tickCount)) return;
        // ClientLevel.hasChunk 恒真。载具失去客户端刻时乘客也会停更，只查真实缓存，不创建空区块。
        var chunks = game.level.getChunkSource();
        var body = player.chunkPosition();
        var mount = vehicle.chunkPosition();
        if (chunks.getChunk(body.x, body.z, false) != null && chunks.getChunk(mount.x, mount.z, false) != null) return;
        // 只补朝向，服务端仍按实际乘坐位置和传送确认更新观察中心。
        player.connection.send(new ServerboundMovePlayerPacket.Rot(player.getYRot(), player.getXRot(), player.onGround()));
        if (!view.reported) {
            view.reported = true;
            LogUtils.getLogger().info("RVP_DRIVE passenger_view=resume");
        }
    }

    /** 只比较对象身份，重生和换车时即使实体编号与玩家刻相同也须重新采样。 */
    static final class PassengerView {
        /** 上一刻驾驶员实例。 */
        private Object driver;
        /** 上一刻坐骑实例。 */
        private Object mount;
        /** 上次采样的玩家刻。 */
        private int tick;
        /** 同一次驾驶只记录首次实际补发。 */
        private boolean reported;

        boolean stalled(Object player, Object vehicle, int currentTick) {
            boolean sameRide = driver == player && mount == vehicle;
            boolean stopped = sameRide && tick == currentTick;
            if (!sameRide) reported = false;
            driver = player;
            mount = vehicle;
            tick = currentTick;
            return stopped;
        }

        void clear() {
            driver = null;
            mount = null;
        }
    }

    @SubscribeEvent public static void commands(RegisterClientCommandsEvent event) {
        if (RVP_DriveServer.MODE != RVP_DriveWire.Mode.UDP_TEST) return;
        var command = Commands.literal("rvpdrive");
        for (String path : new String[]{"tcp", "udp"}) {
            command.then(Commands.literal(path).executes(c -> {
                selectUdp(path.equals("udp"));
                c.getSource().sendSuccess(() -> Component.literal("RVP drive test → " + path), false);
                return 1;
            }));
        }
        event.getDispatcher().register(command);
    }

    public static boolean send(AbstractVehicle vehicle, ControlUnit input) {
        var client = Minecraft.getInstance().getConnection();
        if (active == null || client == null || client.getConnection() != active.main
                || active.binding != null && (active.observed != vehicle || !active.binding.matches(vehicle)
                    || vehicle.getDriver() != Minecraft.getInstance().player)
                || !active.vehicle.equals(vehicle.getUUID())) return false;
        int flags = (input.forward ? 1 : 0) | (input.backward ? 2 : 0)
                | (input.left ? 4 : 0) | (input.right ? 8 : 0)
                | (input.up ? 16 : 0) | (input.down ? 32 : 0)
                | (input.leftYaw ? 64 : 0) | (input.rightYaw ? 128 : 0)
                | (input.functionalUp ? 256 : 0) | (input.functionalDown ? 512 : 0)
                | (input.functionalLeft ? 1024 : 0) | (input.functionalRight ? 2048 : 0)
                | (input.xRotKeep ? 4096 : 0) | (input.yRotKeep ? 8192 : 0);
        // 全部键位取自同一次本体采样，保留失去控制时本体发出的中性状态。
        active.write(flags, input.xRot, input.yRot);
        return true;
    }

    private void write(int flags, float pitch, float yaw) {
        // 首包绑定真实 TCP 上下文，之后的回执只做连通性判断。
        byte[] data = wire.encode(new RVP_DriveWire.Input(++sequence, clock.estimate(System.nanoTime()), flags, pitch, yaw));
        if (udp && endpoint != null && sequence > 1) {
            try {
                if (transmit(data)) return;
            } catch (IOException failure) {
                LogUtils.getLogger().warn("RVP drive UDP unavailable", failure);
            }
            selectUdp(false);
            LogUtils.getLogger().info("RVP_DRIVE fallback=tcp seq={}", sequence);
        }
        // 回退当刻就发当前输入，丢失的旧数据不重发。
        RVP_Network.CHANNEL.sendToServer(new RVP_DriveServer.Tcp(data));
    }

    private boolean transmit(byte[] bytes) throws IOException {
        long now = System.nanoTime();
        if (channel == null) {
            channel = DatagramChannel.open();
            channel.configureBlocking(false);
            channel.connect(endpoint);
            acknowledged = sequence - 1;
            progress = now;
        }
        for (int n = 0; n < 8; n++) {
            ack.clear();
            if (channel.read(ack) <= 0) break;
            if (ack.position() != RVP_DriveWire.ACK_BYTES) continue;
            long seen = wire.acknowledged(java.util.Arrays.copyOf(ack.array(), ack.position()), acknowledged, sequence - 1);
            if (seen > acknowledged) {
                acknowledged = seen;
                progress = now;
            }
        }
        return now - progress < 250_000_000L && channel.write(ByteBuffer.wrap(bytes)) == bytes.length;
    }

    private void close() {
        if (motion != null) motion.close();
        if (channel == null) return;
        try { channel.close(); }
        catch (IOException e) { LogUtils.getLogger().warn("RVP drive UDP close failed", e); }
        channel = null;
    }
}
