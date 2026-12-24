package org.ywzj.rvp.client.render.remotevisibility;

import net.minecraft.client.renderer.LightTexture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 超视距取光不得把未加载区块或双零采样的纯黑乘到整车上。 */
class RVP_RemoteVehicleLightTest {

    @Test
    void pureBlackSampleFallsBackToNeutralLight() {
        int normal = RVP_RemoteVehicleVisualRenderer.normalizeRemoteLight(LightTexture.pack(0, 0), false);
        assertEquals(8, LightTexture.block(normal));
        assertEquals(10, LightTexture.sky(normal));

        int destroyed = RVP_RemoteVehicleVisualRenderer.normalizeRemoteLight(LightTexture.pack(0, 0), true);
        assertEquals(5, LightTexture.block(destroyed));
        assertEquals(6, LightTexture.sky(destroyed));
    }

    @Test
    void validLightIsPreservedAndDestroyedReductionNeverBecomesPureBlack() {
        int day = LightTexture.pack(15, 15);
        assertEquals(day, RVP_RemoteVehicleVisualRenderer.normalizeRemoteLight(day, false));
        int destroyedDay = RVP_RemoteVehicleVisualRenderer.normalizeRemoteLight(day, true);
        assertEquals(10, LightTexture.block(destroyedDay));
        assertEquals(10, LightTexture.sky(destroyedDay));

        int dim = LightTexture.pack(1, 1);
        int destroyedDim = RVP_RemoteVehicleVisualRenderer.normalizeRemoteLight(dim, true);
        assertTrue(LightTexture.block(destroyedDim) > 0 || LightTexture.sky(destroyedDim) > 0,
                "残骸压暗后也不能落成纯黑");
    }
}
