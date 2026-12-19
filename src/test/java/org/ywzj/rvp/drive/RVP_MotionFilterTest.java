package org.ywzj.rvp.drive;

import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import org.ywzj.vehicle.network.message.ServerBroadcastEntities;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RVP_MotionFilterTest {
    private static RVP_MotionFilter filter() throws ReflectiveOperationException {
        // L1 不启动 Forge，使用映射后的字段名和本次夹具的同步编号。
        var id = ClientboundMoveEntityPacket.class.getDeclaredField("entityId");
        id.setAccessible(true);
        return new RVP_MotionFilter(9, 1, id, Set.of(3, 4, 5), true);
    }

    @Test void unarmedDriverKeepsBroadcastClockAndOriginalPacket() throws Exception {
        var out = new EmbeddedChannel(filter());
        var message = new ServerBroadcastEntities();
        message.dimension = new ResourceLocation("minecraft", "overworld");
        message.tick = 37;
        message.interval = 5;
        message.entities = List.of(new ServerBroadcastEntities.BroadcastEntity(3,
                message.dimension, Vec3.ZERO, Vec3.ZERO, null, null));
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeByte(118);
        ServerBroadcastEntities.encode(message, buf);
        var packet = new ClientboundCustomPayloadPacket(new ResourceLocation("ywzj_vehicle", "ywzj_vehicle_channel"), buf);
        assertTrue(out.writeOutbound(packet));
        ClientboundCustomPayloadPacket result = out.readOutbound();
        var copy = result.getData();
        try {
            assertEquals(118, copy.readUnsignedByte());
            var decoded = ServerBroadcastEntities.decode(copy);
            assertEquals(37, decoded.tick);
            assertTrue(decoded.entities.isEmpty());
            assertEquals(118, buf.readUnsignedByte());
            assertEquals(1, ServerBroadcastEntities.decode(buf).entities.size());
        } finally {
            copy.release();
            buf.release();
            out.finishAndReleaseAll();
        }
    }

    @Test void onlySuppressesTheRecipientAndPreservesMixedData() throws Exception {
        var out = new EmbeddedChannel(filter());
        try {
            var other = new ClientboundMoveEntityPacket.Pos(8, (short)1, (short)0, (short)0, true);
            assertTrue(out.writeOutbound(other));
            assertSame(other, out.readOutbound());
            assertFalse(out.writeOutbound(new ClientboundSetEntityMotionPacket(9, Vec3.ZERO)));
            var pitch = new DataValue<>(3, null, 40f);
            var gear = new DataValue<>(7, null, 1);
            var original = new ClientboundSetEntityDataPacket(9, List.of(pitch, gear));
            assertTrue(out.writeOutbound(original));
            ClientboundSetEntityDataPacket filtered = out.readOutbound();
            assertEquals(List.of(gear), filtered.packedItems());
            assertEquals(List.of(pitch, gear), original.packedItems());
            assertFalse(out.writeOutbound(new ClientboundSetEntityDataPacket(9, List.of(pitch))));
        } finally {
            out.finishAndReleaseAll();
        }
    }

    @Test void flushesBeforeOverflowTeleportAndRevokeButNeverAfterRemoval() throws Exception {
        var filter = filter();
        var out = new EmbeddedChannel(filter);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var move = new ClientboundMoveEntityPacket.Pos(9, (short)15000, (short)-12, (short)7, true);
            assertFalse(out.writeOutbound(move, move));
            assertTrue(out.writeOutbound(move));
            ClientboundMoveEntityPacket merged = out.readOutbound();
            assertEquals(30000, merged.getXa());
            assertEquals(-24, merged.getYa());
            assertEquals(14, merged.getZa());
            assertTrue(merged.isOnGround());
            buf.writeVarInt(9).writeZero(27);
            var tp = new ClientboundTeleportEntityPacket(buf);
            assertTrue(out.writeOutbound(tp));
            assertEquals(15000, out.<ClientboundMoveEntityPacket>readOutbound().getXa());
            assertSame(tp, out.readOutbound());
            buf.clear();
            buf.writeVarInt(9).writeVarInt(0);
            var seats = new ClientboundSetPassengersPacket(buf);
            assertTrue(out.writeOutbound(move, seats));
            assertEquals(15000, out.<ClientboundMoveEntityPacket>readOutbound().getXa());
            assertSame(seats, out.readOutbound());
            assertFalse(out.writeOutbound(move));
            filter.remove(out);
            out.runPendingTasks();
            assertEquals(15000, out.<ClientboundMoveEntityPacket>readOutbound().getXa());
            out.pipeline().addLast(filter());
            var gone = new ClientboundRemoveEntitiesPacket(9);
            assertTrue(out.writeOutbound(move, gone, move));
            assertSame(gone, out.readOutbound());
            assertSame(move, out.readOutbound());
            assertNull(out.readOutbound());
        } finally {
            buf.release();
            out.finishAndReleaseAll();
        }
    }
}
