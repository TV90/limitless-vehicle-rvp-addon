package org.ywzj.rvp.drive;

import com.google.common.net.InetAddresses;
import com.mojang.logging.LogUtils;
import net.minecraft.network.Connection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import org.slf4j.Logger;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import javax.crypto.AEADBadTagException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

import static org.ywzj.rvp.drive.RVP_DriveDatagram.Kind;

/** 专服主线程拥有的玩家通路。控制报文与自车运动共用经过双向认证的端点。 */
public final class RVP_DriveLink {
    /** 服务器主线程按物理连接申请本次数据报，独立采纳回执与影子帧分开准入。 */
    @FunctionalInterface
    public interface Egress {
        boolean admit(Connection main, int bytes, int motionTicks, boolean receipt, boolean observer);
    }
    /** BFMC 可选共享出口。独立运行时沿用本地发送节奏。 */
    private static Egress egress;

    public static void setEgress(Egress budget) { egress = budget; }

    static boolean sharedEgress() { return egress != null; }

    /** 纯 TCP、历史隔离对照与正式通路互斥，不同时开两个端口。 */
    static final boolean ENABLED = Boolean.getBoolean("rvp.driveUdp")
            && !Boolean.getBoolean("rvp.driveTcp") && !Boolean.getBoolean("rvp.driveTest");
    /** 仅限显式指定的回环测试，不由登录模式或 frpc 来源决定。 */
    public static final boolean LOCAL = Boolean.getBoolean("rvp.driveLocalQA");
    /** 从最后一次通过认证的往返计时，独立于驾驶输入超时。 */
    public static final long TIMEOUT = 1_500_000_000L;
    /** 每名玩家只占一个路由，重生不改变物理连接身份。 */
    private static final Map<Connection, RVP_DriveLink> LINKS = new IdentityHashMap<>();
    /** 先做常数时间查找，再由该连接的身份密钥验证。 */
    private static final Map<Long, RVP_DriveLink> ROUTES = new HashMap<>();
    /** 每次登录产生新的通路密钥和挑战值。 */
    private static final SecureRandom RANDOM = new SecureRandom();
    /** 只记录状态，不输出分派号、挑战值和密钥。 */
    private static final Logger LOG = LogUtils.getLogger();
    /** 读取时多留一字节，截断超长报文也不能通过长度校验。 */
    private static final ByteBuffer READ = ByteBuffer.allocate(RVP_DriveDatagram.INPUT_SIZE + 1);
    /** 仅属于当前专服。 */
    private static DatagramChannel channel;
    /** 空字符串表示客户端所连接的游戏地址。 */
    private static String publicHost;
    /** 零表示客户端实际连接的游戏端口，允许内外两段端口不同。 */
    private static int publicPort;

    /** 可靠连接。 */
    private final Connection main;
    /** 登录玩家，重生替换玩家对象时继续核对。 */
    private final UUID playerId;
    /** 按登录分派，协商期间也保留该编号。 */
    private final long id;
    /** 登录密钥只用于当前连接，协商失败时保持本体 TCP。 */
    RVP_DriveKeys keys;
    /** 同一主连接完成协商后才允许签发驾驶凭证，换车不重置防重放状态。 */
    private RVP_DriveDatagram wire;
    /** 客户端接受公布目标后才能接收该会话的数据报。 */
    private boolean enabled;
    /** 同一玩家每次签发的身份独立，序号不从数据报序号推导。 */
    private long serial;
    /** 同一驾驶关系上次成功写出的载具刻，限频丢弃不刷新。 */
    private int lastMotionTick;
    /** 已验证的回程地址。 */
    private SocketAddress peer;
    /** 最后一次有效上行的单调时刻。 */
    private long lastUp;
    /** 待验证端点、一次性挑战和有效期起点。 */
    private SocketAddress candidate;
    private long challenge, challengedAt;
    /** 控制帧只处理最新进度，不能用迟到的心跳回滚地址。 */
    private long lastControl;
    /** 同一分派号的单刻验签预算。 */
    private int attempts;

    /** 主连接私发，端口为零时按实际 TCP 目的端口探测。 */
    public record Welcome(long id, UUID player, String host, int port, byte[] publicKey) {}
    /** 沿原连接返回客户端临时公钥和地址策略结果。 */
    public record Accept(long link, boolean udp, byte[] publicKey) {}
    /** 观察就绪必须原样匹配当前签发的三种独立身份。 */
    public record Confirm(long link, Signal signal, long driving, long tracking, long motion) {}
    /** 只作用于精确匹配的自车关系。 */
    public enum Signal {
        BOUND, LOST, TAKEOVER, FALLBACK, CORRECT, RATE_20, RATE_10, RATE_5;

