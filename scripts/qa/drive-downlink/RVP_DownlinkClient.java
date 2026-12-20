package org.ywzj.rvp.drive;

import net.minecraft.client.Minecraft;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.client.drive.RVP_DriveClient;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.BitSet;
import java.util.List;

import static org.ywzj.rvp.drive.RVP_DownlinkProbe.*;

/** 在客户端游戏刻开始时只提交最新的验签快照，保留本体的插值和运动逻辑。 */
@Mod.EventBusSubscriber(modid = "ywzj_rvp", value = Dist.CLIENT)
public final class RVP_DownlinkClient {
    // 专用回环接收端，只在本轮隔离客户端存活。
    private static DatagramChannel receiver;
    // 夹具在同一个专服进程内串行运行，服务端刻单调递增。
    private static int lastTick = -1;

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) throws Exception {
        if (DIR == null || event.phase != TickEvent.Phase.START || !Boolean.getBoolean("rvp.driveTcp")) return;
        if (receiver == null) {
            receiver = DatagramChannel.open().bind(new InetSocketAddress("127.0.0.1", PORT));
            receiver.configureBlocking(false);
        }
        var player = Minecraft.m_91087_().f_91074_;
        // 复核本体驾驶员与增强上行的授权车辆，旧载具不能写入新车。
        if (player == null || !(player.m_20202_() instanceof AbstractVehicle car) || car.getDriver() != player) return;
        var active = field(RVP_DriveClient.class, "active");
        if (active == null || !car.m_20148_().equals(field(active, "vehicle"))) return;
        if (Boolean.getBoolean("rvp.sharedQA")) {
            // 客户端车体可能滞后。采集更大的已安装范围，离线按同刻服务端车位重算 5×5 和 17×17。
            var cache = Minecraft.m_91087_().f_91073_.m_7726_();
            int x0 = (player.m_20183_().m_123341_() >> 4) - 16, z0 = (player.m_20183_().m_123343_() >> 4) - 16;
            var installed = new BitSet(33 * 33);
            for (int n = 0; n < 33 * 33; n++) {
                if (cache.m_7587_(x0 + n % 33, z0 + n / 33, ChunkStatus.f_62326_, false) != null) installed.set(n);
            }
            System.out.println("DOWN_MAP " + System.currentTimeMillis() + " " + car.m_19879_() + " " + x0 + " " + z0
                    + " " + Base64.getEncoder().encodeToString(installed.toByteArray()));
        }
        var wire = (RVP_DriveWire)field(active, "wire");
        ByteBuffer newest = null;
        boolean grounded = false;
        for (int i = 0; i < 16; i++) {
            var b = ByteBuffer.allocate(SIZE + 1);
            if (receiver.receive(b) == null) break;
            boolean compact = b.flip().remaining() == COMPACT;
            if (!compact && (b.remaining() != SIZE || b.getLong() != wire.session)) continue;
            if (b.getInt() != car.m_19879_()) continue;
            int tick = b.getInt();
            long now = System.currentTimeMillis();
            // 低 32 位先按 int 做环绕差，再拓宽为 long，跨毫秒计数边界仍能校验 250 ms 窗口。
            long age = compact ? (int)now - b.getInt() : now - b.getLong();
            int flags = b.get() & 255;
            if (tick <= lastTick || age < -250 || age > 250 || flags > (compact ? 3 : 1)) {
                if (Boolean.getBoolean("rvp.sharedQA")) System.out.println("DOWN_SKIP " + tick + " " + age);
                continue;
            }
            byte[] tag = sign(wire, b);
            if (!MessageDigest.isEqual(tag, Arrays.copyOfRange(b.array(), b.limit() - tag.length, b.limit()))) continue;
            boolean apply = (flags & 1) != 0;
            lastTick = tick;
            System.out.println("DOWN_RX " + System.currentTimeMillis() + " " + car.m_19879_() + " " + tick + " " + apply);
            if (apply) {
                newest = b;
                grounded = (flags & 2) != 0;
            }
        }
        if (newest == null) return;
        double x, y, z, vx, vy, vz;
        float pitch, yaw, bank;
        if (newest.limit() == COMPACT) {
            x = newest.getInt() / (double)POS;
            y = newest.getInt() / (double)POS;
            z = newest.getInt() / (double)POS;
            vx = newest.getShort() / (double)VEL;
            vy = newest.getShort() / (double)VEL;
            vz = newest.getShort() / (double)VEL;
            pitch = (float)(newest.getShort() * DEG);
            yaw = (float)(newest.getShort() * DEG);
            bank = (float)(newest.getShort() * DEG);
        } else {
            x = newest.getDouble(); y = newest.getDouble(); z = newest.getDouble();
            vx = newest.getDouble(); vy = newest.getDouble(); vz = newest.getDouble();
            pitch = newest.getFloat(); yaw = newest.getFloat(); bank = newest.getFloat();
            grounded = newest.get() != 0;
        }
        car.m_6453_(x, y, z, yaw, pitch, 3, false);
        car.m_6001_(vx, vy, vz);
        car.m_6853_(grounded);
        // 一次交给本体 onSyncedDataUpdated，避免逐轴重置旋转插值。
        car.m_20088_().m_135356_(List.of(DataValue.m_252847_(AbstractVehicle.X_ROT, pitch),
                DataValue.m_252847_(AbstractVehicle.Y_ROT, yaw), DataValue.m_252847_(AbstractVehicle.Z_ROT, bank)));
        System.out.println("DOWN_USE " + System.currentTimeMillis() + " " + car.m_19879_() + " " + lastTick);
        System.out.println("DOWN_DECODE " + lastTick + " " + Arrays.toString(
                new double[]{x, y, z, vx, vy, vz, pitch, yaw, bank}));
    }
}
