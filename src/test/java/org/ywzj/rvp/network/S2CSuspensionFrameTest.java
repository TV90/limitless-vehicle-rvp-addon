package org.ywzj.rvp.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.api.custom.sync.SyncDataSerializers;
import org.ywzj.vehicle.custom.sync.SyncDataEntry;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class S2CSuspensionFrameTest {
    @Test void keepsBothVersionsAndContactEdges() {
        var travel = new SyncDataEntry<>(3, SyncDataSerializers.FLOAT, .125f, 152);
        var a = new S2CSuspensionFrame.Wheel(1, travel, new SyncDataEntry<>(4, SyncDataSerializers.BOOLEAN, true, 31));
        var b = new S2CSuspensionFrame.Wheel(2, travel, new SyncDataEntry<>(4, SyncDataSerializers.BOOLEAN, false, 32));
        var c = new S2CSuspensionFrame.Wheel(4, travel, null);
        var frame = new S2CSuspensionFrame(447, UUID.randomUUID(), List.of(a,b,c));
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            S2CSuspensionFrame.encode(frame, buf);
            assertEquals(frame, S2CSuspensionFrame.decode(buf));
            buf.readerIndex(0);
            buf.writeByte(1);
            assertThrows(DecoderException.class, () -> S2CSuspensionFrame.decode(buf));
            buf.clear();
            S2CSuspensionFrame.encode(new S2CSuspensionFrame(447, frame.vehicle(), List.of(a,a)), buf);
            assertThrows(DecoderException.class, () -> S2CSuspensionFrame.decode(buf));
        } finally {
            buf.release();
        }
    }
}
