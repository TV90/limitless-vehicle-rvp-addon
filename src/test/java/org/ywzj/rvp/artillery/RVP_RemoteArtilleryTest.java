package org.ywzj.rvp.artillery;

import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.network.C2SRemoteArtillery;
import org.ywzj.rvp.network.S2CRemoteArtillery;

import static org.junit.jupiter.api.Assertions.*;

/** 地图操作、状态回执及本地与远程共用的待发窗口。 */
class RVP_RemoteArtilleryTest {
    @Test void pendingRequiresFourConsecutiveTicksAndConsumesOnce() {
        // 验证连续对准、不自动补发、取消和超时边界。
        var fire = new RVP_ArtillerySolver.PendingFire();
        fire.request(0);
        for (int tick = 0; tick < 7; tick++) assertFalse(fire.consume(tick, tick != 3));
        assertTrue(fire.consume(7, true));
        assertFalse(fire.consume(8, true));
        fire.request(10);
        fire.cancel();
        assertFalse(fire.active());
        fire.request(20);
        for (int tick = 137; tick <= 140; tick++) assertFalse(fire.consume(tick, true));
        assertFalse(fire.active());
    }

    @Test void mapMessagesRoundTrip() {
        // 覆盖负坐标、空落点、未出解、武器索引及非零版本。
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var point = new Vec3(-300.5, 78, 512.5);
            for (var action : C2SRemoteArtillery.Action.values()) {
                var msg = new C2SRemoteArtillery(14, 9, action, 1,
                        action == C2SRemoteArtillery.Action.CLOSE ? null : point, true, 300);
                msg.encode(buf);
                assertEquals(msg, C2SRemoteArtillery.decode(buf));
            }
            var state = new S2CRemoteArtillery(14, 9, point, List.of(Component.literal("火箭")),
                    0, 4, 0, point, null, Double.NaN, false, true, false, 301);
            state.encode(buf);
            assertEquals(state, S2CRemoteArtillery.decode(buf));
            assertFalse(buf.isReadable());
        } finally {
            buf.release();
        }
    }
}
