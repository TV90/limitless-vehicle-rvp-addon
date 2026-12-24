package org.ywzj.rvp.client.state;

import io.netty.buffer.Unpooled;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.network.S2CRadarOcclusion;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.environment;

/** 客户端只接受当前世界/观察载具的遮挡名单，超时后不再继续隐藏目标。 */
class RVP_ClientRadarOcclusionTest {
    @AfterEach
    void reset() {
        RVP_ClientRadarOcclusion.clear();
    }

    @Test
    void snapshotAppliesOnlyToMatchingObserverAndExpiresAfterThirtyTicks() {
        RVP_ProjectileSimulationBootstrap.initialize();
        ClientLevel level = environment(TestLevel.class);
        ((TestLevel) level).time = 100;
        RVP_ClientRadarOcclusion.applySnapshot(level, 7, 100, Map.of("search", Set.of(5, 6)));

        assertTrue(RVP_ClientRadarOcclusion.isOccluded(level, 7, "search", 5));
        assertFalse(RVP_ClientRadarOcclusion.isOccluded(level, 8, "search", 5));
        assertFalse(RVP_ClientRadarOcclusion.isOccluded(level, 7, "track", 5));
        assertFalse(RVP_ClientRadarOcclusion.isOccluded(level, 7, "search", 9));

        ((TestLevel) level).time = 130;
        assertTrue(RVP_ClientRadarOcclusion.isOccluded(level, 7, "search", 5));
        ((TestLevel) level).time = 131;
        assertFalse(RVP_ClientRadarOcclusion.isOccluded(level, 7, "search", 5));
    }

    @Test
    void packetRoundTripPreservesRadarAndTargetSets() {
        var message = new S2CRadarOcclusion(ResourceLocation.tryParse("minecraft:overworld"), 12,
                Map.of("search", Set.of(3, 9), "track", Set.of(4)));
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            S2CRadarOcclusion.encode(message, buffer);
            assertEquals(message, S2CRadarOcclusion.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    private static final class TestLevel extends ClientLevel {
        private long time;
        private TestLevel() { super(null, null, null, null, 2, 2, null, null, false, 0); }
        @Override public long getGameTime() { return time; }
    }
}
