package org.ywzj.rvp.client.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_ScopeReticleTest {
    @Test
    void onlyThe1957PatternUsesBlackReadouts() {
        int hud = 0xDD00FF00;
        assertEquals(hud, RVP_ScopeReticle.readoutColor(null, hud));
        for (var style : RVP_ScopeReticle.values()) {
            int ink = style == RVP_ScopeReticle.USA_1957 ? 0xFF000000 : hud;
            assertEquals(ink, RVP_ScopeReticle.readoutColor(style, hud));
        }
    }

    @Test
    void engravedWidthUsesPhysicalPixelsAtWindowAndFullscreenSizes() {
        assertEquals(2, RVP_ScopeReticle.engravedWidth(720));
        assertEquals(2, RVP_ScopeReticle.engravedWidth(991));
        assertEquals(2, RVP_ScopeReticle.engravedWidth(1080));
        assertEquals(3, RVP_ScopeReticle.engravedWidth(1440));
        assertEquals(4, RVP_ScopeReticle.engravedWidth(2160));
    }
}
