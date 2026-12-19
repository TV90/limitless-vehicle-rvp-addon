package org.ywzj.rvp.drive;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.VecDeltaCodec;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RVP_MotionRouteTest {
    @Test void onlyTransportFallbackReducesShadowCadence() {
        assertEquals(10, RVP_MotionRoute.shadowTicks(RVP_MotionRoute.Reason.LOSS));
        assertEquals(10, RVP_MotionRoute.shadowTicks(RVP_MotionRoute.Reason.STOP));
        assertEquals(1, RVP_MotionRoute.shadowTicks(RVP_MotionRoute.Reason.CORRECTION));
        assertEquals(1, RVP_MotionRoute.shadowTicks(RVP_MotionRoute.Reason.UDP));
    }

    @Test void restoreUsesTrackingBaseRatherThanDisplayPosition() {
        // 车已移动，服务端跟踪器还以先前位置为原点，零位移轴须保留原始 double。
        var origin = new Vec3(-18.123456789, 2.125, 4);
        var state = new RVP_DriveSnapshot(1, 2, 4, 100, 1100, 20, -17, 2.25, 4,
                .1, 0, .2, 15, -179.98f, 1, true);
        var marker = new RVP_MotionRoute(42, 3, RVP_MotionRoute.Reason.LOSS, origin, state, 398);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            RVP_MotionRoute.encode(marker, buf);
            var decoded = RVP_MotionRoute.decode(buf);
            assertEquals(marker, decoded);
            var codec = new VecDeltaCodec();
            codec.setBase(decoded.base());
            assertEquals(new Vec3(origin.x, 2.25, 3.5), codec.decode(0, 512, -2048));
            buf.readerIndex(0);
            buf.setLong(8, 4);
            assertThrows(IllegalArgumentException.class, () -> RVP_MotionRoute.decode(buf));
        } finally { buf.release(); }
    }
}
