package org.ywzj.rvp.gametest;

import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.vehicle.RVP_SuspensionSync;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.network.message.ServerEntityDataUpdate;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.SuspensionUnit;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_SuspensionGameTests {
    /** 仅截获连接末端，配对、组包和广播走本体与 Forge。 */
    static final class Observer extends Connection implements AutoCloseable {
        // 错时进入同一实体的真实跟踪集合。
        final FakePlayer player;
        // 只记录被测车指定部件的消息，悬挂与武器站共用同一套真实连接。
        final int vehicle, part;
        // 解码后检查字段和值。
        final List<ServerEntityDataUpdate> received = new ArrayList<>();

        Observer(ServerLevel level, PartUnit<?> unit, String name) {
            super(PacketFlow.SERVERBOUND);
            var car = unit.getVehicle();
            vehicle = car.getId();
            part = unit.getIndex();
            player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), name));
            new ServerGamePacketListenerImpl(level.getServer(), this, player);
            player.setPos(car.position());
            level.addNewPlayer(player);
        }

        @Override public void send(Packet<?> packet, PacketSendListener listener) {
            if (!(packet instanceof ClientboundCustomPayloadPacket payload)
                    || !payload.getIdentifier().toString().equals("ywzj_vehicle:ywzj_vehicle_channel")) return;
            var buf = payload.getData();
            try {
                if (buf.readVarInt() != 106) return;
                var update = ServerEntityDataUpdate.decode(buf);
                if (update.entityId() == vehicle && update.partIndex() == part) received.add(update);
            } finally {
                buf.release();
            }
        }

        void expect(GameTestHelper h, float value, Boolean contact, int count) {
            h.assertTrue(received.size() == 1, "悬挂包数 " + received.size() + " 期望行程 " + value);
            var fields = received.remove(0).entries();
            h.assertTrue(fields.size() == count && fields.stream().anyMatch(e -> e.index() == 3 && e.value().equals(value)),
                    "行程或字段数量错误，期望 " + value + " 实际 " + fields);
            if (contact != null) h.assertTrue(fields.stream().anyMatch(e -> e.index() == 4 && e.value().equals(contact)),
                    "接地变化遗漏 " + fields);
        }

        @Override public void close() {
            player.serverLevel().removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
    }

    private static void pose(SuspensionUnit<?> wheel, float value, boolean grounded) {
        // 使用本体存档读写构造可重复的微小变化，物理运动另由实车验证。
        var tag = wheel.serializeNBT();
        tag.putFloat("Compression", value);
        tag.putBoolean("Grounded", grounded);
        wheel.deserializeNBT(tag);
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void landingAfterFreeFall(GameTestHelper h) {
        var level = h.getLevel();
        // 只给定起点，保持本体重力、碰撞与悬挂每刻更新。
        var data = CommonAssetsManager.vehicleDataManager().getVehicleData(
                ResourceLocation.fromNamespaceAndPath("rvp", "lav25")).orElseThrow();
        var car = data.construct(level, h.absoluteVec(new Vec3(1, 6, 1)), 0, 0);
        if (car.seats.isEmpty()) car.initData();
        h.assertTrue(level.addFreshEntity(car), "落地测试车未入世");
        var wheel = car.getSuspensionUnits().get(0);
        var observer = new Observer(level, wheel, "rvp_wheel_drop");
        observer.player.setPos(car.position().add(8, 0, 0));
        double start = car.getY();
        h.runAfterDelay(3, () -> h.assertTrue(!car.onGround() && !wheel.isGrounded(), "未确认空中状态"));
        h.runAfterDelay(45, () -> {
            try (observer) {
                h.assertTrue(car.onGround() && start - car.getY() > 1, "未完成实际落地");
                h.assertTrue(observer.received.stream().anyMatch(update ->
                        update.entries().stream().anyMatch(e -> e.index() == 4 && Boolean.TRUE.equals(e.value()))
                        && update.entries().stream().anyMatch(e -> e.index() == 3)), "落地未同时收到行程与接地更新");
            } finally {
                car.discard();
            }
            h.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void staggeredTracking(GameTestHelper h) {
        var level = h.getLevel();
        for (String model : List.of("lav25", "t90m")) {
            // 从已加载模板构造一辆轮式车和一辆履带车，核对工厂接入。
            var data = CommonAssetsManager.vehicleDataManager().getVehicleData(
                    ResourceLocation.fromNamespaceAndPath("rvp", model)).orElseThrow();
            var car = data.construct(level, h.absoluteVec(new Vec3(1, 3, 1)), 0, 0);
            if (car.seats.isEmpty()) car.initData();
            h.assertTrue(level.addFreshEntity(car), "测试车未入世");
            try {
                var wheel = car.getSuspensionUnits().get(0);
                var sync = wheel.getSyncData();
                h.assertTrue(sync instanceof RVP_SuspensionSync, "未安装悬挂增量 " + model);
                // 按本轮实际悬挂的行程选起点，零可能在下垂限位之外。
                float base = wheel.getMinCompression() + .01f;
                h.assertTrue(base + .01f < wheel.getMaxCompression(), "测试悬挂行程不足");
                pose(wheel, base, false);
                sync.tick();
                try (var first = new Observer(level, wheel, "rvp_wheel_a")) {
                    first.expect(h, base, false, 5);
                    pose(wheel, base + .004f, false);
                    sync.tick();
                    h.assertTrue(first.received.isEmpty(), "微差未过滤");
                    try (var second = new Observer(level, wheel, "rvp_wheel_b")) {
                        second.expect(h, base + .004f, false, 5);
                        pose(wheel, base + .006f, false);
                        sync.tick();
                        first.expect(h, base + .006f, null, 1);
                        second.expect(h, base + .006f, null, 1);
                        pose(wheel, base + .008f, false);
                        sync.tick();
                        pose(wheel, base + .008f, true);
                        sync.tick();
                        first.expect(h, base + .008f, true, 2);
                        second.expect(h, base + .008f, true, 2);
                    }
                    pose(wheel, base + .009f, true);
                    sync.tick();
                    // 实际移出并重新加入跟踪，首次全量必须包含尚未广播的行程。
                    var pos = first.player.position();
                    first.player.setPos(pos.add(2048, 0, 0));
                    level.getChunkSource().move(first.player);
                    first.player.setPos(pos);
                    level.getChunkSource().move(first.player);
                    first.expect(h, base + .009f, true, 5);
                }
            } finally {
                car.discard();
            }
        }
        h.succeed();
    }
}
