package org.ywzj.rvp.client.state;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.network.RVP_IffScope;
import org.ywzj.rvp.network.S2CLoiterStateSync;
import org.ywzj.rvp.network.S2CRemoteAmmoSnapshot;
import org.ywzj.rvp.network.S2CTacticalRevealSnapshot;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.*;
import static org.ywzj.rvp.iff.api.RVP_EnumIffRelation.*;

/** 同一世界连续切换观察身份时，任何战术包均不得恢复旧的显示权限。 */
class RVP_ClientIffTest {
    private static ClientLevel world() {
        // 复用现有客户端环境桩，不依赖实际渲染进程。
        initialize();
        ClientLevel level = environment(ClientLevel.class);
        write(Level.class, level, "dimension", Level.OVERWORLD);
        return level;
    }

    @AfterEach
    void reset() {
        // 后续用例代表独立连接。
        RVP_ClientIff.disconnect();
    }

    @Test
    void authorityDistinguishesUnknownFromEnemyAndRevealFromClassification() {
        var level = world();
        var snapshot = new S2CTacticalRevealSnapshot();
        snapshot.scope = new RVP_IffScope(UUID.randomUUID(), 1);
        snapshot.ownEntityIds = List.of(18);
        snapshot.friendlyEntityIds = List.of(19);
        snapshot.hostileEntityIds = List.of(20);
        snapshot.markedEntries = List.of(
                new S2CTacticalRevealSnapshot.MarkedEntry(21, S2CTacticalRevealSnapshot.MarkedEntry.IFF_NEUTRAL, Vec3.ZERO));
        // 本地没有驾驶员或记分板数据，仍应与按 ID 查询相同。
        var vehicle = environment(TrackedVehicle.class);
        write(Entity.class, vehicle, "level", level);
        vehicle.setId(19);
        RVP_ClientTacticalRevealState.applySnapshot(level, snapshot);
        assertTrue(RVP_ClientIff.managed());
        assertEquals(OWN, RVP_ClientIff.relation(18));
        assertEquals(FRIENDLY, RVP_ClientIff.relation(vehicle));
        assertEquals(HOSTILE, RVP_ClientIff.relation(20));
        assertEquals(UNKNOWN, RVP_ClientIff.relation(21));
        assertEquals(UNKNOWN, RVP_ClientIff.relation(22));
        assertFalse(RVP_ClientTacticalRevealState.isVisible(snapshot.dimension, 20));
        assertTrue(RVP_ClientTacticalRevealState.isVisible(snapshot.dimension, 21));
        // 已确认车辆换边，切换后的敌我显示不能回退到本地乘员。
        snapshot.friendlyEntityIds = List.of();
        snapshot.hostileEntityIds = List.of(19);
        RVP_ClientTacticalRevealState.applySnapshot(level, snapshot);
        assertEquals(HOSTILE, RVP_ClientIff.relation(vehicle));
    }

    @Test
    void versionChangeClearsContactsAndRejectsOldScopeUntilDisconnect() {
        var level = world();
        var snapshot = new S2CTacticalRevealSnapshot();
        var match = UUID.randomUUID();
        snapshot.scope = new RVP_IffScope(match, 23);
        snapshot.fireRevealIds = List.of(88);
        // 新身份的坐标包先到，随后到达的关系包必须合并，同批重复校验不清理数据。
        assertTrue(RVP_ClientIff.accept(level, snapshot.dimension, snapshot.scope));
        RVP_ClientTacticalRevealState.applySnapshot(level, snapshot);
        assertTrue(RVP_ClientIff.accept(level, snapshot.dimension, snapshot.scope));
        assertTrue(RVP_ClientIff.matches(match, 23));
        assertFalse(RVP_ClientIff.accept(level, snapshot.dimension, new RVP_IffScope(UUID.randomUUID(), 23)));
        assertFalse(RVP_ClientIff.accept(level, Level.NETHER.location(), new RVP_IffScope(match, 24)));
        assertTrue(RVP_ClientTacticalRevealState.isVisible(snapshot.dimension, 88));
        // 同局死亡或换边提升版本，旧包无权把之前的揭示恢复回来。
        var next = new RVP_IffScope(match, 24);
        assertTrue(RVP_ClientIff.accept(level, snapshot.dimension, next));
        RVP_ClientTacticalRevealState.applySnapshot(level, snapshot);
        assertFalse(RVP_ClientTacticalRevealState.isVisible(snapshot.dimension, 88));
        assertFalse(RVP_ClientIff.matches(match, 23));
        // 同维度换世界保留版本下界，离局后只接受新版本的局外数据。
        RVP_ClientIff.onUnload(level);
        var other = world();
        assertFalse(RVP_ClientIff.accept(other, snapshot.dimension, next));
        assertTrue(RVP_ClientIff.accept(other, snapshot.dimension, new RVP_IffScope(null, 25)));
        // 旧世界若再次报告卸载，不应使新世界后续同版本包失效。
        RVP_ClientIff.onUnload(level);
        assertTrue(RVP_ClientIff.accept(other, snapshot.dimension, new RVP_IffScope(null, 25)));
        assertFalse(RVP_ClientIff.managed());
        RVP_ClientIff.disconnect();
        assertTrue(RVP_ClientIff.accept(other, snapshot.dimension, snapshot.scope));
    }

