package org.ywzj.rvp.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 使用独立测试型号，验证远距雷达跨包更新时不会丢掉朝向、舱门或高度。 */
class S2CRadarTargetHeightsTest {
    @Test void headingAndIndependentBaysSurviveWithoutTerrain() {
        var type = ResourceLocation.fromNamespaceAndPath("test", "airframe");
        var world = ResourceLocation.fromNamespaceAndPath("test", "world");
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            // 同一目标依次开两个、关一个、全部关闭。另一目标只接收相控阵高度。
            for (var open : List.of(List.of(3, 78), List.of(78), List.<Integer>of())) {
                var message = new S2CRadarTargetHeights(world, 15, Map.of(23, 45.5f),
                        Map.of(28, new S2CRadarTargetHeights.Aspect(type, -127.25f, open)));
                S2CRadarTargetHeights.encode(message, buf);
                assertEquals(message, S2CRadarTargetHeights.decode(buf));
                assertFalse(buf.isReadable());
            }
        } finally {
            buf.release();
        }
    }

    @Test void invalidHeadingIsRejected() {
        var id = ResourceLocation.fromNamespaceAndPath("test", "sample");
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            // 非法朝向不得进入方位插值。
            var packet = new S2CRadarTargetHeights(id, 1, Map.of(),
                    Map.of(2, new S2CRadarTargetHeights.Aspect(id, Float.NaN, List.of())));
            S2CRadarTargetHeights.encode(packet, buf);
            assertThrows(DecoderException.class, () -> S2CRadarTargetHeights.decode(buf));
        } finally {
            buf.release();
        }
    }
}
