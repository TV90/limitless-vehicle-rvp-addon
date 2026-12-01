package org.ywzj.rvp.network;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** 固定共享告警包的字段顺序、两个实体编号的 VarInt 编码和五个线上类型码。 */
class S2CMissileTrackAlertTest {
    private static Stream<Arguments> alertTypes() {
        return Stream.of(
                arguments(S2CMissileTrackAlert.TYPE_ARH, 1),
                arguments(S2CMissileTrackAlert.TYPE_AIR, 2),
                arguments(S2CMissileTrackAlert.TYPE_IR, 3),
                arguments(S2CMissileTrackAlert.TYPE_HITL_TV, 4),
                arguments(S2CMissileTrackAlert.TYPE_LASER, 5));
    }

    @ParameterizedTest
    @MethodSource("alertTypes")
    void keepsWireFormatForExistingClients(byte type, int wireType) {
        // 300 占两字节，16385 占三字节；互换发射者与目标或改用定长整数都会改变样本。
        byte[] expected = {(byte) 0xAC, 0x02, (byte) 0x81, (byte) 0x80, 0x01, (byte) wireType};
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            S2CMissileTrackAlert.encode(new S2CMissileTrackAlert(300, 16385, type), buffer);
            assertArrayEquals(expected, ByteBufUtil.getBytes(buffer));

            // 从预先写定的字节独立解码，再用上面已核准的编码器读出包内字段。
            buffer.clear();
            buffer.writeBytes(expected);
            var decoded = S2CMissileTrackAlert.decode(buffer);
            assertEquals(0, buffer.readableBytes());
            buffer.clear();
            S2CMissileTrackAlert.encode(decoded, buffer);
            assertArrayEquals(expected, ByteBufUtil.getBytes(buffer));
        } finally {
            buffer.release();
        }
    }
}
