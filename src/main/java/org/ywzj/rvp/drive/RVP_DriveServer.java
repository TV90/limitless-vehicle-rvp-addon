package org.ywzj.rvp.drive;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityMountEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import org.slf4j.Logger;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.flight.RVP_FlightTickService;
import org.ywzj.rvp.helidock.RVP_HeliDockManager;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.uav.RVP_UavLoiterManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.network.message.ClientVehicleMoveControl;
import org.ywzj.vehicle.vehicle.control.ControlUnit;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.security.SecureRandom;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

/** 单机隔离专服试验。每个驾驶员在本次骑乘期间独占回环端口，只在服务端主线程读写。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID)
public final class RVP_DriveServer {
    /** 默认关闭。不使用公网端口、跨机时钟或任何生产密钥。 */
    public static final boolean ENABLED = Boolean.getBoolean("rvp.driveTest");
    /** 同机回环地址，客户端不能指定目标主机。 */
    public static final String HOST = "127.0.0.1";
    /** 每次上车重新生成密钥。 */
    private static final SecureRandom RANDOM = new SecureRandom();
    /** 登录实体引用隔离重登和重生。 */
    private static final Map<ServerPlayer, RVP_DriveServer> SESSIONS = new IdentityHashMap<>();
    /** 仅记录试验状态，不输出授权数据。 */
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 只供回环夹具模拟上行 UDP 中断。 */
    private static boolean drop;
    /** 绑定异常时整个试验退回原连接，避免每刻重试端口。 */
    private static boolean unavailable;
    /** 绑定本次驾驶的实际载具，不能通过客户端参数选择其他实体。 */
    private final AbstractVehicle vehicle;
    /** 非阻塞，首包只经已登录 TCP 会话接受。 */
    private final DatagramChannel channel;
    /** 本次接管专有认证器。 */
    private final RVP_DriveWire wire;
    /** 额外一字节用于检测过长报文。 */
    private final ByteBuffer read = ByteBuffer.allocate(RVP_DriveWire.BYTES + 1);
    /** 持续按键中断时释放旧输入。 */
    private final RVP_DriveGuard guard = new RVP_DriveGuard();
    /** 首个认证 TCP 输入所属的真实 Forge 上下文，仅用其向本体提供当前操作者。 */
    private NetworkEvent.Context context;
    /** 两条路径共用的已接收序号上界。 */
    private long latest;
    /** 每刻只提交最新采样。 */
    private RVP_DriveWire.Input pending;
    /** 仅对认证通过且实际采纳的 UDP 报文回签。 */
    private SocketAddress reply;
    /** 服务端探针记录最近实际应用的路径。 */
    private String route = "tcp";

    /** 端口 0 撤销授权。密钥由服务端签发且只在主连接下发。 */
    public record Offer(UUID vehicle, int port, byte[] key) {}
    /** 主连接试验包与 UDP 使用完全相同的字节格式。 */
    public record Tcp(byte[] bytes) {}

    private RVP_DriveServer(ServerPlayer player, AbstractVehicle vehicle) throws IOException {
        this.vehicle = vehicle;
        byte[] key = new byte[32];
        RANDOM.nextBytes(key);
        wire = new RVP_DriveWire(key);
        channel = DatagramChannel.open();
        try {
            channel.configureBlocking(false);
            channel.bind(new InetSocketAddress(HOST, 0));
            int port = ((InetSocketAddress) channel.getLocalAddress()).getPort();
            // 仅向当前驾驶员签发，不向同车其他乘员广播。
            RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Offer(vehicle.getUUID(), port, key));
        } catch (IOException | RuntimeException failure) {
            channel.close();
            throw failure;
        }
    }

    /** 测试工具可模拟丢包，不能通过网络消息调用。 */
    public static void dropTestUdp(boolean value) { if (ENABLED) drop = value; }

    public static String route(ServerPlayer player) {
        var session = SESSIONS.get(player);
        return session == null ? "tcp" : session.route;
    }

    /** 试验已接管后，迟到的原通道包不得越过统一序号。 */
    public static boolean discardOriginal(NetworkEvent.Context incoming) {
        if (!ENABLED) return false;
        var session = SESSIONS.get(incoming.getSender());
        return session != null && session.context != null && session.context != incoming;
    }

    public static void receive(NetworkEvent.Context context, Tcp tcp) {
        if (!ENABLED) return;
        var session = SESSIONS.get(context.getSender());
        if (session != null && session.collect(tcp.bytes(), null)) session.context = context;
    }

    private boolean collect(byte[] bytes, SocketAddress source) {
        // 乱序的两路输入共用序号，旧报文不能延长保护时间。
        var input = wire.read(bytes, latest, System.currentTimeMillis());
        if (input == null) return false;
        pending = input;
        latest = input.sequence();
        reply = source;
        return true;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (!ENABLED || unavailable || event.phase != TickEvent.Phase.START) return;
        var players = event.getServer().getPlayerList().getPlayers();
        for (var player : java.util.List.copyOf(SESSIONS.keySet())) {
            if (!players.contains(player)) remove(player, false);
        }
        for (var player : players) {
            if (!(player.connection.connection.getRemoteAddress() instanceof InetSocketAddress address)
                    || address.getAddress() == null || !address.getAddress().isLoopbackAddress()) continue;
            var session = SESSIONS.get(player);
            if (!player.isAlive() || player.isSpectator() || !(player.getVehicle() instanceof AbstractVehicle vehicle)
                    || !vehicle.isAlive() || vehicle.isDestroyed() || vehicle.level() != player.level()
                    || vehicle.getDriver() != player) {
                if (session != null) remove(player, true);
                continue;
            }
            try {
                if (session == null || session.vehicle != vehicle) {
                    remove(player, false);
                    SESSIONS.put(player, new RVP_DriveServer(player, vehicle));
                } else {
                    session.advance(player);
                }
            } catch (IOException failure) {
                remove(player, true);
                LOGGER.warn("RVP drive test disabled for this server run", failure);
                unavailable = true;
                stopAll(true);
                return;
            }
        }
    }

    private void advance(ServerPlayer player) throws IOException {
        // 固定每刻工作量，不为每个 UDP 数据报提交主线程任务。
        for (int n = 0; n < 16; n++) {
            read.clear();
            SocketAddress source = channel.receive(read);
            if (source == null) break;
            if (drop || context == null || read.position() != RVP_DriveWire.BYTES) continue;
            collect(java.util.Arrays.copyOf(read.array(), read.position()), source);
        }
        // 自动接管仍由已有 ControlUnitMixin 裁决，超时保护不得覆盖其输入。
        boolean locked = locked(vehicle);
        if (locked) guard.reset();
        var input = pending;
        pending = null;
        long now = System.currentTimeMillis();
        if (input != null && input.fresh(now) && context.getSender() == player
                && player.connection.connection == context.getNetworkManager()) {
            // 复用本体驾驶员、换挡及 RVP 自动飞行校验，不复制物理控制逻辑。
            ControlUnit.onClientMessageReceived(message(input), () -> context);
            // 已在主路排队的时间必须计入超时，不能因旧消息刚到而再延长一个完整窗口。
            if (!locked) guard.accepted(System.nanoTime() - (now - input.sentMs()) * 1_000_000L);
            route = reply == null ? "tcp" : "udp";
            LOGGER.info("RVP_DRIVE route={} seq={} sent={} applied={} flags={} locked={}",
                    route, latest, input.sentMs(), now, input.flags(), locked);
            if (reply != null) channel.send(ByteBuffer.wrap(wire.ack(latest)), reply);
        } else if (!locked && guard.tick(vehicle, System.nanoTime())) {
            LOGGER.info("RVP_DRIVE timeout seq={} at={}", latest, now);
        }
    }

    public static boolean locked(AbstractVehicle vehicle) {
        // 原通道和试验通道必须共用同一组接管条件。
        return RVP_UavLoiterManager.isControlLocked(vehicle.getUUID())
                || RVP_HeliDockManager.isControlLocked(vehicle.getUUID())
                || RVP_FlightTickService.isControlLocked(vehicle);
    }

    private ClientVehicleMoveControl message(RVP_DriveWire.Input input) {
        var packet = new ClientVehicleMoveControl();
        packet.vehicleEntityId = vehicle.getId();
        int f = input.flags();
        packet.forward = (f & 1) != 0;
        packet.backward = (f & 2) != 0;
        packet.left = (f & 4) != 0;
        packet.right = (f & 8) != 0;
        packet.up = (f & 16) != 0;
        packet.down = (f & 32) != 0;
        packet.leftYaw = (f & 64) != 0;
        packet.rightYaw = (f & 128) != 0;
        packet.functionalUp = (f & 256) != 0;
        packet.functionalDown = (f & 512) != 0;
        packet.functionalLeft = (f & 1024) != 0;
        packet.functionalRight = (f & 2048) != 0;
        packet.xRotKeep = (f & 4096) != 0;
        packet.yRotKeep = (f & 8192) != 0;
        packet.xRot = input.pitch();
        packet.yRot = input.yaw();
        return packet;
    }

    private static void remove(ServerPlayer player, boolean revoke) {
        var session = SESSIONS.remove(player);
        if (session == null) return;
        try { session.channel.close(); }
        catch (IOException e) { LOGGER.warn("Cannot close drive test socket", e); }
        if (revoke && player.connection.connection.isConnected()) {
            // 主连接按序通知离座，重上同一辆车也会生成独立密钥。
            RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new Offer(session.vehicle.getUUID(), 0, new byte[32]));
        }
    }

    @SubscribeEvent public static void dismount(EntityMountEvent event) {
        if (ENABLED && event.isDismounting() && event.getEntityMounting() instanceof ServerPlayer player)
            remove(player, true);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (ENABLED && event.getEntity() instanceof ServerPlayer player) remove(player, false);
    }

    private static void stopAll(boolean revoke) {
        for (var player : java.util.List.copyOf(SESSIONS.keySet())) remove(player, revoke);
    }

    @SubscribeEvent public static void stop(ServerStoppingEvent event) {
        stopAll(false);
        unavailable = drop = false;
    }
}
