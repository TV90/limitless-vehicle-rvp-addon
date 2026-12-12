package org.ywzj.rvp.client.drive;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.drive.RVP_DriveServer;
import org.ywzj.rvp.drive.RVP_DriveWire;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.control.ControlUnit;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.util.UUID;

/** 只替换同机试验中已有的连续驾驶输入。主线程非阻塞收发，丢包不等待重传。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_DriveClient {
    /** 试验默认走主连接，手动选择 UDP 后才发数据报。 */
    private static boolean udp;
    /** 当前物理登录和驾驶关系，离座撤销。 */
    private static RVP_DriveClient active;
    /** 试验签发所在的 TCP 连接。 */
    private final Connection main;
    /** 授权只适用于本车。 */
    private final UUID vehicle;
    /** 本次会话签名。 */
    private final RVP_DriveWire wire;
    /** 只连接本机服务端下发的临时端口。 */
    private final int port;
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

    private RVP_DriveClient(Connection connection, RVP_DriveServer.Offer offer) {
        main = connection;
        vehicle = offer.vehicle();
        port = offer.port();
        wire = new RVP_DriveWire(offer.key());
    }

    public static void offer(Connection connection, RVP_DriveServer.Offer offer) {
        if (!RVP_DriveServer.ENABLED || Minecraft.getInstance().getConnection() == null
                || Minecraft.getInstance().getConnection().getConnection() != connection
                || !(connection.getRemoteAddress() instanceof InetSocketAddress address)
                || address.getAddress() == null || !address.getAddress().isLoopbackAddress()) return;
        if (active != null) active.close();
        active = offer.port() == 0 ? null : new RVP_DriveClient(connection, offer);
    }

    public static void clear() {
        if (active != null) active.close();
        active = null;
        udp = false;
    }

    public static void selectUdp(boolean value) {
        udp = value && RVP_DriveServer.ENABLED;
        if (!udp && active != null) active.close();
    }

    public static String route() {
        return active != null && active.channel != null ? "udp" : "tcp";
    }

    @SubscribeEvent public static void commands(RegisterClientCommandsEvent event) {
        if (!RVP_DriveServer.ENABLED) return;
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
        byte[] data = wire.encode(new RVP_DriveWire.Input(++sequence, System.currentTimeMillis(), flags, pitch, yaw));
        if (udp && sequence > 1) {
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
            channel.connect(new InetSocketAddress(RVP_DriveServer.HOST, port));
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
        if (channel == null) return;
        try { channel.close(); }
        catch (IOException e) { LogUtils.getLogger().warn("RVP drive UDP close failed", e); }
        channel = null;
    }
}
