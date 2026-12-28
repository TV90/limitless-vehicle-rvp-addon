package org.ywzj.rvp.client.visual;

import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import static org.ywzj.rvp.client.visual.RVP_NuclearExplosionEffect.CloudLayer.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_NuclearExplosionEffectTest {
    @Test
    void oldHbmSoundDelayTracksListenerDistance() {
        assertEquals(0, org.ywzj.rvp.client.nuclear.RVP_NuclearVisualManager.nuclearSoundDelay(0));
        assertEquals(10, org.ywzj.rvp.client.nuclear.RVP_NuclearVisualManager.nuclearSoundDelay(170));
        assertEquals(60, org.ywzj.rvp.client.nuclear.RVP_NuclearVisualManager.nuclearSoundDelay(1024));
    }

    @Test
    void enlargesReferenceCloudAndPreservesTierSeparation() {
        // 调用客户端实际使用的尺寸公式，验证小半径连续缩放、两档尺寸和最终上限。
        var small = RVP_NuclearExplosionEffect.mushroomSize(8.0F);
        var reference = RVP_NuclearExplosionEffect.mushroomSize(32.0F);
        var lowerTier = RVP_NuclearExplosionEffect.mushroomSize(64.0F);
        var upperTier = RVP_NuclearExplosionEffect.mushroomSize(96.0F);
        var maximum = RVP_NuclearExplosionEffect.mushroomSize(160.0F);

        assertEquals(reference.stemHeight() / 4.0F, small.stemHeight());
        assertEquals(reference.capRadius() / 4.0F, small.capRadius());
        assertEquals(50.4F * 1.4F, lowerTier.stemHeight(), 0.001F);
        assertEquals(40.8F * 1.4F, lowerTier.capRadius(), 0.001F);
        assertTrue(upperTier.stemHeight() > lowerTier.stemHeight());
        assertTrue(upperTier.capRadius() > lowerTier.capRadius());
        assertTrue(maximum.stemHeight() > upperTier.stemHeight());
        assertTrue(maximum.capRadius() > upperTier.capRadius());
        assertEquals(maximum, RVP_NuclearExplosionEffect.mushroomSize(512.0F));
    }

    @Test
    void restoresDenseAndLongLivedCloudLayers() {
        // 调用各层的实际发射数量与寿命，防止云盖重新退回 96 张短寿命粒子。
        assertEquals(467, CAP.particleCount(64.0F));
        assertTrue(CAP.particleCount(96.0F) > CAP.particleCount(64.0F));
        assertTrue(COLLAR.particleCount(96.0F) > 100);
        var random = RandomSource.create(21L);
        for (int trial = 0; trial < 32; trial++) {
            int stem = STEM.lifetime(random);
            int cap = CAP.lifetime(random);
            int collar = COLLAR.lifetime(random);
            int fallout = FALLOUT.lifetime(random);
            assertTrue(stem >= 350 && stem < 550);
            assertTrue(cap >= 550 && cap < 800);
            assertTrue(collar >= 450 && collar < 650);
            assertTrue(fallout >= 450 && fallout < 650);
        }
    }

    @Test
    void groundFrontExpandsAndSettlesAtItsVisualRadius() {
        // 核对实际地面波公式的起点、限幅和前快后慢的时序。
        float radius = 96.0F * 1.4F;
        int end = RVP_NuclearGroundWave.SPREAD_TICKS;
        float mid = RVP_NuclearGroundWave.radiusAt(radius, end / 2);
        assertEquals(0.0F, RVP_NuclearGroundWave.radiusAt(radius, -4));
        assertTrue(mid > radius * 0.5F && mid < radius);
        assertEquals(radius, RVP_NuclearGroundWave.radiusAt(radius, end));
        assertEquals(radius, RVP_NuclearGroundWave.radiusAt(radius, end + 20));
    }
}
