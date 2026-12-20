package org.ywzj.rvp.drive;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.AEADBadTagException;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.drive.RVP_DriveDatagram.Kind.*;

class RVP_DriveDatagramTest {
    /** 两个方向分别使用不同测试密钥。 */
    private final byte[] keys = new byte[32];

    @Test void loginExchangesOnlyPublicKeysAndDerivesBothRoutes() throws Exception {
        var server = new RVP_DriveKeys();
        var client = new RVP_DriveKeys();
        byte[] offer = server.publicKey();
        byte[] reply = client.publicKey();
        assertEquals(RVP_DriveKeys.PUBLIC_BYTES, offer.length);
        var up = client.agree(17, offer, false);
        var down = server.agree(17, reply, true);
        assertEquals(42, down.open(up.seal(PING, 42)).value());
        assertEquals(43, up.open(down.seal(CHALLENGE, 43)).value());
        assertThrows(java.security.GeneralSecurityException.class, () -> server.agree(17, reply, true));
        assertThrows(java.security.GeneralSecurityException.class,
                () -> new RVP_DriveKeys().agree(17, new byte[RVP_DriveKeys.PUBLIC_BYTES], false));

        // 主连接可见的上车随机数不能直接充当签名密钥，换车后旧输入应无效。
        byte[] nonce = new byte[32];
        var input = new RVP_DriveWire.Input(1, 100, 8, 1, 2);
        var bytes = client.driving(nonce).encode(input);
        assertEquals(input, server.driving(nonce).read(bytes, 0, 101));
        assertNull(new RVP_DriveWire(nonce).read(bytes, 0, 101));
        nonce[0] = 1;
        assertNull(server.driving(nonce).read(bytes, 0, 101));
    }

    @Test void onlyAuthenticatedProgressMovesTheWindow() throws Exception {
        keys[31] = 1;
        var client = new RVP_DriveDatagram(23, keys, false);
        var server = new RVP_DriveDatagram(23, keys, true);
        var login = client.seal(PING, 17);
        assertNull(client.open(login.duplicate()));
        var changed = login.array().clone();
        changed[changed.length - 1] ^= 1;
        assertThrows(AEADBadTagException.class, () -> server.open(ByteBuffer.wrap(changed)));
        assertNull(server.open(login.duplicate().limit(login.limit() - 1)));
        assertNull(server.open(ByteBuffer.wrap(Arrays.copyOf(changed, changed.length + 1))));
        assertEquals(17, server.open(login.duplicate()).value());
        assertNull(server.open(login.duplicate()));
        var challenge = server.seal(CHALLENGE, 42);
        assertEquals(42, client.open(challenge.duplicate()).value());
        assertNull(client.open(challenge));
        var proof = client.seal(PROOF, 42);
        assertEquals(PROOF, server.open(proof).kind());
        assertEquals(2, client.open(server.seal(READY, 2)).value());
        // 新登录即使碰到同一分派号，也不能认证旧连接的包。
        keys[0] = 2;
        var replacement = new RVP_DriveDatagram(23, keys, true);
        assertThrows(AEADBadTagException.class, () -> replacement.open(login));
    }

    @Test void boundedReorderingIsIndependentOfVehicleProgress() throws Exception {
        var client = new RVP_DriveDatagram(1, keys, false);
        var server = new RVP_DriveDatagram(1, keys, true);
        var oldest = client.seal(PING, 1);
        var recent = client.seal(PING, 2);
        for (int n=3; n<65; ++n) client.seal(PING, n);
        assertEquals(65, server.open(client.seal(PING, 65)).sequence());
        assertEquals(2, server.open(recent.duplicate()).sequence());
        assertNull(server.open(recent));
        assertNull(server.open(oldest));
    }

    @Test void authenticatedUplinkSharesReplayWindowButKeepsInputAndEventsIndependent() throws Exception {
        var client = new RVP_DriveDatagram(1, keys, false);
        var server = new RVP_DriveDatagram(1, keys, true);
        var held = new RVP_DriveWire.Input(31, 100, 5, 4, -30);
        var late = client.sealInput(2, held);
        assertEquals(67, late.remaining());
        var release = new RVP_DriveWire.Input(32, 150, 0, 4, -30);
        var newest = client.sealInput(2, release);
        var corrupt = java.nio.ByteBuffer.wrap(newest.array().clone());
        corrupt.put(20, (byte)(corrupt.get(20) ^ 1));
        assertThrows(AEADBadTagException.class, () -> server.openInput(corrupt));
        assertEquals(new RVP_DriveDatagram.Command(2, release), server.openInput(newest.duplicate()));
        assertNull(server.openInput(newest));
        assertFalse(server.openInput(late).input().valid(32, 180));
        assertFalse(release.valid(31, 500));
        assertFalse(new RVP_DriveWire.Input(33, 150, 0, Float.NaN, 0).valid(32, 155));
        assertEquals(new RVP_DriveDatagram.Applied(2, 32), client.openApplied(server.sealApplied(2, 32)));
        var event = new RVP_DriveAction(2, 1, 170, RVP_DriveAction.Type.ENGINE);
        var packet = client.sealAction(event);
        assertEquals(event, server.openAction(packet.duplicate()));
        assertNull(server.openAction(packet));
        assertThrows(java.security.GeneralSecurityException.class, () -> server.sealInput(2, release));
    }

