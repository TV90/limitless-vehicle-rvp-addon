package org.ywzj.rvp.drive;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.drive.RVP_DriveWire.Mode;
import static org.junit.jupiter.api.Assertions.*;

class RVP_DriveWireTest {
    @Test void tcpOnlyNeedsAnExplicitMatchingGrantAndNeverAllowsDatagrams() {
        // 双开优先禁用 UDP，单独设置端口也不能把纯 TCP 变为 UDP 试验。
        assertEquals(Mode.NATIVE, Mode.select(false, false));
        assertEquals(Mode.UDP_TEST, Mode.select(false, true));
        assertEquals(Mode.TCP_ONLY, Mode.select(true, false));
        assertEquals(Mode.TCP_ONLY, Mode.select(true, true));
        assertTrue(Mode.TCP_ONLY.accepts(true, false, 0, 0, 5000));
        assertTrue(Mode.TCP_ONLY.accepts(false, true, 25568, 0, 5000));
        assertFalse(Mode.TCP_ONLY.accepts(false, false, 0, 0, 5000));
        assertFalse(Mode.TCP_ONLY.accepts(true, false, 0, 49152, 0));
        assertFalse(Mode.TCP_ONLY.accepts(false, true, 25568, 25568, 5000));
        assertFalse(Mode.UDP_TEST.accepts(true, false, 0, 0, 5000));
        assertFalse(Mode.NATIVE.accepts(true, false, 0, 0, 5000));
        assertFalse(Mode.NATIVE.accepts(true, false, 0, 49152, 0));
    }

    @Test void aRevokeCannotGrantTcpEvenWithBothSwitchesSet() {
        for (var mode : Mode.values()) {
            // 所有模式都须拒绝撤销包和异常时间戳。
            assertFalse(mode.accepts(true, false, 0, 0, 0));
            assertFalse(mode.accepts(false, true, 25568, 0, 0));
            assertFalse(mode.accepts(true, false, 0, 0, -1));
        }
    }

    @Test void fixedPortRequiresExplicitAgreementAndSecureRemotePeer() {
        assertTrue(Mode.UDP_TEST.accepts(true, false, 0, 49152, 0));
        assertFalse(Mode.UDP_TEST.accepts(false, true, 0, 49152, 0));
        assertFalse(Mode.UDP_TEST.accepts(false, false, 25568, 25568, 1));
        assertFalse(Mode.UDP_TEST.accepts(false, true, 25568, 25569, 1));
        assertFalse(Mode.UDP_TEST.accepts(false, true, 25568, 25568, 0));
        assertTrue(Mode.UDP_TEST.accepts(false, true, 25568, 25568, 1));
    }

    @Test void remoteClockIgnoresHostEpochAndDoesNotReviveLateInput() {
        var clock = new RVP_DriveClock();
        long local = -30_000_000_000L;
        // 本机单调时钟可以是负数，与专服起点无关。
        clock.sync(5000, local);
        assertEquals(5000, clock.estimate(local));
        // 延迟很大的校准样本不能倒拨，随后更快的下行可以校正初始偏差。
        clock.sync(5100, local + 1_000_000_000L);
        assertEquals(5999, clock.estimate(local + 1_000_000_000L));
        clock.sync(6100, local + 1_000_000_000L);
        var sent = new RVP_DriveWire.Input(1, clock.estimate(local + 1_000_000_000L), 8, 0, 0);
        assertTrue(sent.fresh(6449));
        assertFalse(sent.fresh(6450));
        clock.sync(8200, local + 3_000_000_000L);
        assertFalse(sent.fresh(8200));
    }

    @Test void sharedPortRejectsRetaggedInputAndOldSession() {
        var a = new RVP_DriveWire(new byte[32]);
        var key = new byte[32];
        key[31] = 1;
        var b = new RVP_DriveWire(key);
        var bytes = a.encode(new RVP_DriveWire.Input(2, 100, 8, 1, 2));
        assertEquals(a.session, java.nio.ByteBuffer.wrap(bytes).getLong());
        assertNotEquals(a.session, b.session);
        assertNull(b.read(bytes, 0, 101));
        java.nio.ByteBuffer.wrap(bytes).putLong(b.session);
        assertNull(b.read(bytes, 0, 101));
        assertNull(a.read(bytes, 0, 101));
        assertEquals(0, b.acknowledged(a.ack(2), 0, 2));
    }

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
