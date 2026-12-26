package org.ywzj.rvp.client.drive;

import com.google.common.net.InetAddresses;
import com.mojang.logging.LogUtils;
import net.minecraft.network.Connection;
import org.ywzj.rvp.drive.RVP_DriveDatagram;
import org.ywzj.rvp.drive.RVP_DriveKeys;
import org.ywzj.rvp.drive.RVP_DriveAction;
import org.ywzj.rvp.drive.RVP_DriveWire;
import org.ywzj.rvp.drive.RVP_DriveLink;
import org.ywzj.rvp.network.RVP_Network;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.security.GeneralSecurityException;
import static org.ywzj.rvp.drive.RVP_DriveDatagram.Kind;

/** 与本次登录同寿命，换车和切换世界只撤销车的绑定。 */
final class RVP_DriveClientLink {
    /** 物理主连接。 */
    final Connection main;
    /** 当前登录协商的密钥，换车时派生新的签名密钥。 */
    final RVP_DriveKeys keys;
    /** 双向认证器与登录级进度。 */
    final RVP_DriveDatagram wire;
    /** 同一专服登录只用一条单调时间线。换车时主路积压的授权不能倒拨校时。 */
    final org.ywzj.rvp.drive.RVP_DriveClock clock = new org.ywzj.rvp.drive.RVP_DriveClock();
    /** 经客户端策略校验的唯一目的地址。 */
    private final InetSocketAddress target;
    /** 固定长度，拒绝截断的超长报文。 */
    private final ByteBuffer read = ByteBuffer.allocate(RVP_DriveDatagram.PAIR_SIZE + 1);
    /** 套接字失败后可重新打开，认证序号不重置。 */
    private DatagramChannel socket;
    /** 最近一次已证实的回程进度，独立于上行。 */
    private long lastDown;
    /** 探测节奏使用本机单调时钟。 */
    private long nextPing, started;
    /** 最近的挑战回复和下行控制序号，过期回执不得重新激活。 */
    private long confirmedThrough, lastControl;
    /** 复用已有认证探测，独立于驾驶输入的采纳进度。 */
    private final Recovery recovery = new Recovery();
    /** 当前是否有双向进度，以及是否已对本轮故障报过警。 */
    private boolean ready, reported;

    RVP_DriveClientLink(Connection main, InetSocketAddress tcp, RVP_DriveLink.Welcome offer) throws GeneralSecurityException {
        this.main = main;
        // 只交换公钥，UDP 和可靠驾驶输入各用自己的密钥。
        keys = new RVP_DriveKeys();
        byte[] publicKey = keys.publicKey();
        wire = keys.agree(offer.id(), offer.publicKey(), false);
        target = target(tcp, offer);
        nextPing = started = System.nanoTime();
        // 只通过原登录 TCP 确认能力。强制 TCP 也能接收可靠驾驶授权。
        RVP_Network.CHANNEL.sendToServer(new RVP_DriveLink.Accept(wire.id, target != null, publicKey));
        if (target == null) LogUtils.getLogger().info("RVP_LINK event=fallback reason=client_policy");
    }

    private static InetSocketAddress target(InetSocketAddress tcp, RVP_DriveLink.Welcome offer) {
        if (Boolean.getBoolean("rvp.driveTcp") || Boolean.getBoolean("rvp.driveTest")) return null;
        var address = tcp.getAddress();
        if (!offer.host().isEmpty()) {
            // 不为服务器指定的目标解析域名。跨地址映射须由本机显式批准该 IP。
            if (!InetAddresses.isInetAddress(offer.host())) return null;
            var other = InetAddresses.forString(offer.host());
            if (!other.equals(address) && !offer.host().equals(System.getProperty("rvp.driveAllowedHost"))) return null;
            address = other;
        }
        if (!RVP_DriveLink.validTarget(address, RVP_DriveLink.LOCAL)) return null;
        return new InetSocketAddress(address, offer.port() == 0 ? tcp.getPort() : offer.port());
    }

    /** 只沿已验证地址发往当前登录专服。故障后须有连续且及时的新往返。 */
    boolean usable(long since) {
        return ready && socket != null && !wire.expiring() && (since == 0 || recovery.ready(since, System.nanoTime()));
    }

    static final class Recovery {
        /** 当前探测的序号和本机发出时间。 */
        private long pending, sent;
        /** 连续两次及时往返的探测发出时间。 */
        private long previous, latest;

        void ping(long sequence, long now) {
            if (pending != 0) reset();
            pending = sequence;
            sent = now;
        }

        void reply(long sequence, long now) {
            if (sequence != pending || pending == 0) return;
            pending = 0;
            if (now - sent > 200_000_000L) { reset(); return; }
            previous = latest;
            latest = sent;
        }

