package org.ywzj.rvp.client.state;

import java.util.Map;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.network.S2CRemoteAmmoSnapshot.Entry;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.network.S2CRemoteAmmoSnapshot.Affiliation.*;

/** 连线只依赖单弹快照和当前帧图标，不需要真实世界。 */
class RVP_AmmoLinkTest {
    private Entry shot(int id, Integer target, Vec3 point) {
        return new Entry(id, null, "test", RVP_EnumWeaponKind.MISSILE, OWN, false,
                0, 0, 0, 0, 0, point, target, target != null);
    }

    @Test void movingMarkersOverrideOlderCoordinatesPerMissile() {
        // 同一帧两发弹各追自己的目标，负编号与普通编号使用相同规则。
        var a = shot(1, -31, Vec3.ZERO);
        var b = shot(2, 90, Vec3.ZERO);
        var markers = Map.of(-31, new Vec3(30, 0, 50), 90, new Vec3(70, 0, 80));
        assertSame(markers.get(-31), RVP_ClientRemoteAmmoState.linkTarget(a, markers::get));
        assertSame(markers.get(90), RVP_ClientRemoteAmmoState.linkTarget(b, markers::get));
        // 不换快照，只移动同一图标，端点也应立即变化。
        var moved = new Vec3(280, 0, 50);
        assertSame(moved, RVP_ClientRemoteAmmoState.linkTarget(a, id -> moved));
        assertSame(Vec3.ZERO, RVP_ClientRemoteAmmoState.linkTarget(b, id -> null));
    }

    @Test void noTargetNeverConsultsOldMarker() {
        // 失锁后有记忆画到记忆点，无记忆不画。无权读取的弹药不查询图标。
        assertSame(Vec3.ZERO, RVP_ClientRemoteAmmoState.linkTarget(shot(1, null, Vec3.ZERO), id -> fail()));
        assertNull(RVP_ClientRemoteAmmoState.linkTarget(shot(1, null, null), id -> fail()));
        var other = new Entry(3, null, "test", RVP_EnumWeaponKind.MISSILE, FRIEND, false,
                0, 0, 0, 0, 0, Vec3.ZERO, 90, true);
        assertNull(RVP_ClientRemoteAmmoState.linkTarget(other, id -> fail()));
    }
}
