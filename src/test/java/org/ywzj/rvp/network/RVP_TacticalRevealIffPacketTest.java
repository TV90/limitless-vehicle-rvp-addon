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
import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.client.state.RVP_ClientIff;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
            RVP_ClientIff.disconnect();
        }
    }

    @Test
    void allMapPacketsCarryObserverScopeAndUnknown() {
        initialize();
        var scope = new RVP_IffScope(UUID.randomUUID(), 912);
        var msg = new S2CTacticalRevealSnapshot();
        msg.scope = scope;
        msg.ownEntityIds = List.of(1, 2);
        msg.friendlyEntityIds = List.of(3);
        msg.hostileEntityIds = List.of(4);
        var remote = new S2CRemoteAmmoSnapshot();
        remote.scope = scope;
        remote.entries = List.of(new S2CRemoteAmmoSnapshot.Entry(5, null, "test", RVP_EnumWeaponKind.MISSILE,
                S2CRemoteAmmoSnapshot.Affiliation.UNKNOWN, false, 0, 0, 0, 0, 0, null, null, false),
                new S2CRemoteAmmoSnapshot.Entry(6, null, "own", RVP_EnumWeaponKind.MISSILE,
                        S2CRemoteAmmoSnapshot.Affiliation.OWN, false, 1, 2, 3, 4, 5, Vec3.ZERO, -31, true),
                new S2CRemoteAmmoSnapshot.Entry(7, null, "memory", RVP_EnumWeaponKind.MISSILE,
                        S2CRemoteAmmoSnapshot.Affiliation.OWN, false, 0, 2, 3, 4, 0, Vec3.ZERO, null, false));
        var proxy = new S2CHbmMissileSnapshot();
        proxy.scope = scope;
        proxy.entries = List.of(new S2CHbmMissileSnapshot.Entry(6, S2CHbmMissileSnapshot.Affiliation.UNKNOWN,
                1, 2, 3, 0, 0, 0, 0, Vec3.ZERO));
        var block = new S2CMarkedBlockSync();
        block.scope = scope;
        var external = new S2CExternalRadarSnapshot();
        external.scope = scope;
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            // 连续编解码以发现前后两个包的字段边界或枚举不一致。
            S2CTacticalRevealSnapshot.encode(msg, buffer);
            S2CRemoteAmmoSnapshot.encode(remote, buffer);
            S2CHbmMissileSnapshot.encode(proxy, buffer);
            S2CMarkedBlockSync.encode(block, buffer);
            S2CExternalRadarSnapshot.encode(external, buffer);
            var snapshot = S2CTacticalRevealSnapshot.decode(buffer);
            assertEquals(scope, snapshot.scope);
            assertEquals(msg.ownEntityIds, snapshot.ownEntityIds);
            assertEquals(msg.hostileEntityIds, snapshot.hostileEntityIds);
            var decodedRemote = S2CRemoteAmmoSnapshot.decode(buffer);
            assertEquals(scope, decodedRemote.scope);
            assertEquals(remote.entries, decodedRemote.entries);
            var decodedProxy = S2CHbmMissileSnapshot.decode(buffer);
            assertEquals(scope, decodedProxy.scope);
            assertEquals(proxy.entries, decodedProxy.entries);
            assertEquals(scope, S2CMarkedBlockSync.decode(buffer).scope);
            assertEquals(scope, S2CExternalRadarSnapshot.decode(buffer).scope);
            assertEquals(0, buffer.readableBytes());
            // 伪造超大计数，必须在申请内存前拒绝。
            buffer.writeResourceLocation(msg.dimension);
            scope.write(buffer);
            buffer.writeVarInt(Integer.MAX_VALUE);
            assertThrows(io.netty.handler.codec.DecoderException.class, () -> S2CTacticalRevealSnapshot.decode(buffer));
        } finally {
            buffer.release();
        }
    }
}