        /** 只允许选择三档物理刻间隔，其他确认不调速。 */
        public int motionTicks() {
            return switch (this) {
                case RATE_20 -> 1;
                case RATE_10 -> 2;
                case RATE_5 -> 4;
                default -> 0;
            };
        }
    }
    /** 驾驶席为 0，独立观察关系没有驾驶代次和输入权。初始来源为可靠 TCP。 */
    public record Binding(long link, ResourceLocation dimension, UUID vehicle, int entity, int seat,
                          long driving, long tracking, long motion, long baseline, boolean uplink) {
        public boolean matches(Confirm reply) {
            return link == reply.link && driving == reply.driving && tracking == reply.tracking && motion == reply.motion;
        }

        public boolean observer() { return seat == -1 && driving == 0 && !uplink; }

        public boolean matches(AbstractVehicle car) {
            return car.getId() == entity && vehicle.equals(car.getUUID())
                    && dimension.equals(car.level().dimension().location()) && (seat == 0 || observer());
        }
    }

    /** 与监听通道同生命周期。独立运行或未设置时沿用三辆。 */
    private static int observerLimit = RVP_ObserverMotion.DEFAULT_LIMIT;

    /** 服务端主线程更新，下一次选车先撤销再补位，不影响自车绑定。 */
    public static void setObserverLimit(int limit) {
        if (limit < 0 || limit > RVP_ObserverMotion.MAX_LIMIT) throw new IllegalArgumentException("observer limit");
        observerLimit = limit;
    }

    public static boolean observerEnabled() {
        return channel != null && Boolean.getBoolean("rvp.observerUdp")
                && Boolean.parseBoolean(System.getProperty("rvp.driveDownlink", "true"));
    }

    /** 查询时只统计客户端已确认实体就绪的关系，不把等待确认的通知算作实收。 */
    public static java.util.IntSummaryStatistics observerCounts() {
        var counts = new java.util.IntSummaryStatistics();
        for (var link : LINKS.values()) {
            int bound = 0;
            for (var watch : link.observations) if (watch.bound()) bound++;
            counts.accept(bound);
        }
        return counts;
    }

    static void start(MinecraftServer server) {
        try {
            String bind = System.getProperty("rvp.driveBind", LOCAL ? "127.0.0.1" : server.getLocalIp());
            InetAddress address = bind.isBlank() ? null : InetAddresses.forString(bind);
            int port = Integer.parseInt(System.getProperty("rvp.drivePort", Integer.toString(server.getPort())));
            publicHost = System.getProperty("rvp.drivePublicHost", "");
            publicPort = Integer.parseInt(System.getProperty("rvp.drivePublicPort", "0"));
            if (port < 0 || port > 65535 || publicPort < 0 || publicPort > 65535 || port == 0 && !LOCAL
                    || LOCAL && (address == null || !address.isLoopbackAddress())
                    || address != null && address.isMulticastAddress()
                    || !publicHost.isEmpty() && !validTarget(InetAddresses.forString(publicHost), LOCAL))
                throw new IllegalArgumentException("invalid drive endpoint");
            channel = DatagramChannel.open();
            channel.configureBlocking(false);
            channel.bind(new InetSocketAddress(address, port));
            int bound = ((InetSocketAddress) channel.getLocalAddress()).getPort();
            if (LOCAL && port == 0 && publicPort == 0) publicPort = bound;
            LOG.info("RVP_LINK event=listening localPort={} publicPort={} localQA={}", bound, publicPort, LOCAL);
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            stop();
            LOG.warn("RVP_LINK event=fallback reason=configuration_or_bind type={}", e.getClass().getSimpleName());
        }
    }

    public static boolean validTarget(InetAddress target, boolean local) {
        return !target.isMulticastAddress() && !target.isAnyLocalAddress() && !target.isLinkLocalAddress()
                && (local ? target.isLoopbackAddress() : !target.isLoopbackAddress() && !target.isSiteLocalAddress());
    }

