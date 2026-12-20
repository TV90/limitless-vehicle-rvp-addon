package org.ywzj.rvp.drive;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RVP_DriveReceiptsTest {
    @Test void aBlockedReceiptKeepsOnlyTheNewestProgressUntilAnActualWrite() {
        var a = new RVP_DriveServer.Receipts(true);
        assertFalse(a.due(10, 5, true));
        assertFalse(a.due(11, 6, false));
        assertTrue(a.due(12, 7, false));
        // 本刻预算拒绝，没有调用 sent。下一刻快照携带更新的采纳序号后不补旧回执。
        assertFalse(a.due(14, 8, true));
        assertFalse(a.due(12, 9, false));
        assertTrue(a.due(15, 10, false));
        assertTrue(a.due(15, 11, false));
        a.sent(15, 11);
        assertFalse(a.due(15, 13, false));
    }

    @Test void cumulativeKeepsOnlyLatestAndFlushesLastRelease() {
        var a = new RVP_DriveServer.Receipts(true);
        assertFalse(a.due(0, 1, false));
        assertTrue(a.due(1, 2, false));
        a.sent(1, 2);
        assertFalse(a.due(2, 3, false));
        assertFalse(a.due(4, 4, true));
        assertFalse(a.due(5, 5, false));
        assertTrue(a.due(5, 6, false));
        // 写失败不推进确认，下一刻仍可发送，无需等下一次按键。
        assertTrue(a.due(5, 7, false));
        a.sent(5, 7);
        assertFalse(a.due(5, 9, false));
        assertFalse(a.due(4, 10, false));
        var baseline = new RVP_DriveServer.Receipts(false);
        assertFalse(baseline.due(1, 2, true));
        assertTrue(baseline.due(2, 3, false));
    }
}