    @Test
    void onlyCurrentManagedTacticalEntryGrantsPositionWithoutLocalDiscovery() {
        var level = world();
        var packet = new S2CRemoteAmmoSnapshot();
        packet.entries = List.of(new S2CRemoteAmmoSnapshot.Entry(38, null, "test", RVP_EnumWeaponKind.ROCKET,
                S2CRemoteAmmoSnapshot.Affiliation.UNKNOWN, false, 0, 1, 2, 3, 0, null, null, false));
        // 同一条记录在局外不能绕过本地发现条件。
        RVP_ClientRemoteAmmoState.applySnapshot(level, 10, packet);
        assertFalse(RVP_ClientRemoteAmmoState.hasAuthorizedPosition(packet.dimension, 38));
        packet.scope = new RVP_IffScope(UUID.randomUUID(), 2);
        RVP_ClientRemoteAmmoState.applySnapshot(level, 11, packet);
        // 获准看一个未知对象的位置，不能因此升级为友军，也不能让其他对象获得权限。
        assertTrue(RVP_ClientRemoteAmmoState.hasAuthorizedPosition(packet.dimension, 38));
        assertFalse(RVP_ClientRemoteAmmoState.hasAuthorizedPosition(packet.dimension, 39));
        assertEquals(UNKNOWN, RVP_ClientIff.relation(38));
        var identity = new S2CTacticalRevealSnapshot();
        identity.scope = packet.scope;
        RVP_ClientTacticalRevealState.applySnapshot(level, identity);
        assertTrue(RVP_ClientRemoteAmmoState.hasAuthorizedPosition(packet.dimension, 38));
        // 先收到新身份的关系包，随后补到的旧位置包应被拒绝。
        identity.scope = new RVP_IffScope(packet.scope.matchId(), 3);
        RVP_ClientTacticalRevealState.applySnapshot(level, identity);
        RVP_ClientRemoteAmmoState.applySnapshot(level, 12, packet);
        assertFalse(RVP_ClientRemoteAmmoState.hasAuthorizedPosition(packet.dimension, 38));
    }

    @Test
    void loiterPacketCarriesViewerScopeAndRejectsTruncatedData() {
        // 盘旋圆随同身份版本传输，数量与缓冲区剩余长度必须匹配。
        initialize();
        var packet = new S2CLoiterStateSync();
        packet.scope = new RVP_IffScope(UUID.randomUUID(), 47);
        packet.dimension = Level.OVERWORLD.location();
        packet.circles = List.of(new S2CLoiterStateSync.LoiterCircle(packet.dimension, 16, -32, 40, true, 99));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            S2CLoiterStateSync.encode(packet, buffer);
            var result = S2CLoiterStateSync.decode(buffer);
            assertEquals(packet.scope, result.scope);
            assertEquals(packet.dimension, result.dimension);
            assertEquals(packet.circles, result.circles);
            assertFalse(buffer.isReadable());
            buffer.clear();
            buffer.writeResourceLocation(packet.dimension);
            packet.scope.write(buffer);
            buffer.writeVarInt(Integer.MAX_VALUE);
            assertThrows(DecoderException.class, () -> S2CLoiterStateSync.decode(buffer));
        } finally {
            buffer.release();
        }
    }
}
