package org.ywzj.rvp.drive;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.network.Connection;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityMountEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.eventbus.api.EventPriority;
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
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 主线程在刻首核对驾驶权限并提交输入，刻末采样自车运动。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID)
public final class RVP_DriveServer {
    /** 双端独立读取开关。若同时指定两种模式，优先纯 TCP，防止意外开放数据报端口。 */
    public static final RVP_DriveWire.Mode MODE = RVP_DriveWire.Mode.select(
            Boolean.getBoolean("rvp.driveTcp"), Boolean.getBoolean("rvp.driveTest"));
    /** 默认不接管本体输入。 */
    public static final boolean ENABLED = RVP_DriveLink.ENABLED || MODE != RVP_DriveWire.Mode.NATIVE;
    /** 纯 TCP 不默认记录高频输入，保留 UDP 对照的逐帧日志。 */
    private static final boolean TRACE = MODE == RVP_DriveWire.Mode.UDP_TEST || Boolean.getBoolean("rvp.driveTrace");
    /** 仅在 UDP 对照中使用。跨机必须配置相同的固定端口，临时端口限本机。 */
    public static final int PORT = Integer.getInteger("rvp.drivePort", 0);
    /** 每次上车重新生成密钥。 */
    private static final SecureRandom RANDOM = new SecureRandom();
    /** 登录实体引用隔离重登和重生。 */
    private static final Map<ServerPlayer, RVP_DriveServer> SESSIONS = new IdentityHashMap<>();
    /** 距离 2 只让中心区块达到实体更新等级，按当前驾驶员分别撤销。 */
    private static final TicketType<Integer> DRIVER = TicketType.create("rvp_driver", Integer::compare);
    /** 随驾驶席跨区块移动，不依赖客户端发包或载具自身还能推进物理刻。 */
    private ChunkPos drivingChunk;
    /** 共享端口仅按随机会话标记查找，不信任 UDP 来源声明的驾驶身份。 */
    private static final Map<Long, RVP_DriveServer> ROUTES = new HashMap<>();
    /** 每个隔离专服共用一个非阻塞数据报端口。 */
    private static DatagramChannel channel;
    /** 实际监听地址，回环监听只允许本机试验。 */
    private static InetSocketAddress endpoint;
    /** 额外一字节用于检测过长报文。 */
    private static final ByteBuffer READ = ByteBuffer.allocate(RVP_DriveWire.BYTES + 1);
    /** 仅记录试验状态，不输出授权数据。 */
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 只供回环夹具模拟上行 UDP 中断。 */
    private static boolean drop;
    /** 绑定本次驾驶的实际载具，不能通过客户端参数选择其他实体。 */
    private final AbstractVehicle vehicle;
    /** 物理连接、实际世界和本轮授权，分别防止重连、同维度重建和重新上车复用输入。 */
    private final Connection main;
    private final ServerLevel level;
    private final RVP_DriveLink link;
    private final RVP_DriveLink.Binding binding;
    /** 自车观察必须等客户端确认实体与地形，不能由数据报激活。 */
    private boolean bound;
    /** 本次接管专有认证器。 */
    private final RVP_DriveWire wire;
    /** 周期校准只通过主连接发送，UDP 不承担会话维护。 */
    private long lastSync;
    /** 持续按键中断时释放旧输入。 */
    private final RVP_DriveGuard guard = new RVP_DriveGuard();
    /** 可靠绑定或首个认证 TCP 输入所属的 Forge 上下文，仅用其向本体提供当前操作者。 */
    private NetworkEvent.Context context;
    /** 两条路径共用的已接收序号上界。 */
    private long latest;
    /** 最后交给控制器的输入序号，不能用尚未执行的收包进度代替。 */
    private long applied;
    /** 当前待提交采样是否来自正式 UDP。 */
    private boolean datagram;
    /** 共享出口复用累计回执，避免限频省下的快照被逐刻独立回执占满。 */
    private final Receipts receipts = new Receipts(RVP_DriveLink.sharedEgress() || Boolean.getBoolean("rvp.driveCumulativeAck"));
    /** 末次单次操作的有符号结果，正为已交本体，负为过期拒绝。 */
    private long actionResult;
    /** 仅在驾驶员确认观察就绪后建立。 */
    private RVP_MotionServer downlink;
    /** 每刻只提交最新采样。 */
    private RVP_DriveWire.Input pending;
    /** 仅对认证通过且实际采纳的 UDP 报文回签。 */
    private SocketAddress reply;
    /** 服务端探针记录最近实际应用的路径。 */
    private String route = "tcp";

