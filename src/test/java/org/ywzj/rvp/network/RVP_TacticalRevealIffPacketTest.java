package org.ywzj.rvp.network;

import io.netty.buffer.Unpooled;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.client.state.RVP_ClientTacticalRevealState;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.environment;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.initialize;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.write;

class RVP_TacticalRevealIffPacketTest {
    @Test
    void updatesFriendlyContactsIndependentlyOfTargetReveal() {
        initialize();
        var snapshot = new S2CTacticalRevealSnapshot();
        snapshot.friendlyEntityIds = List.of(237);
        var level = environment(ClientLevel.class);
        write(Level.class, level, "dimension", Level.OVERWORLD);
        var viewer = environment(LocalPlayer.class);
        var remoteVehicle = environment(TrackedVehicle.class);
        write(Entity.class, viewer, "level", level);
        write(Entity.class, remoteVehicle, "level", level);
        remoteVehicle.setId(237);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            S2CTacticalRevealSnapshot.encode(snapshot, buffer);
            var decoded = S2CTacticalRevealSnapshot.decode(buffer);
            assertEquals(snapshot.friendlyEntityIds, decoded.friendlyEntityIds);
            assertEquals(0, buffer.readableBytes());
            RVP_ClientTacticalRevealState.applySnapshot(level, decoded);
            assertTrue(RVP_ClientTacticalRevealState.isFriendly(decoded.dimension, 237));
            assertTrue(RVP_ClientTacticalRevealState.isFriendlyContact(viewer, remoteVehicle));
            assertFalse(RVP_ClientTacticalRevealState.isVisible(decoded.dimension, 237));
            RVP_ClientTacticalRevealState.applySnapshot(level, new S2CTacticalRevealSnapshot());
            assertFalse(RVP_ClientTacticalRevealState.isFriendly(decoded.dimension, 237));
            assertFalse(RVP_ClientTacticalRevealState.isFriendlyContact(viewer, remoteVehicle));
        } finally {
            buffer.release();
            RVP_ClientTacticalRevealState.clear();
        }
    }
}
