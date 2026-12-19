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

    @Test void aConfirmationCannotCrossAnyBindingGeneration() {
        var b = new RVP_DriveLink.Binding(21, ResourceLocation.fromNamespaceAndPath("test","arena"),
                UUID.randomUUID(), 30, 0, 1, 2, 3, 4);
        assertTrue(b.matches(new RVP_DriveLink.Confirm(21, RVP_DriveLink.Signal.BOUND, 1,2,3)));
        assertFalse(b.matches(new RVP_DriveLink.Confirm(22, RVP_DriveLink.Signal.BOUND, 1,2,3)));
        assertFalse(b.matches(new RVP_DriveLink.Confirm(21, RVP_DriveLink.Signal.BOUND, 4,2,3)));
        assertFalse(b.matches(new RVP_DriveLink.Confirm(21, RVP_DriveLink.Signal.BOUND, 1,5,3)));
        assertFalse(b.matches(new RVP_DriveLink.Confirm(21, RVP_DriveLink.Signal.BOUND, 1,2,6)));
    }
}
