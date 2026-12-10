package org.ywzj.rvp.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.client.state.RVP_ClientTacticalRevealState;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_TacticalRevealIffPacketTest {
    @Test
    void updatesFriendlyContactsIndependentlyOfTargetReveal() {
        var snapshot = new S2CTacticalRevealSnapshot();
        snapshot.friendlyEntityIds = List.of(237);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            S2CTacticalRevealSnapshot.encode(snapshot, buffer);
            var decoded = S2CTacticalRevealSnapshot.decode(buffer);
            assertEquals(snapshot.friendlyEntityIds, decoded.friendlyEntityIds);
            assertEquals(0, buffer.readableBytes());
            RVP_ClientTacticalRevealState.applySnapshot(decoded);
            assertTrue(RVP_ClientTacticalRevealState.isFriendly(decoded.dimension, 237));
            assertFalse(RVP_ClientTacticalRevealState.isVisible(decoded.dimension, 237));
            RVP_ClientTacticalRevealState.applySnapshot(new S2CTacticalRevealSnapshot());
            assertFalse(RVP_ClientTacticalRevealState.isFriendly(decoded.dimension, 237));
        } finally {
            buffer.release();
            RVP_ClientTacticalRevealState.clear();
        }
    }
}
