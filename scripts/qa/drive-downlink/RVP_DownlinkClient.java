package org.ywzj.rvp.drive;

import net.minecraft.client.Minecraft;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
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
        var wire = (RVP_DriveWire)field(active, "wire");
        ByteBuffer newest = null;
        for (int i = 0; i < 16; i++) {
            var b = ByteBuffer.allocate(SIZE + 1);
            if (receiver.receive(b) == null) break;
            if (b.flip().remaining() != SIZE || b.getLong() != wire.session || b.getInt() != car.m_19879_()) continue;
            int tick = b.getInt();
            long ms = b.getLong();
            boolean apply = b.get() == 1;
            if (tick <= lastTick || Math.abs(System.currentTimeMillis() - ms) > 250
                    || !MessageDigest.isEqual(sign(wire, b.array()), Arrays.copyOfRange(b.array(), SIZE - 32, SIZE))) continue;
            lastTick = tick;
            System.out.println("DOWN_RX " + System.currentTimeMillis() + " " + car.m_19879_() + " " + tick + " " + apply);
            if (apply) newest = b;
        }
        if (newest == null) return;
        double x = newest.getDouble(), y = newest.getDouble(), z = newest.getDouble();
        double vx = newest.getDouble(), vy = newest.getDouble(), vz = newest.getDouble();
        float pitch = newest.getFloat(), yaw = newest.getFloat(), bank = newest.getFloat();
        car.m_6453_(x, y, z, yaw, pitch, 3, false);
        car.m_6001_(vx, vy, vz);
        car.m_6853_(newest.get() != 0);
        // 一次交给本体 onSyncedDataUpdated，避免逐轴重置旋转插值。
        car.m_20088_().m_135356_(List.of(DataValue.m_252847_(AbstractVehicle.X_ROT, pitch),
                DataValue.m_252847_(AbstractVehicle.Y_ROT, yaw), DataValue.m_252847_(AbstractVehicle.Z_ROT, bank)));
        System.out.println("DOWN_USE " + System.currentTimeMillis() + " " + car.m_19879_() + " " + lastTick);
    }
}
