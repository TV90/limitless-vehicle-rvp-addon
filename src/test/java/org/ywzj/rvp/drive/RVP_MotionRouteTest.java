package org.ywzj.rvp.drive;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.VecDeltaCodec;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RVP_MotionRouteTest {
    @Test void onlyExternalObserversCanBridgeOneMissedFiveHzSample() {
        assertFalse(RVP_MotionRoute.stalled(425_000_000L, true, false));
        assertTrue(RVP_MotionRoute.stalled(500_000_000L, true, false));
        assertTrue(RVP_MotionRoute.stalled(250_000_000L, false, false));
        assertTrue(RVP_MotionRoute.stalled(250_000_000L, true, true));
        var sample = new RVP_DriveSnapshot(1, 2, 3, 4, 1000, 0, 0,0,0,0,0,0,0,0,0,false);
        assertFalse(sample.fresh(1251));
    }

    @Test void observerHasNoInputAndUsesDistanceForPriority() {
        var near = RVP_ObserverMotion.Tier.NEAR;
        var normal = RVP_ObserverMotion.Tier.ORDINARY;
        assertEquals(RVP_ObserverMotion.Tier.PASSENGER, RVP_ObserverMotion.tier(true, 0, 0, null));
        assertEquals(near, RVP_ObserverMotion.tier(false, 64*64, .05, null));
        assertEquals(normal, RVP_ObserverMotion.tier(false, 65*65, .05, null));
        assertEquals(near, RVP_ObserverMotion.tier(false, 65*65, .01, near));
        assertEquals(normal, RVP_ObserverMotion.tier(false, 73*73, .05, near));
        assertEquals(normal, RVP_ObserverMotion.tier(false, 16, .01, normal));
        assertNull(RVP_ObserverMotion.tier(false, 1, 0, near));
        assertEquals(normal, RVP_ObserverMotion.tier(false, 129*129, .0025, null));
        assertEquals(normal, RVP_ObserverMotion.tier(false, 256*256, .000625, normal));
        assertNull(RVP_ObserverMotion.tier(false, 256*256, .000625, null));
        assertNull(RVP_ObserverMotion.tier(false, 129*129, 0, normal));
        var b = new RVP_DriveLink.Binding(3, new net.minecraft.resources.ResourceLocation("rvp", "arena"),
                java.util.UUID.randomUUID(), 14, -1, 0, 5, 6, 8, false);
        var open = new RVP_ObserverMotion.Notice(b, 111, true);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            RVP_ObserverMotion.Notice.encode(open, buf);
            assertEquals(open, RVP_ObserverMotion.Notice.decode(buf));
            assertTrue(b.observer());
            assertFalse(b.matches(new RVP_DriveLink.Confirm(3, RVP_DriveLink.Signal.BOUND, 1, 5, 6)));
            buf.readerIndex(0);
            buf.setByte(buf.writerIndex()-1, 2);
            assertThrows(IllegalArgumentException.class, () -> RVP_ObserverMotion.Notice.decode(buf));
        } finally { buf.release(); }
    }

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
