package org.ywzj.rvp.drive;

import io.netty.channel.*;
import net.minecraft.network.protocol.game.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import javax.crypto.Mac;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/** 仅打入隔离验证包。复用已授权的增强 TCP 驾驶会话，每刻一份自车绝对状态。 */
@Mod.EventBusSubscriber(modid = "ywzj_rvp")
public final class RVP_DownlinkProbe extends ChannelOutboundHandlerAdapter {
    // QA 进程通过同一临时目录选定本次车辆，端口仅绑定回环。
    static final String DIR = System.getProperty("rvp.downQA");
    static final int PORT = Integer.getInteger("rvp.downPort", 0);
    // 会话、实体、刻、时间、接管位、位置和速度、三轴、接地、HMAC。
    static final int SIZE = 8 + 4 + 4 + 8 + 1 + 48 + 12 + 1 + 32;
    // 只在专服主线程写数据报。
    private static DatagramChannel sender;
    // 出站线程仅读取当前已接管的实体编号，不访问世界对象。
    private volatile int owned = -1;
    // 从本体动态获取字段号，避免影响其他元数据。
    private final Set<Integer> rotations = Set.of(AbstractVehicle.X_ROT.m_135015_(),
            AbstractVehicle.Y_ROT.m_135015_(), AbstractVehicle.Z_ROT.m_135015_());

    // 隔离探针读取运行包的会话，不为测量开放生产接口。
    static Object field(Object owner, String name) throws ReflectiveOperationException {
        var f = (owner instanceof Class<?> c ? c : owner.getClass()).getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner instanceof Class<?> ? null : owner);
    }

    static byte[] sign(RVP_DriveWire wire, byte[] bytes) throws ReflectiveOperationException {
        // 独立域。两端只在各自游戏线程使用原有会话 MAC。
        var mac = (Mac)field(wire, "signer");
        mac.update((byte)0x44);
        mac.update(bytes, 0, SIZE - 32);
        return mac.doFinal();
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) throws Exception {
        if (DIR == null || event.phase != TickEvent.Phase.END || !Boolean.getBoolean("rvp.driveTcp")) return;
        var players = event.getServer().m_6846_().m_11314_();
        if (players.size() != 1) return;
        var player = players.get(0);
        var main = player.f_8906_.f_9742_.channel();
        if (!"BfmcFlowQA".equals(player.m_36316_().getName())
                || !((InetSocketAddress)main.remoteAddress()).getAddress().isLoopbackAddress()) return;
        var filter = (RVP_DownlinkProbe)main.pipeline().get("rvp-qa-down");
        if (filter == null) {
            filter = new RVP_DownlinkProbe();
            main.pipeline().addBefore("packet_handler", "rvp-qa-down", filter);
        }
        var session = ((Map<?, ?>)field(RVP_DriveServer.class, "SESSIONS")).get(player);
        // 只向本体当前驾驶员发包，换乘后旧会话立刻失效。
        if (session == null || !(player.m_20202_() instanceof AbstractVehicle car)
                || field(session, "vehicle") != car || car.getDriver() != player) {
            filter.owned = -1;
            return;
        }
        int id = car.m_19879_();
        boolean apply = Files.exists(Path.of(DIR, "C-" + id));
        filter.owned = apply ? id : -1;
        if (!apply && !Files.exists(Path.of(DIR, "shadow-" + id))) return;
        if (sender == null) sender = DatagramChannel.open().bind(new InetSocketAddress("127.0.0.1", 0));
        var wire = (RVP_DriveWire)field(session, "wire");
        var v = car.m_20184_();
        int tick = event.getServer().m_129921_();
        long ms = System.currentTimeMillis();
        // 本体的横滚角与原版俯仰、航向在同一物理刻取样。
        var buf = ByteBuffer.allocate(SIZE).putLong(wire.session).putInt(id).putInt(tick).putLong(ms)
                .put((byte)(apply ? 1 : 0)).putDouble(car.m_20185_()).putDouble(car.m_20186_()).putDouble(car.m_20189_())
                .putDouble(v.f_82479_).putDouble(v.f_82480_).putDouble(v.f_82481_)
                .putFloat(car.m_146909_()).putFloat(car.m_146908_()).putFloat(car.getZRot()).put((byte)(car.m_20096_() ? 1 : 0));
        buf.put(sign(wire, buf.array())).flip();
        int n = sender.send(buf, new InetSocketAddress("127.0.0.1", PORT));
        System.out.println("DOWN_TX " + ms + " " + id + " " + tick + " " + n + " " + apply);
    }

    @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        int id = owned;
        if (id >= 0) {
            // shortcut: 夹具仅在解除固定且稳定驾驶后接管，换乘即结束。正式实现需区分强制传送并重建相对基准。
            if (msg instanceof ClientboundSetEntityDataPacket data && data.f_133143_() == id) {
                var rest = data.f_133144_().stream().filter(d -> !rotations.contains(d.f_252469_())).toList();
                if (rest.size() != data.f_133144_().size()) {
                    System.out.println("DOWN_STRIP " + id + " rot " + rest.size());
                    msg = rest.isEmpty() ? null : new ClientboundSetEntityDataPacket(id, rest);
                }
            } else if (msg instanceof ClientboundSetEntityMotionPacket v && v.m_133192_() == id
                    || msg instanceof ClientboundTeleportEntityPacket t && t.m_133545_() == id
                    || msg instanceof ClientboundMoveEntityPacket m && moveId(m) == id) {
                System.out.println("DOWN_STRIP " + id + " " + msg.getClass().getSimpleName());
                msg = null;
            }
        }
        if (msg == null) promise.trySuccess();
        else ctx.write(msg, promise);
    }

    private static int moveId(ClientboundMoveEntityPacket msg) throws ReflectiveOperationException {
        var f = ClientboundMoveEntityPacket.class.getDeclaredField("f_132499_");
        f.setAccessible(true);
        return f.getInt(msg);
    }
}
