package org.ywzj.rvp.client.state;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.network.C2SRemoteArtillery;
import org.ywzj.rvp.network.C2SRemoteArtillery.Action;
import org.ywzj.rvp.network.S2CRemoteArtillery;
import static org.junit.jupiter.api.Assertions.*;

class RVP_RemoteArtilleryClientTest {
    /** 仅采集客户端发出的操作，模拟服务端实际姿态回执。 */
    private final List<C2SRemoteArtillery> sent = new ArrayList<>();
    private final RVP_RemoteArtilleryClient map = new RVP_RemoteArtilleryClient(snapshot(8, 0, false, 0), sent::add);

    @AfterEach void reset() { RVP_ArtilleryFireControlState.clear(); }

    @Test void onlyLatestSolvedAnglesAreSentAndFireWaitsForAck() {
        map.begin();
        map.designate(Vec3.ZERO);
        map.designate(new Vec3(12, 1, 500));
        map.toggleTrajectory();
        assertFalse(map.high());
        assertEquals(1, sent.size());
        assertEquals(Action.OPEN, sent.get(0).action());
        map.control(1, 2, -30, null, false);
        map.control(2, 3, -31, null, false);
        map.control(3, 4, -33, null, false);
        for (int i = 4; i < 40; i++) map.control(i, 4, -33, null, false);
        assertEquals(3, sent.size());
        assertEquals(4, sent.get(2).yaw());
        assertNull(sent.get(2).gps());
        map.control(40, 4, -33, null, true);
        var fire = sent.get(3);
        assertEquals(Action.FIRE, fire.action());
        map.control(41, 6, -30, null, true);
        map.update(snapshot(8, 0, true, fire.revision()));
        map.control(42, 6, -30, null, false);
        assertEquals(4, sent.size());
        map.update(snapshot(8, 0, false, fire.revision()));
        map.control(43, 6, -30, null, false);
        assertEquals(5, sent.size());
    }

    @Test void weaponSwitchAndNewParentInvalidateThePreviousPoint() {
        map.begin();
        map.designate(new Vec3(10, 0, 15));
        map.select(1);
        assertNull(RVP_ArtilleryFireControlState.getDesignatedTarget());
        var change = sent.get(1);
        assertEquals(Action.SWITCH, change.action());
        map.update(snapshot(8, 0, false, change.revision() - 1));
        map.control(2, 0, -10, null, false);
        assertEquals(2, sent.size());
        map.update(snapshot(8, 1, false, change.revision()));
        assertFalse(map.update(snapshot(9, 1, false, change.revision())));
        map.close();
        assertEquals(Action.CLOSE, sent.get(2).action());
        assertEquals(8, sent.get(2).parentId());
        assertEquals(1, sent.get(2).selected());
    }

    @Test void closedMapOnlyFollowsGpsAndNeverShoots() {
        var gps = new Vec3(1, 2, 3);
        map.control(0, 1, -2, null, false);
        map.control(1, 1, -2, gps, true);
        assertTrue(sent.isEmpty());
        map.control(2, 1, -2, gps, false);
        map.control(3, 1, -2, gps, false);
        assertEquals(1, sent.size());
        map.clearAim();
        map.control(4, 1, -2, gps, false);
        assertEquals(2, sent.size());
        assertEquals(Action.AIM, sent.get(1).action());
    }

    private static S2CRemoteArtillery snapshot(int parent, int selected, boolean pending, long revision) {
        var type = ResourceLocation.parse("rvp:preview");
        var mount = new S2CRemoteArtillery.Mount(type, type, 1, 2, 0, List.of(Component.literal("A"), Component.literal("B")));
        var pose = new S2CRemoteArtillery.Pose(Vec3.ZERO, Vec3.ZERO, 0, 0, 0, 0, 0, 0, 0);
        return new S2CRemoteArtillery(2, parent, mount, pose, selected, 3, 0, pending, revision);
    }
}
