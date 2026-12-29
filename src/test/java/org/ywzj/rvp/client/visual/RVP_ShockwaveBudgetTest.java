package org.ywzj.rvp.client.visual;

import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** 覆盖普通爆炸同时产生默认声音和自动冲击前沿的分派顺序。 */
class RVP_ShockwaveBudgetTest {
    @Test
    void sixteenExplosionsKeepBothFrontsAndSoundsAndEvictOnlyWithinTheirOwnBudget() {
        var active = new ArrayList<RVP_ClientVisualEffect>();
        var sounds = new ArrayList<Effect>();
        var fronts = new ArrayList<Effect>();
        for (int i = 0; i < 16; i++) {
            sounds.add(new Effect(false));
            fronts.add(new Effect(true));
            // 按每发两个实例走正式分派器的预算判断。
            RVP_ClientVisualEffectDispatcher.retain(active, sounds.get(i));
            RVP_ClientVisualEffectDispatcher.retain(active, fronts.get(i));
        }
        assertEquals(32, active.size());
        assertTrue(active.containsAll(sounds));
        assertTrue(active.containsAll(fronts));
        // 第十七发只淘汰首个前沿，其他视觉实例仍有自己的 24 个名额。
        RVP_ClientVisualEffectDispatcher.retain(active, new Effect(true));
        assertEquals(32, active.size());
        assertTrue(fronts.get(0).closed);
        assertFalse(sounds.get(0).closed);
        for (int i = 0; i < 9; i++) {
            RVP_ClientVisualEffectDispatcher.retain(active, new Effect(false));
        }
        assertEquals(40, active.size());
        assertTrue(sounds.get(0).closed);
        assertTrue(active.containsAll(fronts.subList(1, 16)));
    }

    private static final class Effect implements RVP_ClientVisualEffect {
        /** 是否作为纯冲击前沿参与预算。 */
        private final boolean front;
        /** 记录淘汰后是否执行清理。 */
        private boolean closed;

        Effect(boolean front) { this.front = front; }
        @Override public boolean isShockwaveFront() { return front; }
        @Override public void tick() { }
        @Override public void render(RenderLevelStageEvent event) { }
        @Override public boolean isFinished() { return closed; }
        @Override public void close() { closed = true; }
    }
}
