package org.ywzj.rvp.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.entity.gunner.ai.profile.RVP_EnumGunnerFaction;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.initialize;

/** 远距姿态仍能同步，但活动对局不能顺带传出固定档案的敌我标签。 */
class S2CGunnerVehicleSyncTest {
    @Test
    void matchSuppressesProfileAndPreservesPose() {
        // 初始化游戏注册表，运行生产编解码。
        initialize();
        var pose = new S2CGunnerVehicleSync.Entry(123, 91.5F, -6F, RVP_EnumGunnerFaction.ENEMY);
        for (var scope : List.of(RVP_IffScope.DEFAULT, new RVP_IffScope(UUID.randomUUID(), 7))) {
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                // 即使误传固定档案，编码端也不能向对局客户端发布。
                var packet = new S2CGunnerVehicleSync(Level.OVERWORLD.location(), scope, List.of(pose));
                S2CGunnerVehicleSync.encode(packet, buffer);
                var decoded = S2CGunnerVehicleSync.decode(buffer);
                assertEquals(scope, decoded.scope);
                assertEquals(List.of(scope.managed() ? new S2CGunnerVehicleSync.Entry(123, 91.5F, -6F, null) : pose),
                        decoded.entries);
                assertEquals(0, buffer.readableBytes());
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    void refusesTruncatedEntriesBeforeAllocation() {
        // 构造只有头部、没有车辆记录的截断包。
        initialize();
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeResourceLocation(Level.OVERWORLD.location());
            RVP_IffScope.DEFAULT.write(buffer);
            buffer.writeVarInt(Integer.MAX_VALUE);
            assertThrows(DecoderException.class, () -> S2CGunnerVehicleSync.decode(buffer));
        } finally {
            buffer.release();
        }
    }
}
