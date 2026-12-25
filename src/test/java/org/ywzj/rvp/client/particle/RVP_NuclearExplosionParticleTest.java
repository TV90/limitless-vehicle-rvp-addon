package org.ywzj.rvp.client.particle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_NuclearExplosionParticleTest {

    @Test
    void keepsIntroTimingAndTriplesTotalDuration() {
        assertEquals(72.0F, RVP_NuclearExplosionParticle.DURATION_SECONDS, 0.001F);
        assertEquals(0.0F, RVP_NuclearExplosionParticle.baseTime(0.0F), 0.001F);
        assertEquals(3.0F, RVP_NuclearExplosionParticle.baseTime(3.0F), 0.001F);
        // 前 6 秒（起爆段）与本体完全同速。
        assertEquals(6.0F, RVP_NuclearExplosionParticle.baseTime(6.0F), 0.001F);
        // 6 秒后线性放慢，真实 72 秒走完本体 24 秒时间轴。
        assertEquals(6.0F + 18.0F * 18.0F / 66.0F, RVP_NuclearExplosionParticle.baseTime(24.0F), 0.001F);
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
