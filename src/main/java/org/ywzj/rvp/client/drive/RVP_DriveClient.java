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
import org.ywzj.rvp.drive.RVP_DriveAction;
import org.ywzj.rvp.drive.RVP_DriveSnapshot;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.vehicle.all.AllKeys;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.control.ControlUnit;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.util.UUID;

/** 通过原版主连接维持本机乘员观察中心，按已确认的驾驶授权分别处理输入和运动下行。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_DriveClient {
    /** 独立于试验通道，客户端可关闭补发以对照原版行为。 */
    private static final boolean PASSENGER_VIEW = Boolean.parseBoolean(System.getProperty("rvp.passengerView", "true"));
    /** 只跟踪本机玩家与当前乘坐的载具。 */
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
    /** 正式通路仅复用登录时钟，车辆、输入序号和观察关系仍逐次签发。 */
    private final RVP_DriveClock clock;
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
    /** 正式输入的进度与快照接管、心跳及旧试验完全独立。 */
    private final Uplink uplink = new Uplink();
    /** 只有本刻已经正常发送过驾驶输入，才允许在下一刻前提前交一次方向键变化。 */
    private RVP_DriveWire.Input edgeBase;
    /** 单次操作独立编号，只有队首可以走 UDP。后续事件排在原事件的可靠补交之后。 */
    private long actionNumber, actionAck, actionStart;
    private RVP_DriveAction unconfirmed;

    private RVP_DriveClient(Connection connection, InetSocketAddress peer, RVP_DriveServer.Offer offer) {
        main = connection;
        binding = offer.binding();
        vehicle = offer.vehicle();
        endpoint = offer.port() == 0 ? null : new InetSocketAddress(peer.getAddress(), offer.port());
        // 以当前主连接签发的专服时间为准，跨机器时不依赖两台主机的系统时间一致。
        clock = binding == null ? new RVP_DriveClock() : link.clock;
        long now = System.nanoTime();
        clock.sync(offer.stamp(), now);
        if (binding != null && RVP_DriveLink.LOCAL && Boolean.getBoolean("rvp.driveTrace"))
            LogUtils.getLogger().info("RVP_DRIVE clock entity={} leadMs={}", binding.entity(), clock.estimate(now) - offer.stamp());
        // 正式通路按登录密钥和本次授权的随机数派生签名密钥。
        wire = binding == null ? new RVP_DriveWire(offer.key()) : link.keys.driving(offer.key());
    }

    public static void welcome(Connection connection, RVP_DriveLink.Welcome offer) {
        var mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.getConnection().getConnection() != connection
                || mc.player == null || !mc.player.getUUID().equals(offer.player()) || offer.id() == 0
                || !(connection.getRemoteAddress() instanceof InetSocketAddress peer) || peer.getAddress() == null
                || RVP_DriveLink.LOCAL && !peer.getAddress().isLoopbackAddress()) return;
        if (link != null && link.main == connection && link.wire.id == offer.id()) return;
        disconnect();
        try {
            // 仅在当前登录连接完成密钥协商，失败时不接管本体输入。
            link = new RVP_DriveClientLink(connection, peer, offer);
        } catch (java.security.GeneralSecurityException failure) {
            LogUtils.getLogger().warn("RVP_LINK event=fallback reason=key_agreement");
        }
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
            long number = Math.abs(sample.action());
            if (number > active.actionAck && number <= active.actionNumber) {
                active.actionAck = number;
                if (active.unconfirmed != null && active.unconfirmed.number() <= number) active.unconfirmed = null;
                if (Boolean.getBoolean("rvp.driveTrace")) LogUtils.getLogger().info("RVP_DRIVE confirmed_action={}", sample.action());
            }
        }
    }

    /** 同一物理登录内以跟踪代次区分观察，不能按可复用的实体编号接管。 */
    private static final java.util.Map<Long, RVP_MotionClient> observers = new java.util.HashMap<>();

    public static void observation(Connection connection, org.ywzj.rvp.drive.RVP_ObserverMotion.Notice notice) {
        var b = notice.binding();
        if (link == null || link.main != connection || link.wire.id != b.link() || !b.observer()) return;
        if (!notice.open()) {
            var old = observers.remove(b.tracking());
            if (old != null) old.close();
            return;
        }
        if (observers.containsKey(b.tracking())) return;
        // 收到目标时只认本地现有实体及已安装地形，缺失时保留普通同步。
        var game = Minecraft.getInstance();
        boolean ready = false;
        if (observers.size() < org.ywzj.rvp.drive.RVP_ObserverMotion.MAX_LIMIT
                && game.level != null && game.level.getEntity(b.entity()) instanceof AbstractVehicle car
                && b.matches(car) && game.player != null && car.getDriver() != game.player
                && org.ywzj.rvp.client.hitl.RVP_ClientHitlRemoteView.nativeChunk(game.level,
                        car.chunkPosition().x, car.chunkPosition().z) != null) {
            link.clock.sync(notice.stamp(), System.nanoTime());
            observers.put(b.tracking(), new RVP_MotionClient(connection, car, b, link.clock));
            ready = true;
        }
        RVP_Network.CHANNEL.sendToServer(new RVP_DriveLink.Confirm(b.link(),
                ready ? RVP_DriveLink.Signal.BOUND : RVP_DriveLink.Signal.LOST, 0, b.tracking(), b.motion()));
    }

    static void receivePair(RVP_DriveClient driver, org.ywzj.rvp.drive.RVP_DriveDatagram.Pair pair, long now) {
        // 两个绑定独立换代。离开邻车范围时仍可使用自车，观察帧不得进入输入确认。
        if (driver != null) driver.motion(pair.self(), now);
        var observer = observers.get(pair.observed().tracking());
        if (observer != null) observer.receive(pair.observed(), now);
    }

    static void receiveMotion(RVP_DriveClient driver, RVP_DriveSnapshot sample, long now) {
        // 观察包不能刷新驾驶员的输入回执。
        if (sample == null) return;
        var observer = observers.get(sample.tracking());
        if (observer != null) observer.receive(sample, now);
        else if (driver != null) driver.motion(sample, now);
    }

    public static void motionRoute(Connection connection, org.ywzj.rvp.drive.RVP_MotionRoute marker) {
        var observer = observers.get(marker.state().tracking());
        if (observer != null && link != null && link.main == connection) {
            observer.route(marker);
            return;
        }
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
        observers.values().forEach(RVP_MotionClient::close);
        observers.clear();
        clear();
        if (link != null) {
            link.close();
            link = null;
            LogUtils.getLogger().info("RVP_LINK event=closed");
        }
    }

    // 本体在普通优先级的 START 采样。先读本刻已到的回执，避免用上一刻的进度判断断流。
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void linkTick(TickEvent.ClientTickEvent event) {
        if (link == null) return;
        var game = Minecraft.getInstance();
        if (!link.main.isConnected() || game.getConnection() == null || game.getConnection().getConnection() != link.main) {
            disconnect();
            return;
        }
        if (event.phase == TickEvent.Phase.START) {
            if (active != null) active.edgeBase = null;
            var receiver = active == null ? null : active.motion;
            link.tick(active);
            for (var it = observers.values().iterator(); it.hasNext();) {
                var observer = it.next();
                if (observer.current()) observer.tick(System.nanoTime(), link);
                else {
                    observer.lost();
                    it.remove();
                }
            }
            if (receiver != null) {
                long now = System.nanoTime();
                receiver.tick(now, link);
                if (active.unconfirmed != null && now - active.actionStart >= 150_000_000L) active.retryAction();
            }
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
        if (!udp && active != null && active.binding == null) active.close();
    }

    public static String route() {
        return active != null && (active.channel != null || active.uplink.sending) ? "udp" : "tcp";
    }

    @SubscribeEvent
    public static void passengerView(TickEvent.ClientTickEvent event) {
        if (!PASSENGER_VIEW || event.phase != TickEvent.Phase.END) return;
        var game = Minecraft.getInstance();
        var player = game.player;
        // 所有座位都依赖载具更新乘客刻，同车换座时保留采样基线。
        if (player == null || !(player.getVehicle() instanceof AbstractVehicle vehicle)
                || game.isPaused() || game.level == null || game.level != player.level() || game.level != vehicle.level()
                || player.connection != game.getConnection() || !player.connection.getConnection().isConnected()
                || !player.isAlive() || player.isSpectator() || !vehicle.isAlive()
                || vehicle.isDestroyed()) {
            view.clear();
            return;
        }
        if (!view.stalled(player, vehicle, player.tickCount, vehicle.tickCount)) return;
        // ClientLevel.hasChunk 恒真。载具失去客户端刻时乘客也会停更，只查真实缓存，不创建空区块。
        var chunks = game.level.getChunkSource();
        var body = player.chunkPosition();
        var mount = vehicle.chunkPosition();
        if (chunks.getChunk(body.x, body.z, false) != null && chunks.getChunk(mount.x, mount.z, false) != null) return;
        // 缺块时根实体退出客户端刻列表，TCP 和 UDP 仍可写入本体的插值目标。
        // 只推进已有目标，不模拟飞行、碰撞或武器，也不为远景创建区块。
        if (view.mountStopped && game.level.getEntity(vehicle.getId()) == vehicle
                && vehicle instanceof MountInterpolation interpolation) {
            vehicle.setOldPosAndRot();
            player.setOldPosAndRot();
            interpolation.ywzj_rvp$advanceMountPose();
            vehicle.positionRider(player);
        }
        // 服务端仍按实际乘坐位置和传送确认更新观察中心。
        player.connection.send(new ServerboundMovePlayerPacket.Rot(player.getYRot(), player.getXRot(), player.onGround()));
        if (!view.reported) {
            view.reported = true;
            LogUtils.getLogger().info("RVP_DRIVE passenger_view=missing_chunk entity={} mountStopped={}",
                    vehicle.getId(), view.mountStopped);
        }
    }

    /** 客户端本体载具只暴露一次网络插值，不执行完整实体刻。 */
    public interface MountInterpolation {
        void ywzj_rvp$advanceMountPose();
    }

    /** 只比较对象身份，重生和换车时即使实体编号与玩家刻相同也须重新采样。 */
    static final class PassengerView {
        /** 上一刻本机乘员实例。 */
        private Object rider;
        /** 上一刻坐骑实例。 */
        private Object mount;
        /** 上次采样的玩家刻。 */
        private int tick;
        /** 上次采样的载具刻，用于排除乘员停更但载具仍正常推进的情况。 */
        private int mountTick;
        /** 同一对乘员和载具是否均未推进。 */
        boolean mountStopped;
        /** 同一次停更期间只记录首次实际补发。 */
        private boolean reported;

        boolean stalled(Object player, Object vehicle, int currentTick, int currentMountTick) {
            boolean sameRide = rider == player && mount == vehicle;
            boolean stopped = sameRide && tick == currentTick;
            mountStopped = stopped && mountTick == currentMountTick;
            if (!stopped) reported = false;
            rider = player;
            mount = vehicle;
            tick = currentTick;
            mountTick = currentMountTick;
            return stopped;
        }

        void clear() {
            rider = null;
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

    /** 本体只在刻首采样。帧间按下或松开若等到下刻，可能再错过一次专服取包。 */
    @SubscribeEvent
    public static void movementEdge(TickEvent.RenderTickEvent event) {
        var driver = active;
        if (event.phase != TickEvent.Phase.START || driver == null || driver.edgeBase == null) return;
        var game = Minecraft.getInstance();
        var local = LocalVehiclePlayer.instance;
        if (game.screen != null || game.isPaused() || local == null || local.lostControl
                || local.vehicle != driver.observed || AllKeys.LEAVE_VEHICLE.isDown() || AllKeys.CHANGE_SEAT.isDown()) return;
        var base = driver.edgeBase;
        // 仅更新移动键。两轴、姿态保持和功能键沿用本体本刻的采样，不重入射击或换座逻辑。
        int keys = (AllKeys.FORWARD.isDown() ? 1 : 0) | (AllKeys.BACKWARD.isDown() ? 2 : 0)
                | (AllKeys.LEFT.isDown() ? 4 : 0) | (AllKeys.RIGHT.isDown() ? 8 : 0)
                | (AllKeys.UP.isDown() ? 16 : 0) | (AllKeys.DOWN.isDown() ? 32 : 0)
                | (AllKeys.LEFT_YAW.isDown() ? 64 : 0) | (AllKeys.RIGHT_YAW.isDown() ? 128 : 0);
        int flags = edgeFlags(base.flags(), keys);
        if (flags == base.flags() || !driver.motion.current()
                || driver.observed.getDriverControlUnit().getOperator() != game.player
                || driver.clock.estimate(System.nanoTime()) - base.sentMs() >= 50) return;
        driver.write(flags, base.pitch(), base.yaw());
        driver.edgeBase = null;
    }

    static int edgeFlags(int sampled, int movement) {
        return (sampled & ~255) | (movement & 255);
    }

    /** 接管前后的快照都可以证明采纳进度，但只有本授权的真实新输入能推进上行时钟。 */
    void motion(RVP_DriveSnapshot sample, long now) {
        if (motion == null || sample == null) return;
        if (motion.receive(sample, now)) applied(binding.driving(), sample.input(), now);
    }

    void applied(long driving, long seen, long now) {
        if (binding != null && driving == binding.driving() && uplink.applied(seen, sequence, now)) {
            link.confirmInput(now);
            if (RVP_DriveLink.LOCAL && Boolean.getBoolean("rvp.driveTrace"))
                LogUtils.getLogger().info("RVP_DRIVE progress ms={} entity={} seq={}", System.currentTimeMillis(), binding.entity(), seen);
        }
    }

    static final class Uplink {
        /** 到期立即用 TCP 交当前输入，最多再给此前的 UDP 回执两个刻的到达余量。 */
        private static final long SILENCE = 250_000_000L, GRACE = 100_000_000L;
        /** 首次尝试及最后采纳时刻，回退时刻，以及本轮已确认的序号。 */
        private long last, failed, seen;
        /** 第一个可靠补交的序号。快照回显此序号或之后的进度不能证明 UDP 上行健康。 */
        private long firstTcp;
        private boolean sending;

        boolean start(long now, long sequence, boolean ready) {
            if (!ready) {
                if (sending) fail(now);
                firstTcp = 0;
                return false;
            }
            if (sending && now - last >= SILENCE) {
                fail(now);
                firstTcp = sequence;
            }
            if (failed != 0 && now - failed < 2_000_000_000L) return false;
            if (!sending) {
                // 恢复后改由真实输入进度续期，不再依赖探测时延。
                firstTcp = failed = 0;
                last = now;
                seen = sequence - 1;
                sending = true;
            }
            return true;
        }

        /** 短暂转交期间仍检查原通路；进入冷却后才要求新的探测往返。 */
        long proofAfter(long now) {
            return firstTcp != 0 && now - last < SILENCE + GRACE ? 0 : failed;
        }

        boolean applied(long ack, long sent, long now) {
            if (ack <= seen || ack > sent) return false;
            if (!sending) {
                if (firstTcp == 0 || ack >= firstTcp || now - last >= SILENCE + GRACE) return false;
                // 已确认真实 UDP 仍在推进。跳过过渡期 TCP 序号，后续必须有新 UDP 进度。
                firstTcp = failed = 0;
                sending = true;
                seen = sent;
            } else seen = ack;
            last = now;
            return true;
        }

        void fail(long now) {
            failed = now;
            firstTcp = 0;
            sending = false;
        }
    }

    /** 仅从本体驾驶动作的发包点进入。未接管或其他座位继续执行原发送。 */
    public static boolean action(org.ywzj.vehicle.network.message.ClientVehicleAction packet) {
        var driver = active;
        if (driver == null || driver.binding == null || !driver.binding.uplink() || driver.motion == null
                || packet.vehicleEntityId != driver.binding.entity() || !driver.motion.current()) return false;
        RVP_DriveAction.Type type;
        if (packet.toggleEngine) type = RVP_DriveAction.Type.ENGINE;
        else if (packet.gearShift == 1) type = RVP_DriveAction.Type.GEAR_UP;
        else if (packet.gearShift == -1) type = RVP_DriveAction.Type.GEAR_DOWN;
        else if (packet.toggleLandingGear) type = RVP_DriveAction.Type.LANDING;
        else if (packet.toggleAirbrake) type = RVP_DriveAction.Type.AIRBRAKE;
        else if (packet.toggleControlAssist) type = RVP_DriveAction.Type.HOVER;
        else return false;
        driver.retryAction();
        long now = System.nanoTime();
        var action = new RVP_DriveAction(driver.binding.driving(), ++driver.actionNumber, driver.clock.estimate(now), type);
        if (driver.uplink.sending && driver.actionNumber == driver.actionAck + 1 && link.usable(0) && link.send(action)) {
            driver.unconfirmed = action;
            driver.actionStart = now;
        } else RVP_Network.CHANNEL.sendToServer(action);
        return true;
    }

    private void retryAction() {
        if (unconfirmed == null) return;
        if (motion.current()) RVP_Network.CHANNEL.sendToServer(unconfirmed);
        unconfirmed = null;
    }

    private void write(int flags, float pitch, float yaw) {
        long now = System.nanoTime();
        var input = new RVP_DriveWire.Input(++sequence, clock.estimate(now), flags, pitch, yaw);
        // 首包走有序 TCP，之后按采纳进度独立选路。回退当刻只发当前状态。
        if (binding != null && binding.uplink() && sequence > 1) {
            boolean previous = uplink.sending;
            if (uplink.start(now, sequence, link.usable(uplink.proofAfter(now)))) {
                if (link.send(binding.driving(), input)) {
                    edgeBase = input;
                    if (RVP_DriveLink.LOCAL && Boolean.getBoolean("rvp.driveTrace"))
                        LogUtils.getLogger().info("RVP_DRIVE write ms={} entity={} seq={} flags={}",
                                System.currentTimeMillis(), binding.entity(), sequence, flags);
                    return;
                }
                uplink.fail(now);
            }
            if (previous && Boolean.getBoolean("rvp.driveTrace"))
                LogUtils.getLogger().info("RVP_DRIVE fallback=tcp seq={} ms={} entity={}", sequence, System.currentTimeMillis(), binding.entity());
        }
        byte[] data = wire.encode(input);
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