    /** 两个零撤销授权。正式通路的 key 是每次驾驶的随机数，旧试验才直接传签名密钥。 */
    public record Offer(UUID vehicle, int port, long stamp, byte[] key, RVP_DriveLink.Binding binding) {}
    /** 校准当前驾驶会话，并可靠确认已处理的单次动作。 */
    public record Sync(long session, long stamp, long action) {}
    /** 主连接试验包与 UDP 使用完全相同的字节格式。 */
    public record Tcp(byte[] bytes) {}

    private RVP_DriveServer(ServerPlayer player, AbstractVehicle vehicle, RVP_DriveLink link) {
        this.vehicle = vehicle;
        this.main = player.connection.connection;
        this.level = player.serverLevel();
        this.link = link;
        this.binding = link == null ? null : link.grant(vehicle);
        if (binding != null) LOGGER.info("RVP_LINK event=bind entity={} generation={} tracking={} motion={} baseline={}",
                binding.entity(), binding.driving(), binding.tracking(), binding.motion(), binding.baseline());
        byte[] key = new byte[32];
        RVP_DriveWire candidate;
        do {
            RANDOM.nextBytes(key);
            // 正式通路使用本次登录协商的密钥，旧试验沿用原授权。
            candidate = link == null ? new RVP_DriveWire(key) : link.keys.driving(key);
        } while (ROUTES.containsKey(candidate.session));
        wire = candidate;
        // 纯 TCP 和固定端口试验统一按专服单调时钟计算有效期。
        lastSync = MODE == RVP_DriveWire.Mode.UDP_TEST && PORT == 0 ? 0 : RVP_DriveClock.serverNow();
        // 仅向当前驾驶员签发，不向同车其他乘员广播。
        RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new Offer(vehicle.getUUID(), link != null || endpoint == null ? 0 : endpoint.getPort(), lastSync, key, binding));
        if (endpoint != null) ROUTES.put(wire.session, this);
        trackChunk(player, vehicle.chunkPosition());
    }

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        if (!ENABLED || !event.getServer().isDedicatedServer()) return;
        if (RVP_DriveLink.ENABLED) {
            RVP_DriveLink.start(event.getServer());
            return;
        }
        if (MODE == RVP_DriveWire.Mode.TCP_ONLY) {
            LOGGER.info("RVP_DRIVE tcp_only=true udp=false");
            return;
        }
        try {
            var address = InetAddress.getByName(System.getProperty("rvp.driveBind", "127.0.0.1"));
            if (PORT < 0 || PORT > 65535 || address.isAnyLocalAddress() || address.isMulticastAddress()
                    || (!address.isLoopbackAddress() && (PORT == 0 || !event.getServer().usesAuthentication()))) {
                throw new IOException("Use a specific unicast address and a fixed port for remote tests");
            }
            channel = DatagramChannel.open();
            channel.configureBlocking(false);
            channel.bind(new InetSocketAddress(address, PORT));
            endpoint = (InetSocketAddress) channel.getLocalAddress();
            LOGGER.info("RVP drive test listening on {}", endpoint);
        } catch (IOException failure) {
            closeChannel();
            LOGGER.warn("RVP drive test disabled for this server run", failure);
        }
    }

    /** 测试工具可模拟丢包，不能通过网络消息调用。 */
    public static void dropTestUdp(boolean value) {
        if (endpoint != null && endpoint.getAddress().isLoopbackAddress()) drop = value;
    }

    public static String route(ServerPlayer player) {
        var session = SESSIONS.get(player);
        return session == null ? "tcp" : session.route;
    }

    /** 按实际驾驶者判断悬挂合包资格，AI 无需也不能取得玩家输入通路。 */
    public static boolean sharingMotion(AbstractVehicle vehicle) {
        if (!RVP_DriveLink.sharedEgress()) return false;
        var driver = vehicle.getDriver();
        if (driver instanceof net.minecraft.world.entity.Mob mob)
            return RVP_DriveLink.ENABLED && mob.isAlive() && mob.getVehicle() == vehicle
                    && vehicle.isAlive() && !vehicle.isDestroyed();
        if (!(driver instanceof ServerPlayer player)) return false;
        var session = SESSIONS.get(player);
        return session != null && session.vehicle == vehicle && session.link != null;
    }

    /** 增强输入已接管后，迟到的原通道包不得越过统一序号。 */
    public static boolean discardOriginal(NetworkEvent.Context incoming) {
        if (!ENABLED) return false;
        var session = SESSIONS.get(incoming.getSender());
        return session != null && session.context != null && session.context != incoming;
    }

    public static void receive(NetworkEvent.Context context, Tcp tcp) {
        if (!ENABLED) return;
        var player = context.getSender();
        var session = SESSIONS.get(player);
        if (session != null && session.main == context.getNetworkManager() && session.current(player)
                && (session.binding == null || session.bound) && session.collect(tcp.bytes(), null)) session.context = context;
    }

    static void bound(ServerPlayer player, RVP_DriveLink.Confirm reply, NetworkEvent.Context context) {
        var session = SESSIONS.get(player);
        if (session == null || session.binding == null || !session.binding.matches(reply)
                || !session.current(player)) return;
        if (reply.signal() == RVP_DriveLink.Signal.LOST) {
            // 客户端实体被重新创建时，只撤销原绑定。下一刻仍有驾驶权才可重签。
            if (session.bound) {
                session.guard.release(session.vehicle);
                remove(player, true);
            }
            return;
        }
        if (session.bound) return;
        session.bound = true;
        session.context = context;
        session.downlink = new RVP_MotionServer(session.link, session.binding);
        LOGGER.info("RVP_LINK event=bound entity={} generation={} source=tcp", session.vehicle.getId(), reply.driving());
    }

    static void motion(ServerPlayer player, RVP_DriveLink.Confirm reply) {
        var session = SESSIONS.get(player);
        if (session != null && session.downlink != null && session.current(player)) session.downlink.request(reply);
    }

    /** 握手、收包和提交前均按实际实体重新检查，不靠客户端提供的 ID 选择载具。 */
    private boolean current(ServerPlayer player) {
        return player.connection.connection == main && player.connection.player == player && main.isConnected()
                && player.serverLevel() == level && vehicle.level() == level && player.isAlive() && !player.isSpectator()
                && player.getVehicle() == vehicle && vehicle.isAlive() && !vehicle.isDestroyed() && vehicle.getDriver() == player
                && (binding == null || binding.matches(vehicle) && !locked(vehicle));
    }

    /** 数据报只引用当前连接已确认的授权，不能指定其他玩家、座位或实体。 */
    private static RVP_DriveServer driver(ServerPlayer player, RVP_DriveLink link, long driving) {
        var session = SESSIONS.get(player);
        return session != null && session.bound && session.binding.uplink() && session.binding.driving() == driving
                && (link == null || session.link == link) && session.current(player)
                && session.vehicle.getDriverControlUnit().getOperator() == player ? session : null;
    }

    static boolean input(ServerPlayer player, RVP_DriveLink link, RVP_DriveDatagram.Command command) {
        var session = driver(player, link, command.driving());
        if (session == null) return false;
        // 与增强 TCP 共享采纳上界，迟到包不能覆盖新松键或延长断流计时。
        var input = command.input();
        if (!input.valid(session.latest, session.nowMs())) {
            if (TRACE) LOGGER.info("RVP_DRIVE reject seq={} latest={}", input.sequence(), session.latest);
            return false;
        }
        if (TRACE && RVP_DriveLink.LOCAL) LOGGER.info("RVP_DRIVE receive ms={} entity={} seq={} replaced={}",
                System.currentTimeMillis(), session.vehicle.getId(), input.sequence(), session.pending != null);
        session.queue(input, null, true);
        return true;
    }

    public static void action(ServerPlayer player, RVP_DriveLink link, RVP_DriveAction action) {
        var session = driver(player, link, action.driving());
        if (session == null) return;
        long now = session.nowMs();
        long last = Math.abs(session.actionResult);
        if (action.number() == last + 1) {
            boolean valid = action.sentMs() <= now && now - action.sentMs() < RVP_DriveGuard.TIMEOUT_MS;
            session.actionResult = valid ? action.number() : -action.number();
            // 原处理器保留换挡、起落架手动接管及各车种原有校验。重复事件只重发结果。
            if (valid) org.ywzj.vehicle.network.message.ClientVehicleAction.onClientMessageReceived(
                    action.message(session.vehicle.getId()), () -> session.context);
            if (TRACE) LOGGER.info("RVP_DRIVE action={} number={} result={} route={} entity={}",
                    action.type(), action.number(), session.actionResult, link == null ? "tcp" : "udp", session.vehicle.getId());
        } else if (action.number() != last) return;
        else if (TRACE) LOGGER.info("RVP_DRIVE duplicate_action={} entity={}", last, session.vehicle.getId());
        session.sync(player, now);
    }

    private boolean collect(byte[] bytes, SocketAddress source) {
        // 乱序的两路输入共用序号，旧报文不能延长保护时间。
        var input = wire.read(bytes, latest, nowMs());
        if (input == null) return false;
        queue(input, source, false);
        return true;
    }

    private void queue(RVP_DriveWire.Input input, SocketAddress source, boolean udp) {
        pending = input;
        latest = input.sequence();
        reply = source;
        datagram = udp;
    }

    private void sync(ServerPlayer player, long now) {
        RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Sync(wire.session, now, actionResult));
        lastSync = now;
    }

    /** 回执始终表示最新实际采纳的序号。待确认状态由 applied 与 through 的差表达，不缓存旧包。 */
    static final class Receipts {
        /** 正常 20 TPS 下，累计模式每两刻最多一次独立确认。 */
        private final int interval;
        /** 最近成功写出的采纳进度及其服务端刻，包含运动快照捎带的进度。 */
        private long through;
        private int tick;

        Receipts(boolean cumulative) {
            interval = cumulative ? 2 : 1;
        }

        boolean due(long applied, int now, boolean carried) {
            if (applied <= through) return false;
            if (carried) {
                sent(applied, now);
                return false;
            }
            return through == 0 || now - tick >= interval;
        }

        void sent(long applied, int now) {
            through = applied;
            tick = now;
        }
    }

    private void motionTick(ServerPlayer player) {
        downlink.tick(player, vehicle, applied);
        if (!route.equals("udp")) return;
        // 先让快照捎带。即使松键后没有下一次输入，到期也会确认最后一次采纳。
        int now = player.server.getTickCount();
        if (!receipts.due(applied, now, downlink.carries(applied)) || !link.applied(binding.driving(), applied)) return;
        receipts.sent(applied, now);
        if (TRACE && RVP_DriveLink.LOCAL) LOGGER.info("RVP_DRIVE ack ms={} entity={} generation={} tick={} seq={}",
                System.currentTimeMillis(), vehicle.getId(), binding.driving(), now, applied);
    }

    private long nowMs() {
        // 非零表示签发过校时样本，临时 UDP 端口保留原回环采样口径。
        return lastSync == 0 ? System.currentTimeMillis() : RVP_DriveClock.serverNow();
    }

    /** 驾驶关系必须仍属于这个玩家及本次座车。 */
    static boolean driving(ServerPlayer player) {
        var session = SESSIONS.get(player);
        return session != null && session.bound && session.current(player);
    }

    private static void sendProgress() {
        SESSIONS.forEach((player, session) -> {
            if (session.downlink != null && session.current(player))
                session.motionTick(player);
        });
    }

    /** 世界物理已完成，先发当前进度，再让 BFMC 在普通优先级写出本刻区块正文。 */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void sharedProgress(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && RVP_DriveLink.ENABLED && RVP_DriveLink.sharedEgress()
                && event.getServer().isDedicatedServer()) sendProgress();
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (!ENABLED || !event.getServer().isDedicatedServer()
                || (MODE == RVP_DriveWire.Mode.UDP_TEST && endpoint == null)) return;
        if (event.phase == TickEvent.Phase.END) {
            // 独立运行沿用原顺序，共享出口已在高优先级处理。
            if (RVP_DriveLink.ENABLED && !RVP_DriveLink.sharedEgress()) sendProgress();
            // 驾驶回执始终先于可丢弃的观察快照。
            if (RVP_DriveLink.ENABLED) {
                boolean observe = RVP_DriveLink.observerEnabled();
                for (var player : event.getServer().getPlayerList().getPlayers())
                    RVP_DriveLink.observe(player, observe);
            }
            return;
        }
        var players = event.getServer().getPlayerList().getPlayers();
        if (RVP_DriveLink.ENABLED) RVP_DriveLink.tick();
        for (var player : java.util.List.copyOf(SESSIONS.keySet())) {
            if (!players.contains(player)) remove(player, false);
        }
        if (channel != null) {
            try { receiveDatagrams(); }
            catch (IOException failure) {
                // UDP 故障不能撤销正在计时的输入保护，原序号仍可经试验 TCP 恢复。
                closeChannel();
                LOGGER.warn("RVP drive UDP receive failed, keeping signed TCP", failure);
            }
        }
        for (var player : players) {
            var session = SESSIONS.get(player);
            var connection = player.connection.connection;
            var link = RVP_DriveLink.ENABLED ? RVP_DriveLink.forPlayer(player) : null;
            if (!(connection.getRemoteAddress() instanceof InetSocketAddress address) || address.getAddress() == null
                    || (RVP_DriveLink.ENABLED ? link == null
                        : !allowsPeer(address.getAddress().isLoopbackAddress(), event.getServer().usesAuthentication(), connection.isEncrypted()))
                    || !connection.isConnected() || !player.isAlive() || player.isSpectator()
                    || !(player.getVehicle() instanceof AbstractVehicle vehicle)
                    || !vehicle.isAlive() || vehicle.isDestroyed() || vehicle.level() != player.level()
                    || vehicle.getDriver() != player || link != null && locked(vehicle)) {
                if (session != null) remove(player, true);
                continue;
            }
            if (session == null || session.link != link || !session.current(player)) {
                remove(player, true);
                SESSIONS.put(player, new RVP_DriveServer(player, vehicle, link));
            } else {
                session.advance(player);
            }
        }
    }

    private void trackChunk(ServerPlayer player, ChunkPos next) {
        if (Objects.equals(next, drivingChunk)) return;
        var chunks = level.getChunkSource();
        // 跨界先取得新位置的模拟票据，再交还旧位置；同一驾驶员最多持有一个中心。
        if (next != null) chunks.addRegionTicket(DRIVER, next, 2, player.getId());
        if (drivingChunk != null) chunks.removeRegionTicket(DRIVER, drivingChunk, 2, player.getId());
        drivingChunk = next;
    }

    private static boolean allowsPeer(boolean loopback, boolean authenticated, boolean encrypted) {
        // 纯 TCP 跨机要求认证专服及加密连接。只有回环 QA 可以离线运行。
        if (MODE == RVP_DriveWire.Mode.TCP_ONLY) return loopback || (authenticated && encrypted);
        return endpoint.getAddress().isLoopbackAddress() ? loopback : authenticated && encrypted;
    }

    private static void receiveDatagrams() throws IOException {
        // 全服每刻最多读 128 个包，不为未知会话分配帧或遍历在线玩家。
        for (int n = 0; n < 128; n++) {
            READ.clear();
            SocketAddress source = channel.receive(READ);
            if (source == null) break;
            if (drop || READ.position() != RVP_DriveWire.BYTES) continue;
            var session = ROUTES.get(READ.getLong(0));
            if (session != null && session.context != null) {
                session.collect(java.util.Arrays.copyOf(READ.array(), READ.position()), source);
            }
        }
    }

    private void advance(ServerPlayer player) {
        // 刻首使用专服实体位置，先于世界的实体更新范围判定。
        trackChunk(player, vehicle.chunkPosition());
        // 自动接管仍由已有 ControlUnitMixin 裁决，超时保护不得覆盖其输入。
        boolean locked = locked(vehicle);
        if (locked) guard.reset();
        var input = pending;
        pending = null;
        long now = nowMs();
        if (lastSync != 0 && now - lastSync >= 1000) {
            // 即使首个授权赶上积压，也允许后续采样恢复，不要求重新上车。
            sync(player, now);
        }
        if (replayInput(player, vehicle, context, input, now)) {
            if (!locked) applied = input.sequence();
            // 已在主路排队的时间必须计入超时，不能因旧消息刚到而再延长一个完整窗口。
            if (!locked) guard.accepted(System.nanoTime() - (now - input.sentMs()) * 1_000_000L);
            route = datagram || reply != null ? "udp" : "tcp";
            if (TRACE) LOGGER.info("RVP_DRIVE route={} seq={} sent={} applied={} flags={} locked={} entity={} generation={}",
                    route, applied, input.sentMs(), now, input.flags(), locked, vehicle.getId(), binding == null ? 0 : binding.driving());
            if (reply != null && channel != null) {
                try { channel.send(ByteBuffer.wrap(wire.ack(latest)), reply); }
                catch (IOException e) {
                    // 单个回包丢失按客户端进度超时处理，不中断其他驾驶员。
                    LOGGER.debug("RVP drive UDP reply failed", e);
                }
            }
        } else if (!locked && guard.tick(vehicle, System.nanoTime())) {
            if (TRACE) LOGGER.info("RVP_DRIVE timeout seq={} at={} entity={} neutral={}", latest, now, vehicle.getId(),
                    !vehicle.getDriverControlUnit().forward && !vehicle.getDriverControlUnit().backward && !vehicle.getDriverControlUnit().left && !vehicle.getDriverControlUnit().right);
        }
    }

    public static boolean locked(AbstractVehicle vehicle) {
        // 原通道和试验通道必须共用同一组接管条件。
        return RVP_UavLoiterManager.isControlLocked(vehicle.getUUID())
                || RVP_HeliDockManager.isControlLocked(vehicle.getUUID())
                || RVP_FlightTickService.isControlLocked(vehicle)
                || org.ywzj.rvp.ecm.RVP_UavJamManager.isJammed(vehicle);
    }

    /** 仅在服务端已认领的连接及原驾驶乘位仍然有效时，经本体按现乘位重放。 */
    private static boolean replayInput(ServerPlayer player, AbstractVehicle vehicle, NetworkEvent.Context context,
                                       RVP_DriveWire.Input input, long now) {
        if (input == null || !input.fresh(now) || context == null || context.getSender() != player
                || player.getVehicle() != vehicle || vehicle.getDriverControlUnit().getOperator() != player
                || player.connection.connection != context.getNetworkManager() || discardOriginal(context)) {
            return false;
        }
        ControlUnit.onClientMessageReceived(message(vehicle, input), () -> context);
        return true;
    }

    private static ClientVehicleMoveControl message(AbstractVehicle vehicle, RVP_DriveWire.Input input) {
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
        session.trackChunk(player, null);
        ROUTES.remove(session.wire.session);
        if (session.binding != null) LOGGER.info("RVP_LINK event=unbind entity={} generation={}",
                session.binding.entity(), session.binding.driving());
        if (revoke && player.connection.connection == session.main && session.main.isConnected()) {
            // 主连接按序通知离座，重上同一辆车也会生成独立密钥。
            RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new Offer(session.vehicle.getUUID(), 0, 0, new byte[32], null));
        }
        // 原连接在撤权通知之后恢复完整运动，同车其他玩家始终接收原始广播。
        if (session.downlink != null) session.downlink.revoke(session.main, player, session.vehicle);
    }

    @SubscribeEvent public static void dismount(EntityMountEvent event) {
        if (ENABLED && event.isDismounting() && event.getEntityMounting() instanceof ServerPlayer player)
            remove(player, true);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (ENABLED && event.getEntity() instanceof ServerPlayer player) {
            remove(player, false);
            RVP_DriveLink.close(player.connection.connection);
        }
    }

    private static void closeChannel() {
        if (channel == null) return;
        try { channel.close(); }
        catch (IOException e) { LOGGER.warn("Cannot close drive test socket", e); }
        channel = null;
    }

    @SubscribeEvent public static void stop(ServerStoppingEvent event) {
        SESSIONS.forEach((player, session) -> session.trackChunk(player, null));
        RVP_DriveLink.stop();
        closeChannel();
        SESSIONS.clear();
        ROUTES.clear();
        endpoint = null;
        drop = false;
    }
}
