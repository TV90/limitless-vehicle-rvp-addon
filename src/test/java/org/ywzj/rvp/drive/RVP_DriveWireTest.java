package org.ywzj.rvp.drive;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RVP_DriveWireTest {
    @Test void rejectsLateModifiedAndPreviousRide() {
        // 回环专服的两条物理路径共用同一凭证及序号空间。
        var wire = new RVP_DriveWire(new byte[32]);
        var frame = new RVP_DriveWire.Input(8, 500, 0x3fff, -15, 271);
        var bytes = wire.encode(frame);
        assertEquals(frame, wire.read(bytes, 7, 849));
        assertNull(wire.read(bytes, 7, 850));
        assertNull(wire.read(bytes, 7, 499));
        assertNull(wire.read(bytes, 8, 501));
        assertNull(wire.read(bytes, 10, 501));
        byte[] different = new byte[32];
        different[0] = 1;
        assertNull(new RVP_DriveWire(different).read(bytes, 0, 500));
        assertNull(wire.read(Arrays.copyOf(bytes, bytes.length + 1), 0, 500));
        assertNull(wire.read(Arrays.copyOf(bytes, bytes.length - 1), 0, 500));
        bytes[17] ^= 1;
        assertNull(wire.read(bytes, 0, 500));
        assertNull(wire.read(wire.encode(new RVP_DriveWire.Input(1, 500, 0, Float.NaN, 0)), 0, 500));
        assertNull(wire.read(wire.encode(new RVP_DriveWire.Input(1, 500, 0x4000, 1, 1)), 0, 500));
    }

    @Test void onlySignedProgressKeepsUdpAlive() {
        // 旧回执、尚未发送的序号及篡改都不能延长 UDP 有效期。
        var wire = new RVP_DriveWire(new byte[32]);
        byte[] ack = wire.ack(4);
        assertEquals(4, wire.acknowledged(ack, 2, 5));
        assertEquals(5, wire.acknowledged(ack, 5, 5));
        assertEquals(2, wire.acknowledged(ack, 2, 3));
        assertNull(wire.read(ack, 0, 30));
        ack[2] ^= 1;
        assertEquals(2, wire.acknowledged(ack, 2, 5));
    }
}
