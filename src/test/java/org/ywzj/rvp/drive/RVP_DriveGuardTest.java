package org.ywzj.rvp.drive;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_DriveGuardTest {
    @Test
    void expiresOnlyOnceAfterLastAcceptedInput() {
        var guard = new RVP_DriveGuard();
        // 单调时钟的起点可以为零，新输入会重新起算超时。
        assertFalse(guard.expire(0));
        guard.accepted(0);
        guard.accepted(100_000_000L);
        assertFalse(guard.expire(449_999_999L));
        assertTrue(guard.expire(450_000_000L));
        assertFalse(guard.expire(900_000_000L));
        // 新一次手动操控可以再次触发保护。
        guard.accepted(950_000_000L);
        assertTrue(guard.expire(1_500_000_000L));
    }

    @Test
    void handingOffOneVehicleDoesNotDisarmAnother() {
        var first = new RVP_DriveGuard();
        var second = new RVP_DriveGuard();
        first.accepted(0);
        second.accepted(0);
        // 自动接管或离座后旧会话不能再覆盖其他驾驶逻辑。
        first.reset();
        assertFalse(first.expire(350_000_000L));
        assertTrue(second.expire(350_000_000L));
    }
}
