package org.ywzj.rvp.drive;

import io.netty.channel.*;
import net.minecraft.network.protocol.game.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.api.custom.sync.SyncDataSerializer;
import org.ywzj.vehicle.custom.sync.SyncDataManager;

import javax.crypto.Mac;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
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
    // 紧凑组保留实体、刻、毫秒低 32 位和状态位。会话由当前驾驶密钥及验签上下文绑定。
    static final int COMPACT = 4 + 4 + 4 + 1 + 12 + 6 + 6 + 16;
    // 位置取格的 1/4096，速度取格/刻的 1/1024，三轴各用一圈的 1/65536。
    static final int POS = 4096, VEL = 1024;
    static final double DEG = 360.0 / 65536;
    // 只在专服主线程写数据报。
    private static DatagramChannel sender;
    // 出站线程仅读取当前已接管的实体编号，不访问世界对象。
    private volatile int owned = -1;
    // 仅在当前驾驶连接的服务器线程使用。限频期间不排队，到期直接采样最新物理刻。
    private int lastSnapshot;
    // 每辆实车只记录一次部件定义，禁止从观测代码调用 refresh 或 packDirty。
    private int mapped = -1;
    // 仅悬挂试验在本连接安装，Netty 线程读取，不跨实体复用。
    private volatile WheelFilter wheelFilter;

    private static boolean recordParts(AbstractVehicle car) throws ReflectiveOperationException {
        boolean productionWheels = false;
        // 直接读取本局装配后的编号与注册顺序，不假设部件在资源文件中的排列。
        for (var part : car.getPartUnits()) {
            var schema = new com.google.gson.JsonArray();
            Object sync = part.getSyncData();
            // 正式增量同步保留本体字段容器，仍按实际注册顺序取证。
            if (sync.getClass().getName().equals("org.ywzj.rvp.vehicle.RVP_SuspensionSync")) {
                sync = field(sync, "original");
                productionWheels = true;
            } else if (sync.getClass().getName().equals("org.ywzj.rvp.vehicle.RVP_AimSync")) {
                sync = field(sync, "original");
            }
            for (var holder : (java.util.List<?>)field(sync, "dataHolders")) {
                var serializer = (SyncDataSerializer<?>)field(holder, "serializer");
                var getter = field(holder, "getter");
                // 用本体实际序列化器 ID 和定义 getter 的类核对离线字段名。
                schema.add(SyncDataManager.get().getId(serializer) + "/" + getter.getClass().getNestHost().getSimpleName());
            }
            System.out.println("PART_SCHEMA " + car.m_19879_() + " " + car.getVehicleId() + " " + part.getIndex()
                    + " " + part.getId() + " " + part.getClass().getSimpleName() + " " + schema);
        }
        return productionWheels;
    }
    // 从本体动态获取字段号，避免影响其他元数据。
    private final Set<Integer> rotations = Set.of(AbstractVehicle.X_ROT.m_135015_(),
            AbstractVehicle.Y_ROT.m_135015_(), AbstractVehicle.Z_ROT.m_135015_());

    // 隔离探针读取运行包的会话，不为测量开放生产接口。
    static Object field(Object owner, String name) throws ReflectiveOperationException {
        var f = (owner instanceof Class<?> c ? c : owner.getClass()).getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner instanceof Class<?> ? null : owner);
    }

    static byte[] sign(RVP_DriveWire wire, ByteBuffer packet) throws ReflectiveOperationException {
        // 独立域。两端只在各自游戏线程使用原有会话 MAC。
        var mac = (Mac)field(wire, "signer");
        boolean compact = packet.limit() == COMPACT;
        mac.update((byte)(compact ? 0x45 : 0x44));
        if (compact) mac.update(ByteBuffer.allocate(8).putLong(wire.session).array());
        mac.update(packet.array(), 0, compact ? COMPACT - 16 : SIZE - 32);
        byte[] tag = mac.doFinal();
        return compact ? Arrays.copyOf(tag, 16) : tag;
    }

    // 超出定点范围时完整发送，防止坐标或速度静默回绕。
    static boolean fits(double value, int scale, int min, int max) {
        long q = Math.round(value * scale);
        return Double.isFinite(value) && q >= min && q <= max;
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
        if (Boolean.getBoolean("rvp.partsQA") && filter.mapped != id) {
            boolean productionWheels = recordParts(car);
            if (Boolean.getBoolean("rvp.wheelQA")) {
                float threshold = Float.parseFloat(Files.readString(Path.of(DIR, "wheel-" + id)));
                if (productionWheels) {
                    // 0.005 档由正式逻辑完成，0.01 档单独保留原型。严禁两个过滤器叠加。
                    var config = field(org.ywzj.rvp.config.RVP_CommonConfig.class, "INSTANCE");
                    var option = (net.minecraftforge.common.ForgeConfigSpec.BooleanValue)field(config, "filterSuspensionTravel");
                    boolean enabled = threshold == .005f;
                    option.set(enabled);
                    if (enabled) threshold = 0;
                    System.out.println("WHEEL_PRODUCTION " + id + " " + enabled);
                }
                var wheels = new WheelFilter(car, threshold);
                if (Boolean.getBoolean("rvp.aimQA")) {
                    float degrees = Float.parseFloat(Files.readString(Path.of(DIR, "angle-" + id)));
                    if (car.seats.get(0).partUnit.getSyncData().getClass().getName().equals("org.ywzj.rvp.vehicle.RVP_AimSync")) {
                        if (degrees != 0 && degrees != .05f) throw new IllegalArgumentException("aim threshold");
                        var config = field(org.ywzj.rvp.config.RVP_CommonConfig.class, "INSTANCE");
                        var option = (net.minecraftforge.common.ForgeConfigSpec.BooleanValue)field(config, "filterWeaponAim");
                        option.set(degrees > 0);
                        System.out.println("AIM_PRODUCTION " + id + " " + option.get());
                    } else {
                        wheels.aim = new AimFilter(car, degrees);
                    }
                }
                filter.wheelFilter = wheels;
            }
            filter.mapped = id;
        }
        if (sender == null) sender = DatagramChannel.open().bind(new InetSocketAddress("127.0.0.1", 0));
        var wire = (RVP_DriveWire)field(session, "wire");
        var v = car.m_20184_();
        int tick = event.getServer().m_129921_();
        long ms = System.currentTimeMillis();
        // 采集限频前的权威目标和实际炮塔角，包含没有发 UDP 的刻。
        if (apply && Boolean.getBoolean("rvp.aimQA")) AimFilter.sample(car, ms);
        if (apply && Files.isRegularFile(Path.of(DIR, "batch"))) {
            // 直接读取同一刻 BFMC 隔离探针的主辅路反馈。远景间隔 0/5/10 刻对应自车 2/3/4 刻。
            var stream = Class.forName("top.tv90.bfmc.chunk.server.ChunkStreamServer");
            int gap = (int)field(stream, "n3$gap");
            int interval = 2 + gap / 5;
            boolean due = tick - filter.lastSnapshot >= interval;
            if (Files.isRegularFile(Path.of(DIR, "five"))) {
                // 每四刻保留一次。余量只用中点，保持 N3 三档的长期频率为 10、6.67、5 Hz。
                due = tick % 4 == 0 || (tick % 4 == 2 && (gap == 0 || gap == 5 && tick % 12 == 2));
            }
            System.out.println("DOWN_PACE " + ms + " " + id + " " + tick + " " + gap + " " + due);
            if (!due) return;
        }
        filter.lastSnapshot = tick;
        // 本体的横滚角与原版俯仰、航向在同一物理刻取样。
        double x = car.m_20185_(), y = car.m_20186_(), z = car.m_20189_();
        float pitch = car.m_146909_(), yaw = car.m_146908_(), bank = car.getZRot();
        boolean compact = Files.exists(Path.of(DIR, "compact-" + id))
                && fits(x, POS, Integer.MIN_VALUE, Integer.MAX_VALUE) && fits(y, POS, Integer.MIN_VALUE, Integer.MAX_VALUE)
                && fits(z, POS, Integer.MIN_VALUE, Integer.MAX_VALUE) && fits(v.f_82479_, VEL, Short.MIN_VALUE, Short.MAX_VALUE)
                && fits(v.f_82480_, VEL, Short.MIN_VALUE, Short.MAX_VALUE) && fits(v.f_82481_, VEL, Short.MIN_VALUE, Short.MAX_VALUE)
                && Float.isFinite(pitch) && Float.isFinite(yaw) && Float.isFinite(bank);
        var buf = ByteBuffer.allocate(compact ? COMPACT : SIZE);
        if (compact) {
            buf.putInt(id).putInt(tick).putInt((int)ms).put((byte)((apply ? 1 : 0) | (car.m_20096_() ? 2 : 0)))
                    .putInt((int)Math.round(x * POS)).putInt((int)Math.round(y * POS)).putInt((int)Math.round(z * POS))
                    .putShort((short)Math.round(v.f_82479_ * VEL)).putShort((short)Math.round(v.f_82480_ * VEL))
                    .putShort((short)Math.round(v.f_82481_ * VEL)).putShort((short)Math.round(pitch / DEG))
                    .putShort((short)Math.round(yaw / DEG)).putShort((short)Math.round(bank / DEG));
        } else {
            buf.putLong(wire.session).putInt(id).putInt(tick).putLong(ms).put((byte)(apply ? 1 : 0))
                    .putDouble(x).putDouble(y).putDouble(z).putDouble(v.f_82479_).putDouble(v.f_82480_).putDouble(v.f_82481_)
                    .putFloat(pitch).putFloat(yaw).putFloat(bank).put((byte)(car.m_20096_() ? 1 : 0));
        }
        buf.put(sign(wire, buf)).flip();
        int n = sender.send(buf, new InetSocketAddress("127.0.0.1", PORT));
        System.out.println("DOWN_TX " + ms + " " + id + " " + tick + " " + n + " " + apply);
        System.out.println("DOWN_RAW " + tick + " " + Arrays.toString(new double[]{
                x, y, z, v.f_82479_, v.f_82480_, v.f_82481_, pitch, yaw, bank}));
    }

    @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        int id = owned;
        if (id >= 0) {
            var wheels = wheelFilter;
            if (wheels != null && wheels.entity == id && msg instanceof ClientboundCustomPayloadPacket payload) {
                msg = wheels.apply(payload);
            }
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