    @Test void aConfirmationCannotCrossAnyBindingGeneration() {
        var b = new RVP_DriveLink.Binding(21, ResourceLocation.fromNamespaceAndPath("test","arena"),
                UUID.randomUUID(), 30, 0, 1, 2, 3, 4, true);
        assertTrue(b.matches(new RVP_DriveLink.Confirm(21, RVP_DriveLink.Signal.BOUND, 1,2,3)));
        assertFalse(b.matches(new RVP_DriveLink.Confirm(22, RVP_DriveLink.Signal.BOUND, 1,2,3)));
        assertFalse(b.matches(new RVP_DriveLink.Confirm(21, RVP_DriveLink.Signal.BOUND, 4,2,3)));
        assertFalse(b.matches(new RVP_DriveLink.Confirm(21, RVP_DriveLink.Signal.BOUND, 1,5,3)));
        assertFalse(b.matches(new RVP_DriveLink.Confirm(21, RVP_DriveLink.Signal.BOUND, 1,2,6)));
    }

    private static RVP_DriveSnapshot sample(double x, double vx, float yaw) {
        return new RVP_DriveSnapshot(31, 0x100000001L, 0x200000002L, 45, 0x300000003L, 0x400000004L,
                x, 100.25, -1024, vx, 0.25, -32, -10.5f, yaw, 359.999f, true);
    }

    @Test void pairedMotionIsOneAuthenticatedDownlinkAndNeverEchoesNeighbourInput() throws Exception {
        var server = new RVP_DriveDatagram(23, keys, true);
        var client = new RVP_DriveDatagram(23, keys, false);
        var self = sample(1, 2, 0);
        var other = new RVP_DriveSnapshot(32, 9, 10, 50, self.sentMs(), 0,
                2, 3, 4, 0, 0, 0, 0, 0, 0, true);
        var packet = server.sealPair(self, other);
        assertEquals(163, packet.remaining());
        assertNull(client.openMotion(packet.duplicate()));
        assertNull(client.openPair(packet.duplicate().limit(162)));
        assertNull(server.openPair(packet.duplicate()));
        var pair = client.openPair(packet.duplicate());
        assertEquals(self.input(), pair.self().input());
        assertEquals(other, pair.observed());
        assertNull(client.openPair(packet));
        assertThrows(IllegalArgumentException.class, () -> server.sealPair(other, self));
        assertThrows(IllegalArgumentException.class, () -> server.sealPair(other, other));
    }

    @Test void controlAndMotionShareDownlinkProgress() throws Exception {
        keys[31] = 1;
        var client = new RVP_DriveDatagram(23, keys, false);
        var server = new RVP_DriveDatagram(23, keys, true);
        var state = sample(-524288, 31.999, 179.999f);
        assertThrows(java.security.GeneralSecurityException.class, () -> client.sealMotion(state));
        var packet = server.sealMotion(state);
        assertEquals(98, packet.remaining());
        assertNull(server.openMotion(packet.duplicate()));
        assertNull(client.open(packet.duplicate()));
        assertNull(client.openMotion(packet.duplicate().limit(packet.limit() - 1)));
        assertNull(client.openMotion(ByteBuffer.wrap(Arrays.copyOf(packet.array(), packet.limit() + 1))));
        var changed = packet.array().clone();
        changed[17] ^= 1;
        assertThrows(AEADBadTagException.class, () -> client.openMotion(ByteBuffer.wrap(changed)));
        // 先到探测，后到运动。已认证的快照仍在窗口内，但同一数据报只准消费一次。
        var ready = client.open(server.seal(READY, 1));
        assertEquals(2, ready.sequence());
        var received = client.openMotion(packet.duplicate());
        assertEquals(state.entity(), received.entity());
        assertEquals(state.tracking(), received.tracking());
        assertEquals(state.motion(), received.motion());
        assertEquals(state.tick(), received.tick());
        assertEquals(state.sentMs(), received.sentMs());
        assertEquals(state.input(), received.input());
        assertEquals(state.grounded(), received.grounded());
        assertEquals(state.x(), received.x());
        assertEquals(state.vx(), received.vx(), .5 / 1024);
        assertEquals(0, Math.IEEEremainder(received.yaw() - state.yaw(), 360), 180.0 / 65536);
        assertEquals(0, received.bank(), 180.0 / 65536);
        assertNull(client.openMotion(packet));
        // 后续控制报文也会淘汰窗口之外的运动帧。
        var stale = server.sealMotion(state);
        for (int i = 0; i < 64; i++) client.open(server.seal(READY, i));
        assertNull(client.openMotion(stale));
    }

    @Test void invalidOrStaleMotionCannotWrap() {
        var state = sample(123.456, -32, -180);
        var body = state.encode();
        assertEquals(state.x(), RVP_DriveSnapshot.decode(ByteBuffer.wrap(body)).x(), .5 / 4096);
        body[body.length - 1] = 2;
        assertNull(RVP_DriveSnapshot.decode(ByteBuffer.wrap(body)));
        assertThrows(IllegalArgumentException.class, () -> sample(524288, 0, 0).encode());
        assertFalse(sample(0, 32, 0).encodable());
        assertFalse(sample(Double.NaN, 0, 0).encodable());
        assertFalse(sample(0, 0, Float.POSITIVE_INFINITY).encodable());
        assertTrue(state.fresh(state.sentMs() - 100));
        assertFalse(state.fresh(state.sentMs() - 101));
        assertTrue(state.fresh(state.sentMs() + 250));
        assertFalse(state.fresh(state.sentMs() + 251));
    }
}
