package org.ywzj.rvp.client.particle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_NuclearExplosionParticleTest {

    @Test
    void keepsFlashAndSpreadsCloudThroughShockwaveFade() {
        assertEquals(72.0F, RVP_NuclearExplosionParticle.DURATION_SECONDS, 0.001F);
        assertEquals(0.0F, RVP_NuclearExplosionParticle.baseTime(0.0F), 0.001F);
        assertEquals(0.55F, RVP_NuclearExplosionParticle.baseTime(0.55F), 0.001F);
        assertEquals(3.275F, RVP_NuclearExplosionParticle.baseTime(4.775F), 0.001F);
        assertEquals(6.0F, RVP_NuclearExplosionParticle.baseTime(9.0F), 0.001F);
        assertEquals(15.0F, RVP_NuclearExplosionParticle.baseTime(40.5F), 0.001F);
        assertEquals(24.0F, RVP_NuclearExplosionParticle.baseTime(72.0F), 0.001F);
        assertEquals(24.0F, RVP_NuclearExplosionParticle.baseTime(96.0F), 0.001F);
    }

    @Test
    void scalesCloudWithTwoHundredRadiusCapAndPointSixFactor() {
        assertEquals(88.8F, RVP_NuclearExplosionParticle.cloudScale(128.0F), 0.001F);
        assertEquals(114.0F, RVP_NuclearExplosionParticle.cloudScale(170.0F), 0.001F);
        assertEquals(132.0F, RVP_NuclearExplosionParticle.cloudScale(200.0F), 0.001F);
        assertEquals(132.0F, RVP_NuclearExplosionParticle.cloudScale(512.0F), 0.001F);
    }
}
