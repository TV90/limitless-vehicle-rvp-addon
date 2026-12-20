package org.ywzj.rvp.drive;

import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.network.message.ServerBroadcastEntities;

import java.lang.reflect.Field;
import java.util.Set;

/** 只在接管者自己的主连接上合并普通运动。网络线程不访问实体或世界。 */
final class RVP_MotionFilter extends ChannelOutboundHandlerAdapter {
    /** 本体 0.6.3 的广播通道，消息号只在本通道内有效。 */
    private static final ResourceLocation VEHICLE = new ResourceLocation("ywzj_vehicle", "ywzj_vehicle_channel");
    /** 服务端主线程确认本次驾驶不消费雷达。 */
    private final boolean noRadar;
    /** 仅过滤本次接管的自车编号。 */
    private final int entity;
    /** 日志按驾驶代次关联，不输出登录凭证。 */
    private final long driving;
    /** 原版相对移动包没有公开的编号 getter。 */
    private final Field moveId;
    /** 仅这三个同步字段由 UDP 快照覆盖。 */
    private final Set<Integer> axes;
    /** 原版以 1/4096 格的整数增量更新解码原点，不能拿显示位置替代。 */
    private int dx, dy, dz;
    /** 只保留最后一个相对包的接地状态，绝对校准前必须补齐。 */
    private boolean moved, grounded;
    /** 当前授权的原始移动包、合并补发包、省略速度包与省略轴数。 */
    private int moves, merged, velocities, fields;

    RVP_MotionFilter(int entity, long driving, Field moveId, Set<Integer> axes, boolean noRadar) {
        this.noRadar = noRadar;
        this.entity = entity;
        this.driving = driving;
        this.moveId = moveId;
        this.axes = axes;
    }

    static RVP_MotionFilter install(Channel channel, RVP_DriveLink.Binding binding, boolean noRadar) {
        var filter = new RVP_MotionFilter(binding.entity(), binding.driving(),
                ObfuscationReflectionHelper.findField(ClientboundMoveEntityPacket.class, "f_132499_"),
                Set.of(AbstractVehicle.X_ROT.getId(), AbstractVehicle.Y_ROT.getId(), AbstractVehicle.Z_ROT.getId()), noRadar);
        // 与 Connection 的可靠写入共用事件队列，不能提前截掉接管标记之前的包。
        channel.eventLoop().execute(() -> {
            if (channel.isActive() && channel.pipeline().context("packet_handler") != null)
                channel.pipeline().addBefore("packet_handler", null, filter);
        });
        return filter;
    }

    void remove(Channel channel) {
        channel.eventLoop().execute(() -> {
            if (channel.pipeline().context(this) != null) channel.pipeline().remove(this);
        });
    }

    @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (msg instanceof ClientboundMoveEntityPacket move && moveId.getInt(move) == entity) {
            int x = move.getXa(), y = move.getYa(), z = move.getZa();
            if ((short)(dx + x) != dx + x || (short)(dy + y) != dy + y || (short)(dz + z) != dz + z)
                catchUp(ctx);
            dx += x;
            dy += y;
            dz += z;
            grounded = move.isOnGround();
            moved = true;
            moves++;
        } else if (msg instanceof ClientboundSetEntityMotionPacket speed && speed.getId() == entity) {
            velocities++;
        } else if (msg instanceof ClientboundSetEntityDataPacket data && data.id() == entity) {
            // 混合包仅为此连接重建，不改写其他观察者看到的共享列表。
            var rest = data.packedItems().stream().filter(v -> !axes.contains(v.id())).toList();
            int removed = data.packedItems().size() - rest.size();
            fields += removed;
            if (removed == 0 || !rest.isEmpty()) {
                ctx.write(removed == 0 ? data : new ClientboundSetEntityDataPacket(entity, rest), promise);
                return;
            }
        } else if (noRadar && msg instanceof ClientboundCustomPayloadPacket packet
                && VEHICLE.equals(packet.getIdentifier())) {
            ctx.write(withoutRadar(packet), promise);
            return;
        } else {
            if (msg instanceof ClientboundTeleportEntityPacket tp && tp.getId() == entity
                    || msg instanceof ClientboundSetPassengersPacket seats && seats.getVehicle() == entity) {
                catchUp(ctx);
            } else if (msg instanceof ClientboundRespawnPacket
                    || msg instanceof ClientboundRemoveEntitiesPacket gone && gone.getEntityIds().contains(entity)) {
                // 撤销配对后不向同编号的新实体补发旧位移。
                moved = false;
                ctx.pipeline().remove(this);
            }
            ctx.write(msg, promise);
            return;
        }
        promise.trySuccess();
    }

    /** 只裁纯雷达包。保留本体远距时钟和空集撤销，混合渲染包原样放行。 */
    private static ClientboundCustomPayloadPacket withoutRadar(ClientboundCustomPayloadPacket packet) {
        FriendlyByteBuf data = packet.getData();
        try {
            if (!data.isReadable() || data.readUnsignedByte() != 118) return packet;
            // 按本体定义解码，不能假设每辆车的远距渲染权都已交给 RVP。
            var broadcast = ServerBroadcastEntities.decode(data);
            if (data.isReadable() || broadcast.entities.isEmpty()
                    || broadcast.entities.stream().anyMatch(e -> e.renderData() != null)) return packet;
            broadcast.entities.clear();
            var empty = new FriendlyByteBuf(Unpooled.buffer());
            empty.writeByte(118);
            ServerBroadcastEntities.encode(broadcast, empty);
            return new ClientboundCustomPayloadPacket(VEHICLE, empty);
        } finally {
            data.release();
        }
    }

    private void catchUp(ChannelHandlerContext ctx) {
        if (!moved) return;
        ctx.write(new ClientboundMoveEntityPacket.Pos(entity, (short)dx, (short)dy, (short)dz, grounded));
        merged++;
        dx = dy = dz = 0;
        moved = false;
    }

    @Override public void handlerRemoved(ChannelHandlerContext ctx) {
        if (moved && ctx.channel().isActive()) {
            catchUp(ctx);
            ctx.flush();
        }
        if (Boolean.getBoolean("rvp.driveTrace"))
            LogUtils.getLogger().info("RVP_MOTION event=suppress entity={} generation={} moves={} merged={} velocities={} fields={}",
                    entity, driving, moves, merged, velocities, fields);
    }
}
