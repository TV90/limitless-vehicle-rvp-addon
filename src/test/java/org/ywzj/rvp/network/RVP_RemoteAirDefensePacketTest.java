package org.ywzj.rvp.network;

import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 防空操作和回执保留虚拟目标负编号、空锁及跨多个字节的版本。 */
class RVP_RemoteAirDefensePacketTest {
    @Test void roundTrip() {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            // 每种操作及空快照都必须准确消费自己的字节。
            for (var action : C2SRemoteAirDefense.Action.values()) {
                var request = new C2SRemoteAirDefense(260, 14, action, 1, -23, 31000);
                request.encode(buf);
                assertEquals(request, C2SRemoteAirDefense.decode(buf));
            }
            var tracking = new S2CRemoteAirDefense(260, 14, List.of(Component.literal("防空")),
                    0, 2, 50, -23, Integer.MIN_VALUE, true, 31000);
            for (var state : List.of(tracking, S2CRemoteAirDefense.EMPTY)) {
                state.encode(buf);
                assertEquals(state, S2CRemoteAirDefense.decode(buf));
            }
            assertFalse(buf.isReadable());
        } finally {
            buf.release();
        }
    }
}
