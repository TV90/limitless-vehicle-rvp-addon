package org.ywzj.rvp.client.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_EodasViewportTest {
    @Test
    void doublingTheResolutionScalesTheWindowAndItsFeatherTogether() {
        var hd = RVP_EodasViewport.forSize(1920, 1080);
        var uhd = RVP_EodasViewport.forSize(3840, 2160);
        assertEquals(hd.centerX() * 2, uhd.centerX(), 0.001);
        assertEquals(hd.centerY() * 2, uhd.centerY(), 0.001);
        assertEquals(hd.halfWidth() * 2, uhd.halfWidth(), 0.001);
        assertEquals(hd.halfHeight() * 2, uhd.halfHeight(), 0.001);
        assertEquals(hd.feather() * 2, uhd.feather(), 0.001);
    }

    @Test
    void ultrawideDoesNotStretchTheWindowAndPortraitKeepsItInsideTheView() {
        var standard = RVP_EodasViewport.forSize(1920, 1080);
        var wide = RVP_EodasViewport.forSize(2560, 1080);
        assertEquals(1280F, wide.centerX());
        assertTrue(standard.halfWidth() * 2 > 1920 * 0.5F);
        assertEquals(standard.halfWidth(), wide.halfWidth());
        assertEquals(standard.halfHeight(), wide.halfHeight());
        var portrait = RVP_EodasViewport.forSize(900, 1600);
        assertTrue(portrait.halfWidth() * 2 < 900);
        assertTrue(portrait.halfHeight() * 2 < 1600);
        assertEquals(0.76F, portrait.halfHeight() / portrait.halfWidth(), 0.001);
    }

    @Test
    void labelsAreHiddenOnlyWhenTheyTouchTheRoundedWindow() {
        var viewport = RVP_EodasViewport.forSize(1920, 1080);
        float right = viewport.centerX() + viewport.halfWidth();
        float top = viewport.centerY() - viewport.halfHeight();
        assertTrue(viewport.intersects(right - 3, viewport.centerY() - 5, right + 30, viewport.centerY() + 5));
        assertFalse(viewport.intersects(right + 1, viewport.centerY() - 5, right + 30, viewport.centerY() + 5));
        assertFalse(viewport.intersects(right - 3, top + 1, right + 8, top + 4));
    }
}
