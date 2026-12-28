package org.ywzj.rvp.client.screen;

import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.client.map.api.RVP_TacticalMapApi.Action;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RVP_TacticalMenuFrameTest {
    @Test
    void clampsLongLabelsAndScrollsFullRowsAtBottomRight() {
        var rows = new ArrayList<Action>();
        for (int i=0; i<100; i++) rows.add(new Action("row"+i, Component.literal("Action "+i), i != 96));
        // 右下角打开，视口最多放六行；校验滚动后仍按实际图形边缘命中。
        var frame = RVP_TacticalMenuFrame.layout(319, 148, 900, 0, 20, 320, 150, 500, 0, rows);
        assertEquals(4, frame.x());
        assertEquals(312, frame.width());
        assertEquals(146, frame.bottom());
        assertEquals(6, frame.visible());
        assertEquals(94, frame.first());
        int top = frame.y()+31;
        assertEquals(-1, frame.rowAt(frame.x(), top-0.01));
        assertEquals(94, frame.rowAt(frame.x(), top));
        assertEquals(95, frame.rowAt(315.9, top+14));
        assertEquals(-1, frame.rowAt(316, top+14));
        assertEquals(99, frame.rowAt(22, top+83.99));
        assertEquals(-1, frame.rowAt(22, top+84));
        assertEquals(94, frame.scroll(94,-1));
        assertEquals(93, frame.scroll(94,1));
        assertEquals(0, frame.scroll(0,1));
        assertFalse(frame.rows().get(frame.rowAt(100,top+28)).enabled());
    }

    @Test
    void pointerUsesLastRenderedIdsAfterListChanges() {
        var rows = new ArrayList<>(List.of(new Action("bind_here", Component.literal("GPS"), true),
                new Action("option", Component.literal("One"), true)));
        // 菜单在左上角打开，数据源重新排序不能改变已经呈现的点击含义。
        var frame = RVP_TacticalMenuFrame.layout(-8, 0, 55, 0, 25, 320, 200, 0, 1, rows);
        rows.clear();
        assertEquals(4, frame.x());
        assertEquals(29, frame.y());
        assertEquals(1, frame.nativeCount());
        assertEquals("option", frame.rows().get(frame.rowAt(8,74)).id());
        assertEquals(0, frame.scroll(0,-1));
    }
}