        boolean ready(long since, long now) {
            return previous != 0 && previous > since && now - latest < 1_000_000_000L;
        }

        void reset() { pending = previous = latest = 0; }
    }

    /** 仅有效 UDP 输入的采纳回程可续期，已失效的端点仍须按原流程重新验证。 */
    void confirmInput(long now) {
        if (ready) lastDown = now;
    }

    boolean send(long driving, RVP_DriveWire.Input input) {
        try {
            return socket.write(wire.sealInput(driving, input)) == RVP_DriveDatagram.INPUT_SIZE;
        } catch (IOException | GeneralSecurityException failure) {
            return false;
        }
    }

    boolean send(RVP_DriveAction action) {
        try {
            return socket.write(wire.sealAction(action)) == RVP_DriveDatagram.ACTION_SIZE;
        } catch (IOException | GeneralSecurityException failure) {
            return false;
        }
    }

    void tick(RVP_DriveClient driver) {
        if (target == null || wire.expiring()) return;
        long now = System.nanoTime();
        try {
            if (socket != null) {
                // 给多车快照留出突发余量，同时限制每个客户端刻的收包工作量。
                for (int n = 0; n < 32; n++) {
                    read.clear();
                    if (socket.read(read) <= 0) break;
                    if (read.position() == RVP_DriveDatagram.APPLIED_SIZE) {
                        try {
                            var ack = wire.openApplied(read.flip());
                            if (driver != null && ack != null) driver.applied(ack.driving(), ack.sequence(), now);
                        } catch (javax.crypto.AEADBadTagException invalid) { continue; }
                        continue;
                    }
                    if (read.position() == RVP_DriveDatagram.PAIR_SIZE) {
                        try {
                            var pair = wire.openPair(read.flip());
                            if (pair != null) RVP_DriveClient.receivePair(driver, pair, now);
                        } catch (javax.crypto.AEADBadTagException invalid) { continue; }
                        continue;
                    }
                    if (read.position() == RVP_DriveDatagram.MOTION_SIZE) {
                        // 与通路控制共用认证窗口。没有可靠绑定时丢弃，不按数据报创建实体。
                        try { RVP_DriveClient.receiveMotion(driver, wire.openMotion(read.flip()), now); }
                        catch (javax.crypto.AEADBadTagException invalid) { continue; }
                        continue;
                    }
                    if (read.position() != RVP_DriveDatagram.SIZE) continue;
                    RVP_DriveDatagram.Frame frame;
                    try { frame = wire.open(read.flip()); }
                    catch (javax.crypto.AEADBadTagException invalid) { continue; }
                    if (frame == null || frame.sequence() <= lastControl) continue;
                    lastControl = frame.sequence();
                    if (frame.kind() == Kind.CHALLENGE) {
                        recovery.reset();
                        if (ready) started = now;
                        ready = false;
                        confirmedThrough = wire.sent();
                        send(Kind.PROOF, frame.value());
                    } else if (frame.kind() == Kind.READY && frame.value() > confirmedThrough && frame.value() <= wire.sent()) {
                        recovery.reply(frame.value(), now);
                        if (!ready) LogUtils.getLogger().info("RVP_LINK event=ready direction=down");
                        ready = true;
                        reported = false;
                        lastDown = now;
                        confirmedThrough = frame.value();
                    }
                }
            }
            // 先消费已排队的回程证明，避免与恰好到期的探测错过一刻。
            if (!reported && now - (ready ? lastDown : started) >= RVP_DriveLink.TIMEOUT) {
                ready = false;
                reported = true;
                confirmedThrough = wire.sent();
                LogUtils.getLogger().info("RVP_LINK event=timeout direction=down fallback=tcp");
            }
            if (now >= nextPing) {
                if (socket == null) {
                    socket = DatagramChannel.open();
                    socket.configureBlocking(false);
                    socket.connect(target);
                }
                send(Kind.PING, 0);
                recovery.ping(wire.sent(), now);
                nextPing = now + (reported ? 1_000_000_000L : 500_000_000L);
            }
        } catch (IOException | GeneralSecurityException | SecurityException failure) {
            if (!reported) LogUtils.getLogger().info("RVP_LINK event=fallback reason=socket");
            close();
            reported = true;
            nextPing = now + 1_000_000_000L;
        }
    }

    private void send(Kind type, long value) throws GeneralSecurityException, IOException {
        socket.write(wire.seal(type, value));
    }

    void close() {
        recovery.reset();
        ready = false;
        confirmedThrough = wire.sent();
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
            socket = null;
        }
    }
}
