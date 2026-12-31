package org.ywzj.rvp.gametest;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import net.minecraftforge.network.simple.SimpleChannel;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CMissileTrackAlert;
import org.ywzj.rvp.network.S2CRvpWarn;
import org.ywzj.rvp.weapon.core.RVP_ProjectileChunkLoadingPolicy;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawnContext;
import org.ywzj.rvp.weapon.core.RVP_ProjectileSpawner;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.YwzjVehicle;
import org.ywzj.vehicle.all.AllEntities;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.network.Channel;
import org.ywzj.vehicle.network.message.ServerVehicleWarn;
import org.ywzj.vehicle.vehicle.pojo.WarnType;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;

/** 在目标跟踪者的真实服务端发送连接上观察 Forge 告警包，分别核对广播和乘客直发。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_MissileAlertGameTests {
    /** 连续观察等待、首次捕获、四刻整点、丢失当前目标及失去指定目标。 */
    @GameTest(template = "empty", batch = "rvp_radar_alert", timeoutTicks = 100)
    public static void radarAlertPacketsFollowCaptureAndLoss(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Vec3 start = helper.absoluteVec(new Vec3(2, 12, 2));
        // 测试车只充当可跟踪的固定目标；真实玩家关系和区块实体跟踪均由服务端维护。
        var target = spawnTargetVehicle(level, start.add(0, 0, 24));
        // 站在靶车远侧的原版追踪边界内，弹体在边界外。
        int viewBlocks = 16 * Mth.clamp(level.getServer().getPlayerList().getViewDistance(), 2, 32);
        var watcher = listen(level, "rvp_observer", target.position().add(0, 0, viewBlocks - 4));
        var rider = listen(level, "rvp_passenger", target.position());
        helper.assertTrue(rider.player().startRiding(target, true), "未建立目标乘客关系");
        var data = GsonUtil.GSON.fromJson("""
                {"type":"rvp:missile","life":60,"projectile_data":{"velocity":0.25,"block_collision_safe_tick":20},
                 "fuse_data":{"entity_collision_safe_tick":20},
                 "guidance_data":{"guidance_type":"GPS","max_guidance_angle":80,
                  "terminal_guidance":{"guidance_type":"ARH","guidance_start_tick":1,"scan_interval_tick":2,
                   "max_lock_angle":90,"max_guidance_angle":80,"guidance_target_distance_range":"[[0,48]]"}}}
                """, RVP_WeaponData.class);
        data.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        // 玩家在场时 Forge 会立刻编码生成包，必须给测试弹提供实际武器身份。
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "radar_alert_test"));
        // 用已指定的靶车发射；末段仍须等到第二个扫描刻，本刻完成接管后立即按偶数刻发送告警。
        var result = RVP_ProjectileSpawner.spawn(new RVP_ProjectileSpawnContext(level, data, RVP_EnumWeaponKind.MISSILE,
                null, null, null, null, watcher.player(), start, new RVP_BaseBullet.AimRot(0, 0),
                new Vec3(0, 0, .25), target, target.position(), false, false, null, RVP_ProjectileChunkLoadingPolicy.DEFAULT));
        helper.assertTrue(result.spawned(), "告警测试弹未入世");
        var missile = (RVP_MissileEntity) result.projectile();
        var sequence = helper.startSequence();
        for (int step = 1; step <= 12; step++) {
            final int tick = step;
            // 每次等待弹体自己的下一刻；世界调度或区块准备可以暂停实体。
            sequence.thenWaitUntil(() -> helper.assertTrue(missile.tickCount >= tick,
                    "等待实体刻 " + tick + "，实际 " + missile.tickCount + "，状态 " + missile.getRemovalReason()));
            sequence.thenExecute(() -> {
                helper.assertTrue(missile.tickCount == tick, "漏取实体刻 " + tick);
                helper.assertTrue(missile.hasTerminalSeekerCaptured() == (tick >= 2), "首次接管刻不符 " + tick);
                if (tick == 4) {
                    // 以两次真实追踪广播核实旁观者仅在目标的接收名单中。
                    boolean tracksTarget = watcher.tracks(target);
                    boolean tracksMissile = watcher.tracks(missile);
                    helper.assertTrue(tracksTarget && !tracksMissile, "旁观者追踪靶车=" + tracksTarget
                            + " 追踪弹体=" + tracksMissile + "，世界视距=" + viewBlocks);
                }
                // 4 和 8 同时到期时，乘员按照广播、直接补发、追踪提示的顺序收到三包。
                if (tick == 4 || tick == 8) {
                    watcher.expect(helper, missile, target, "RWR", "ARH");
                    rider.expect(helper, missile, target, "RWR", "PASSENGER", "ARH");
                } else if (tick == 2 || tick == 6) {
                    watcher.expect(helper, missile, target, "RWR");
                    rider.expect(helper, missile, target, "RWR", "PASSENGER");
                } else {
                    watcher.expect(helper, missile, target);
                    rider.expect(helper, missile, target);
                }
                if (tick == 4) {
                    // 接管后的实体刻与飞行刻相差一刻，偶数刻和四刻提示仍须按实体年龄发送。
                    restoreOneWaitedTick(helper, missile);
                    // 改指定身份而保留当前捕获，后续两次广播仍应发给靶车跟踪者。
                    missile.rvp$setActiveSeekerDesignatedTarget(watcher.player());
                } else if (tick == 8) {
                    // 在两次告警之间撤掉当前捕获，保留存活的指定目标并阻止自动重捕。
                    missile.rvp$setActiveSeekerDesignatedTarget(target);
                    missile.ecmActiveNoReacquire = true;
                    missile.clearAutonomousSeekerCatch();
                    missile.setTargetEntity(null);
                } else if (tick == 10) {
                    helper.assertTrue(missile.getTargetEntity() == null
                            && missile.rvp$getActiveSeekerDesignatedTargetEntity() == target, "失锁后只保留指定身份，不应向原目标续报告警");
                    // 下一偶数刻两个目标都为空，两个频道均应静默。
                    missile.rvp$setActiveSeekerDesignatedTarget(null);
                }
            });
        }
        sequence.thenExecute(() -> {
            watcher.close();
            rider.close();
            missile.discard();
            target.discard();
        }).thenSucceed();
    }

    /** 通过已有运行态读回入口提供一刻区块等待历史，只用于区分实体年龄和飞行刻。 */
    static void restoreOneWaitedTick(GameTestHelper helper, RVP_MissileEntity missile) {
        var state = missile.saveVirtualRuntimeData();
        state.putInt("chunkWaitTotal", 1);
        missile.restoreVirtualRuntimeData(state);
        helper.assertTrue(missile.getFlightTickCount() == missile.tickCount - 1, "未建立一刻时钟差");
    }

    /** 使用本体注册的测试车与默认方盒支持真实上下车，停放在固定坐标。 */
    static WheeledVehicle spawnTargetVehicle(ServerLevel level, Vec3 pos) {
        var vehicle = new WheeledVehicle(AllEntities.WHEELED_VEHICLE.get(), level) {
            {
                // 空场景只有固定的碰撞盒，无需从游戏载具包加载动力和座位配置。
                centerOffset = Vec3.ZERO;
                mainCubeOBB = VehicleCubeOBB.defaultCube();
                dataInitialized = true;
            }
            @Override public void tick() { baseTick(); }
        };
        // 无客户端模型的靶车也需要完整的生成包身份。
        vehicle.setVehicleId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "alert_target_test"));
        vehicle.setPos(pos);
        vehicle.getMainCubeOBB().obb().setCenter(pos.toVector3f());
        level.addFreshEntity(vehicle);
        return vehicle;
    }

    /** 在加入世界前连接观测端，确保实体跟踪表始终持有同一个连接。 */
    static Recipient listen(ServerLevel level, String name, Vec3 pos) {
        var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), name));
        var recipient = new Recipient(player);
        new ServerGamePacketListenerImpl(level.getServer(), recipient, player);
        player.setPos(pos);
        level.addNewPlayer(player);
        return recipient;
    }

    /** 只替代传输末端。玩家选择、Forge 消息注册、编码及分发全部经过生产路径。 */
    static final class Recipient extends Connection {
        /** 由世界追踪且可实际骑乘的玩家。 */
        private final ServerPlayer player;
        /** 本体 RWR 广播注册的消息头。 */
        private final Header rwr = expected("RWR", 0, 0).header();
        /** RVP 向载具乘客直接补发的告警消息头。 */
        private final Header passenger = expected("PASSENGER", 0, 0).header();
        /** RVP 四种追踪提示与激光提示共用的消息头。 */
        private final Header track = expected("ARH", 0, 0).header();
        /** 连接按发送顺序收到的目标侧告警。 */
        private final List<Received> received = new ArrayList<>();
        /** 连接最近收到的实体事件，用于辨别哪次原版跟踪广播真正到达。 */
        private Packet<?> lastEntityEvent;

        Recipient(ServerPlayer player) {
            super(PacketFlow.SERVERBOUND);
            this.player = player;
        }

        ServerPlayer player() { return player; }

        boolean tracks(Entity entity) {
            var probe = new ClientboundEntityEventPacket(entity, (byte) 0);
            player.serverLevel().getChunkSource().broadcast(entity, probe);
            return lastEntityEvent == probe;
        }

        @Override public void send(Packet<?> packet, PacketSendListener listener) {
            if (packet instanceof ClientboundEntityEventPacket) lastEntityEvent = packet;
            if (!(packet instanceof ClientboundCustomPayloadPacket payload)) return;
            if (!payload.getIdentifier().equals(rwr.channel()) && !payload.getIdentifier().equals(track.channel())) return;
            FriendlyByteBuf buf = payload.getData();
            try {
                var header = new Header(payload.getIdentifier(), buf.readVarInt());
                // 同时区分频道和消息号，忽略此连接在真实世界收到的其他游戏消息。
                if (!header.equals(rwr) && !header.equals(passenger) && !header.equals(track)) return;
                String body = ByteBufUtil.hexDump(buf);
                int source = header.equals(rwr) ? buf.readInt() : buf.readVarInt();
                received.add(new Received(header, source, body));
            } finally {
                buf.release();
            }
        }

        /** 核对该来源从上次取样到当前真实实体刻的全部告警，允许相邻 GameTest 共用维度。 */
        void expect(GameTestHelper helper, Entity source, Entity target, String... kinds) {
            var wanted = Arrays.stream(kinds).map(kind -> expected(kind, source.getId(), target.getId())).toList();
            var actual = received.stream().filter(packet -> packet.source() == source.getId()).toList();
            LogUtils.getLogger().info("targetAlertPackets worldTick={} entityTick={} source={} target={} recipient={} expected={} actual={}",
                    helper.getLevel().getGameTime(), source.tickCount, source.getId(), target.getId(),
                    player.getGameProfile().getName(), Arrays.toString(kinds), actual);
            helper.assertTrue(actual.equals(wanted), player.getGameProfile().getName() + " 实体刻 " + source.tickCount
                    + " 目标告警预期 " + wanted + " 实际 " + actual);
            received.removeIf(packet -> packet.source() == source.getId());
        }

        void close() {
            player.stopRiding();
            player.serverLevel().removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
    }

    /** Forge 频道与该频道内的注册编号共同标识消息。 */
    private record Header(ResourceLocation channel, int discriminator) {}
    /** 编码体含实际来源、目标和类型，来源另供并行场景过滤。 */
    private record Received(Header header, int source, String body) {}

    /** 以指定注册包生成期望字节；实际包从各玩家连接分别读取。 */
    private static Received expected(String kind, int source, int target) {
        SimpleChannel channel = RVP_Network.CHANNEL;
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "main");
        Object packet;
        if (kind.equals("RWR")) {
            id = YwzjVehicle.modLocation(YwzjVehicle.CHANNEL);
            channel = Channel.CHANNEL;
            packet = new ServerVehicleWarn(source, target, WarnType.MISSILE_LAUNCH, "MSL");
        } else if (kind.equals("PASSENGER")) {
            packet = new S2CRvpWarn(source, target, WarnType.MISSILE_LAUNCH, "MSL");
        } else {
            byte type = switch (kind) {
                case "ARH" -> S2CMissileTrackAlert.TYPE_ARH;
                case "AIR" -> S2CMissileTrackAlert.TYPE_AIR;
                case "IR" -> S2CMissileTrackAlert.TYPE_IR;
                case "HITL_TV" -> S2CMissileTrackAlert.TYPE_HITL_TV;
                case "LASER" -> S2CMissileTrackAlert.TYPE_LASER;
                default -> throw new IllegalArgumentException(kind);
            };
            packet = new S2CMissileTrackAlert(source, target, type);
        }
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            channel.encodeMessage(packet, buf);
            return new Received(new Header(id, buf.readVarInt()), source, ByteBufUtil.hexDump(buf));
        } finally {
            buf.release();
        }
    }
}
