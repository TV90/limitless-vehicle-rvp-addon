package org.ywzj.rvp.client.light;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 喷焰显示步数分档：近处大喷焰保持完整 20 步，小/远喷焰逐级减少。 */
class RVP_RocketPlumePassTest {
    @Test
    void rayStepsKeepFullQualityNearAndReduceForSmallPlumes() {
        assertEquals(20, RVP_RocketPlumePass.rayStepsForScreenSize(128F));
        assertEquals(20, RVP_RocketPlumePass.rayStepsForScreenSize(96F));
        assertEquals(12, RVP_RocketPlumePass.rayStepsForScreenSize(95.9F));
        assertEquals(12, RVP_RocketPlumePass.rayStepsForScreenSize(48F));
        assertEquals(8, RVP_RocketPlumePass.rayStepsForScreenSize(47.9F));
        assertEquals(8, RVP_RocketPlumePass.rayStepsForScreenSize(20F));
        assertEquals(6, RVP_RocketPlumePass.rayStepsForScreenSize(19.9F));
        assertEquals(6, RVP_RocketPlumePass.rayStepsForScreenSize(1F));
        assertEquals(20, RVP_RocketPlumePass.rayStepsForScreenSize(Float.NaN));
    }
}
