package org.ywzj.rvp.iff;

import org.junit.jupiter.api.Test;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.iff.api.RVP_IffIdentity;
import org.ywzj.rvp.iff.api.RVP_IffMatch;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.iff.api.RVP_EnumIffRelation.*;

class RVP_IffApiTest {
    @Test
    void affiliationPrecedesOwnershipAndUnknownDeniesSharing() {
        UUID match = UUID.randomUUID();
        UUID player = UUID.randomUUID();
        var a = new RVP_IffIdentity(match, "A", null, true);
        var b = new RVP_IffIdentity(match, "B", player, true);
        var owner = new RVP_IffIdentity(match, "A", player, false);
        var foreign = new RVP_IffIdentity(UUID.randomUUID(), "A", player, true);
        var unknown = new RVP_IffIdentity(match, "", player, true);
        // 历史对象不能随原主人换边，跨局即使同名也隔离。
        assertEquals(FRIENDLY, a.relationTo(a, player, false));
        assertEquals(OWN, a.relationTo(owner, player, false));
        assertEquals(OWN, a.relationTo(a, player, true));
        assertEquals(HOSTILE, a.relationTo(b, player, false));
        assertEquals(UNKNOWN, a.relationTo(foreign, player, true));
        assertEquals(UNKNOWN, a.relationTo(unknown, player, true));
        assertFalse(unknown.canShareMarks());
        assertFalse(UNKNOWN.friendly());
        assertFalse(HOSTILE.friendly());
        assertTrue(OWN.friendly() && FRIENDLY.friendly());
    }

    @Test
    void providerIsOptionalSingleAndFailsClosed() throws ReflectiveOperationException {
        // 测试结束恢复静态入口，生产代码不暴露运行时覆盖或卸载提供器的机制。
        var field = RVP_IffApi.class.getDeclaredField("provider");
        field.setAccessible(true);
        Object previous = field.get(null);
        try {
            assertFalse(RVP_IffApi.hasProvider());
            assertNull(RVP_IffApi.findMatch(null));
            RVP_IffApi.registerProvider(level -> { throw new IllegalStateException("测试提供器异常"); });
            assertTrue(RVP_IffApi.hasProvider());
            assertThrows(IllegalStateException.class, () -> RVP_IffApi.registerProvider(level -> null));
            var failed = RVP_IffApi.findMatch(null);
            assertNotNull(failed);
            assertFalse(failed.identityOf(null).known());
            assertFalse(failed.canShareMarks(null));
        } finally {
            field.set(null, previous);
        }
    }

    @Test
    void missingAndForeignIdentitiesNeverActivateStandaloneFallback() {
        var view = new RVP_IffMatch() {
            /** 当前测试轮次。 */
            private final UUID id = UUID.randomUUID();
            public UUID matchId() { return id; }
            public RVP_IffIdentity identityOf(net.minecraft.world.entity.Entity entity) {
                return new RVP_IffIdentity(UUID.randomUUID(), "A", null, true);
            }
        };
        // 同名阵营的旧局记录不得直接沿用。
        var identity = RVP_IffApi.identityOf(view, null);
        assertNotNull(identity);
        assertEquals(view.matchId(), identity.matchId());
        assertFalse(identity.canShareMarks());
        assertFalse(identity.known());
        assertNull(RVP_IffApi.identityOf(null, null));
    }
}
