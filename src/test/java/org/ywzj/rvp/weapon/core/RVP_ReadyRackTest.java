package org.ywzj.rvp.weapon.core;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.config.RVP_ReadyRackConfig;
import static org.junit.jupiter.api.Assertions.*;

/** 严格按刻验证有限弹药、装膛、补架、打断和存档边界。 */
class RVP_ReadyRackTest {
    private final RVP_ReadyRackConfig spec = new Gson().fromJson("{'capacity':6}", RVP_ReadyRackConfig.class);
    private RVP_ReadyRack rack = new RVP_ReadyRack(6);
    private int stock = 10;
    private boolean loaded = true;
    private long tick;

    private void shoot() {
        assertTrue(loaded);
        loaded = false;
        rack.fired(tick);
    }

    private void advance(int ticks) {
        for (int i = 0; i < ticks; ++i) {
            if (rack.step(spec, ++tick, loaded, stock > 0, () -> --stock >= 0)) loaded = true;
            assertFalse(rack.step(spec, tick, loaded, true, () -> fail("重复扣弹")));
        }
    }

    @Test void sevenShotsThenEmptyChamberHasPriority() {
        for (int n = 0; n < 6; ++n) {
            shoot();
            advance(51);
            assertFalse(loaded);
            assertEquals(6 - n, rack.rounds());
            advance(1);
            assertTrue(loaded);
            assertEquals(5 - n, rack.rounds());
        }
        shoot();
        advance(149);
        assertFalse(loaded);
        assertEquals(10, stock);
        rack = RVP_ReadyRack.load(rack.save());
        advance(1);
        assertTrue(loaded);
        assertEquals(9, stock);
        advance(149);
        assertEquals(0, rack.rounds());
        advance(1);
        assertEquals(1, rack.rounds());
        assertEquals(8, stock);
        advance(900);
        assertEquals(6, rack.rounds());
        assertEquals(3, stock);
    }

    @Test void waitFromShotAndInterruptBackgroundWithoutTakingAmmo() {
        shoot();
        advance(60);
        assertEquals(0, rack.elapsed());
        advance(149);
        assertEquals(5, rack.rounds());
        assertEquals(10, stock);
        advance(1);
        assertEquals(6, rack.rounds());
        assertEquals(9, stock);
        rack = new RVP_ReadyRack(0);
        shoot();
        advance(299);
        assertEquals(8, stock);
        shoot();
        advance(149);
        assertEquals(0, rack.rounds());
        assertEquals(8, stock);
        advance(1);
        assertTrue(loaded);
        assertEquals(7, stock);
    }

    @Test void emptyStorageDoesNotBlockQuickRackOrGenerateFreeRounds() {
        stock = 0;
        rack = new RVP_ReadyRack(1);
        shoot();
        advance(52);
        shoot();
        advance(500);
        assertFalse(loaded);
        stock = 1;
        advance(135);
        stock = 0;
        advance(15);
        assertFalse(loaded);
        stock = 1;
        advance(150);
        assertTrue(loaded);
        assertEquals(0, stock);
    }

    @Test void bothReadoutsMaskProgressAndShowInfiniteCreativeSupply() {
        assertEquals("1/6/∞", RVP_ReadyRack.readout(1, rack.display(spec, true), -1));
        shoot();
        advance(25);
        assertEquals("0/6/10", RVP_ReadyRack.readout(0, rack.display(spec, false), stock));
        advance(50);
        assertEquals("1/5/10", RVP_ReadyRack.readout(1, rack.display(spec, true), stock));
    }

    @Test void customWeaponTimingAndPackedProgress() {
        var spec2 = new Gson().fromJson("{'capacity':2,'idle_ticks':0,'chamber_ticks':2,'transfer_ticks':3}",
                RVP_ReadyRackConfig.class);
        var other = new RVP_ReadyRack(2);
        other.fired(0);
        assertFalse(other.step(spec2, 1, false, false, () -> false));
        assertEquals(500, other.display(spec2, false) >>> 8);
        assertTrue(other.step(spec2, 2, false, false, () -> false));
        for (int i = 3; i <= 5; i++) assertFalse(other.step(spec2, i, true, true, () -> true));
        assertEquals(2, other.rounds());
    }
}
