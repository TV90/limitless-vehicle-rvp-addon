package org.ywzj.rvp.radar;

import org.junit.jupiter.api.Test;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;

import static org.junit.jupiter.api.Assertions.*;

/** 遥控发射和目标指示共用同一授权口径。 */
class RVP_RemoteRadarLockTest {
    @Test void managedLockRequiresConfirmedHostile() {
        // 对局内未知、己方以及自身目标均不能借用雷达航迹取得发射权。
        for (var relation : RVP_EnumIffRelation.values()) {
            assertEquals(relation == RVP_EnumIffRelation.HOSTILE, RVP_RemoteRadarLock.authorized(true, relation));
        }
    }

    @Test void standaloneAllowsUnassignedTargetsButNeverAllies() {
        // 独立地图允许未编队目标，保留友军保护。
        for (var relation : RVP_EnumIffRelation.values()) {
            assertEquals(!relation.friendly(), RVP_RemoteRadarLock.authorized(false, relation));
        }
    }
}