    private RVP_DriveLink(ServerPlayer player) {
        main = player.connection.connection;
        playerId = player.getUUID();
        long candidateId;
        do { candidateId = RANDOM.nextLong(); } while (candidateId == 0 || ROUTES.containsKey(candidateId));
        id = candidateId;
        ROUTES.put(id, this);
        try {
            keys = new RVP_DriveKeys();
        } catch (GeneralSecurityException failure) {
            LOG.warn("RVP_LINK event=fallback reason=key_generation");
            return;
        }
        // 只向该登录连接签发通路，步兵阶段也可提前验证地址。
        RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new Welcome(id, playerId, publicHost, publicPort, keys.publicKey()));
        LOG.info("RVP_LINK event=offer");
    }

    static RVP_DriveLink forPlayer(ServerPlayer player) {
        var main = player.connection.connection;
        if (!main.isConnected() || player.connection.player != player
                || !(main.getRemoteAddress() instanceof InetSocketAddress peer) || peer.getAddress() == null
                || LOCAL && !peer.getAddress().isLoopbackAddress()) return null;
        if (channel == null) {
            var previous = LINKS.get(main);
            return previous != null && previous.wire != null && previous.playerId.equals(player.getUUID()) ? previous : null;
        }
        var link = LINKS.computeIfAbsent(main, ignored -> new RVP_DriveLink(player));
        if (!link.playerId.equals(player.getUUID()) || link.wire != null && link.wire.expiring()) {
            if (link.playerId.equals(player.getUUID())) link.clearObservation(player);
            close(main);
            return null;
        }
        return link.wire != null ? link : null;
    }

    private static RVP_DriveLink current(NetworkEvent.Context context, long id) {
        var sender = context.getSender();
        var link = LINKS.get(context.getNetworkManager());
        if (link == null || sender == null || sender.connection.connection != link.main
                || sender.connection.player != sender || !link.playerId.equals(sender.getUUID())
                || id != link.id || !link.main.isConnected()) return null;
        return link;
    }

    public static void accept(NetworkEvent.Context context, Accept reply) {
        // 每次登录最多协商一次，重复回执不能改密钥、重置序号或反复触发公钥计算。
        var link = current(context, reply.link);
        if (link == null || link.wire != null || link.keys == null) return;
        try {
            link.wire = link.keys.agree(link.id, reply.publicKey, true);
            link.enabled = reply.udp;
            LOG.info("RVP_LINK event=confirmed udp={}", link.enabled);
        } catch (GeneralSecurityException failure) {
            link.keys = null;
            LOG.warn("RVP_LINK event=fallback reason=key_agreement");
        }
    }

    public static void confirm(NetworkEvent.Context context, Confirm reply) {
        var link = current(context, reply.link);
        if (link == null || link.wire == null) return;
        var sender = context.getSender();
        if (reply.driving == 0) {
            link.observations.removeIf(watch -> {
                if (watch.confirm(link, reply)) return false;
                watch.close(sender);
                link.nextObservation = sender.server.getTickCount() + 20;
                return true;
            });
        } else if (reply.driving > 0 && (reply.signal == Signal.BOUND || reply.signal == Signal.LOST)) {
            // 观察回执不能提升驾驶权限或改变通路。
            RVP_DriveServer.bound(sender, reply, context);
        } else if (link.enabled && (reply.signal == Signal.TAKEOVER
                || reply.signal == Signal.FALLBACK || reply.signal == Signal.CORRECT || reply.signal.motionTicks() != 0)) {
            RVP_DriveServer.motion(sender, reply);
        }
    }

    /** 活动观察关系不写入驾驶会话表，认证、收包序号和端点属于当前登录。 */
    private final ArrayList<RVP_ObserverMotion> observations = new ArrayList<>();
    /** 没有可用车辆或客户端尚未就绪时降低筛选频率。 */
    private int nextObservation;

    static void observe(ServerPlayer player, boolean enabled) {
        var link = LINKS.get(player.connection.connection);
        if (link == null || !link.main.isConnected() || player.connection.player != player
                || !link.playerId.equals(player.getUUID())) return;
        // 先撤销离开跟踪范围或换座的旧关系，任何时候驾驶员都优先。
        boolean available = enabled && observerLimit > 0 && link.canSendMotion() && player.isAlive() && !player.isSpectator();
        if (!available) {
            if (!link.observations.isEmpty()) link.clearObservation(player);
            return;
        }
        link.observations.removeIf(watch -> {
            if (watch.current(player)) return false;
            watch.close(player);
            return true;
        });
        int tick = player.server.getTickCount();
        if (tick >= link.nextObservation) {
            link.nextObservation = tick + 5;
            link.select(player);
        }
        for (var watch : link.observations) watch.advance(player);
    }

    private void select(ServerPlayer player) {
        var cars = RVP_ObserverMotion.select(player, observations, observerLimit);
        // 先撤销再建立，可靠通知在同一连接内不突破观察上限。
        observations.removeIf(watch -> {
            if (cars.contains(watch.vehicle())) return false;
            watch.close(player);
            return true;
        });
        for (var car : cars) {
            if (observations.stream().anyMatch(v -> v.vehicle() == car)) continue;
            var b = new Binding(id, car.level().dimension().location(), car.getUUID(), car.getId(),
                    -1, 0, ++serial, ++serial, car.tickCount, false);
            observations.add(new RVP_ObserverMotion(player, car, b));
        }
        observations.sort(java.util.Comparator.comparingInt(v -> cars.indexOf(v.vehicle())));
    }

    private void clearObservation(ServerPlayer player) {
        for (var watch : observations) watch.close(player);
        observations.clear();
    }

    private RVP_DriveSnapshot paired(ServerPlayer player) {
        // 把唯一的捎带机会让给当前最高优先级且已经到期的观察者。
        for (var watch : observations) {
            var frame = watch.paired(player);
            if (frame != null) return frame;
        }
        return null;
    }

    long nextMotion() { return ++serial; }

    boolean canSendMotion() {
        return channel != null && enabled && peer != null && !wire.expiring() && main.isConnected();
    }

    private boolean admit(int bytes, int ticks, boolean receipt, boolean observer) {
        // 仅按应用可见的 UDP/IP 封装计费，代理内段开销单独实测。
        int headers = peer instanceof InetSocketAddress addr && addr.getAddress() instanceof java.net.Inet6Address ? 48 : 28;
        return egress == null || egress.admit(main, bytes + headers, ticks, receipt, observer);
    }

    boolean admitMotion(int tick, boolean active, int observerPeriod) {
        // 已接管观察用 0 表示续发，避免第二档暂停时把省下的运动再次压回 TCP。
        if (observerPeriod > 0) return admit(RVP_DriveDatagram.MOTION_SIZE, active ? 0 : observerPeriod, false, true);
        return admit(RVP_DriveDatagram.MOTION_SIZE, active ? Math.max(1, tick - lastMotionTick) : 0, false, false);
    }

    /** 头部已由自车准入，只向普通额度申请邻车正文。 */
    boolean admitPaired() {
        return egress == null || egress.admit(main, RVP_DriveSnapshot.BYTES, 0, false, true);
    }

    boolean sendMotion(ServerPlayer player, RVP_DriveSnapshot sample, boolean observer) {
        if (!canSendMotion()) return false;
        try {
            // 自车已经获得发送机会。没有可用邻车时仍立即单发。
            var side = observer || observations.isEmpty() || !Boolean.getBoolean("rvp.observerUdp")
                    ? null : paired(player);
            var packet = side == null ? wire.sealMotion(sample) : wire.sealPair(sample, side);
            int size = packet.remaining();
            if (channel.send(packet, peer) != size) return false;
            if (side != null && Boolean.getBoolean("rvp.driveTrace"))
                LOG.info("RVP_MOTION event=pair ms={} entity={} tick={} observed={} observedTick={}",
                        System.currentTimeMillis(), sample.entity(), sample.tick(), side.entity(), side.tick());
            if (!observer) lastMotionTick = sample.tick();
            return true;
        } catch (IOException | GeneralSecurityException failure) {
            LOG.debug("RVP_LINK event=fallback reason=motion_write");
            peer = null;
            return false;
        }
    }

    Binding grant(AbstractVehicle car) {
        return new Binding(id, car.level().dimension().location(), car.getUUID(), car.getId(),
                0, ++serial, ++serial, ++serial, car.tickCount,
                enabled && Boolean.parseBoolean(System.getProperty("rvp.driveUplink", "true")));
    }

    /** 运动未捎带进度时才需要独立回执。写失败不会重放已经采纳的输入。 */
    boolean applied(long driving, long sequence) {
        if (!canSendMotion() || !admit(RVP_DriveDatagram.APPLIED_SIZE, 0, true, false)) return false;
        try {
            return channel.send(wire.sealApplied(driving, sequence), peer) == RVP_DriveDatagram.APPLIED_SIZE;
        } catch (IOException | GeneralSecurityException failure) {
            LOG.debug("RVP_LINK event=fallback reason=input_ack");
            peer = null;
            return false;
        }
    }

    static void tick() {
        for (var it = LINKS.values().iterator(); it.hasNext();) {
            var link = it.next();
            if (!link.main.isConnected()) {
                it.remove();
                ROUTES.remove(link.id);
                LOG.info("RVP_LINK event=closed");
            }
        }
        if (channel == null) return;
        long now = System.nanoTime();
        for (var link : LINKS.values()) {
            link.attempts = 0;
            if (link.peer != null && now - link.lastUp >= TIMEOUT) {
                link.peer = null;
                LOG.info("RVP_LINK event=timeout direction=up fallback=tcp");
            }
        }
        try {
            // 未知分派号不分配会话。主线程每刻最多 128 个包、每连接至多 8 次认证。
            for (int i = 0; i < 128; i++) {
                READ.clear();
                var from = channel.receive(READ);
                if (from == null) break;
                if (READ.position() != RVP_DriveDatagram.SIZE && READ.position() != RVP_DriveDatagram.INPUT_SIZE
                        && READ.position() != RVP_DriveDatagram.ACTION_SIZE) continue;
                var link = ROUTES.get(READ.getLong(0));
                if (link == null) {
                    if (i == 0 && LOCAL && Boolean.getBoolean("rvp.driveTrace")) LOG.info("RVP_LINK event=reject_unknown");
                    continue;
                }
                if (link.enabled && link.main.isConnected() && ++link.attempts <= 8
                        && (!LOCAL || ((InetSocketAddress) from).getAddress().isLoopbackAddress()))
                    link.receive(from, now);
            }
        } catch (IOException e) {
            LOG.warn("RVP_LINK event=fallback reason=socket");
            // 数据报监听损坏时保留已确认的 TCP 关系与连续输入序号。
            closeChannel();
        }
    }

    private void receive(SocketAddress from, long now) {
        try {
            if (READ.position() != RVP_DriveDatagram.SIZE) {
                // 业务包不能更换地址、签发授权或绕过回程挑战。玩家始终从当前主连接取得。
                if (!from.equals(peer) || !(main.getPacketListener() instanceof net.minecraft.server.network.ServerGamePacketListenerImpl listener))
                    return;
                if (READ.position() == RVP_DriveDatagram.INPUT_SIZE) {
                    var command = wire.openInput(READ.flip());
                    if (command != null) {
                        // 合法新输入也证明原端点仍在上行。不能只按半秒一次的探测认定失联。
                        if (RVP_DriveServer.input(listener.player, this, command)) lastUp = now;
                    }
                    else if (LOCAL && Boolean.getBoolean("rvp.driveTrace")) LOG.info("RVP_LINK event=reject_input_replay");
                } else {
                    var action = wire.openAction(READ.flip());
                    if (action != null) RVP_DriveServer.action(listener.player, this, action);
                    else if (LOCAL && Boolean.getBoolean("rvp.driveTrace")) LOG.info("RVP_LINK event=reject_action_replay");
                }
                return;
            }
            var frame = wire.open(READ.flip());
            if (frame == null || frame.sequence() <= lastControl) {
                if (LOCAL && Boolean.getBoolean("rvp.driveTrace")) LOG.info("RVP_LINK event=reject_replay");
                return;
            }
            lastControl = frame.sequence();
            if (frame.kind() == Kind.PING && !from.equals(peer)) {
                if (!from.equals(candidate) || now - challengedAt >= TIMEOUT) {
                    candidate = from;
                    challengedAt = now;
                    challenge = RANDOM.nextLong();
                    LOG.info("RVP_LINK event=revalidate");
                }
                channel.send(wire.seal(Kind.CHALLENGE, challenge), from);
                return;
            }
            if (frame.kind() == Kind.PROOF) {
                if (!from.equals(candidate) || now - challengedAt >= TIMEOUT || frame.value() != challenge) return;
                peer = candidate;
                candidate = null;
                LOG.info("RVP_LINK event=ready direction=up");
            }
            lastUp = now;
            channel.send(wire.seal(Kind.READY, frame.sequence()), peer);
        } catch (AEADBadTagException | IllegalArgumentException bad) {
            if (LOCAL && Boolean.getBoolean("rvp.driveTrace")) LOG.info("RVP_LINK event=reject_auth");
        } catch (IOException | GeneralSecurityException e) {
            // 单个不可达回程不影响共用同一端口的其他玩家。
            peer = null;
            LOG.debug("RVP_LINK event=fallback reason=datagram");
        }
    }

    static void close(Connection main) {
        var link = LINKS.remove(main);
        if (link != null) {
            ROUTES.remove(link.id);
            LOG.info("RVP_LINK event=closed");
        }
    }

    private static void closeChannel() {
        if (channel != null) {
            try { channel.close(); } catch (IOException ignored) {}
            channel = null;
        }
    }

    static void stop() {
        observerLimit = RVP_ObserverMotion.DEFAULT_LIMIT;
        closeChannel();
        LINKS.clear();
        ROUTES.clear();
    }
}
