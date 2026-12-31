package org.ywzj.rvp.artillery;

import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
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

    @Test void remoteForwardsFirstValidPredictionOnlyOnceAndServerOwnsTheWait() {
        var client = new RVP_ArtillerySolver.PendingFire();
        var server = new RVP_ArtillerySolver.PendingFire();
        client.request(1);
        assertFalse(client.forward(1, false));
        assertTrue(client.forward(2, true));
        assertFalse(client.forward(3, true));
        // 服务器到位计数不受客户端已观察的预演帧影响。
        server.request(2);
        for (int tick = 2; tick < 5; tick++) assertFalse(server.consume(tick, true));
        assertTrue(server.consume(5, true));
        assertFalse(server.consume(6, true));
        client.request(10);
        client.cancel();
        assertFalse(client.forward(11, true));
        client.request(20);
        assertFalse(client.forward(140, true));
    }

    @Test void mapMessagesRoundTrip() {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var point = new Vec3(-300.5, 78, 512.5);
            for (var action : C2SRemoteArtillery.Action.values()) {
                boolean aim = action == C2SRemoteArtillery.Action.AIM || action == C2SRemoteArtillery.Action.FIRE;
                var msg = new C2SRemoteArtillery(14, 9, action, 1, 300, aim ? -25 : 0, aim ? -36 : 0,
                        action == C2SRemoteArtillery.Action.FIRE ? point : null);
                msg.encode(buf);
                assertEquals(msg, C2SRemoteArtillery.decode(buf));
            }
            var mount = new S2CRemoteArtillery.Mount(ResourceLocation.parse("rvp:test"), ResourceLocation.parse("rvp:w"),
                    3, 7, 2, List.of(Component.literal("火箭")));
            var pose = new S2CRemoteArtillery.Pose(point, new Vec3(.125, 0, -.5), 1, 90, 0, 0, 12, -30, 0);
            for (var state : List.of(new S2CRemoteArtillery(14, 9, mount, pose, 0, 4, 0, false, 301),
                    new S2CRemoteArtillery(14, 9, null, pose, 0, 3, 15, true, 303), S2CRemoteArtillery.revoke())) {
                state.encode(buf);
                assertEquals(state, S2CRemoteArtillery.decode(buf));
            }
            assertFalse(buf.isReadable());
        } finally {
            buf.release();
        }
    }

    @Test void serverRejectsNonFiniteAnglesAndMechanicalOverrun() {
        var limits = new RVP_ArtillerySolver.Limits(-35, 30, -5, 62);
        assertTrue(RVP_RemoteArtillery.withinLimits(limits, -35, -62));
        assertTrue(RVP_RemoteArtillery.withinLimits(limits, 30, 5));
        assertFalse(RVP_RemoteArtillery.withinLimits(limits, 31, 0));
        assertFalse(RVP_RemoteArtillery.withinLimits(limits, 0, -63));
        assertFalse(RVP_RemoteArtillery.withinLimits(limits, Float.NaN, 0));
        assertFalse(RVP_RemoteArtillery.withinLimits(limits, 0, Float.POSITIVE_INFINITY));
    }

    @Test void poseNoiseIsSuppressedButCumulativeMovementIsNot() {
        var pose = pose(0);
        assertFalse(RVP_RemoteArtillery.moved(pose, pose(.001)));
        assertTrue(RVP_RemoteArtillery.moved(pose, pose(.03)));
    }

    private static S2CRemoteArtillery.Pose pose(double z) {
        return new S2CRemoteArtillery.Pose(new Vec3(0, 0, z), Vec3.ZERO, 0, 0, 0, 0, 0, -60, 0);
    }
}
