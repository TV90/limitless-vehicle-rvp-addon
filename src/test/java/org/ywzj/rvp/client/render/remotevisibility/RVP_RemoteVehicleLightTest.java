package org.ywzj.rvp.client.render.remotevisibility;

import net.minecraft.client.renderer.LightTexture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 已加载区块与热像保持原生光照，不人为引入额外的方块光。 */
class RVP_RemoteVehicleLightTest {

    @Test
    void outdoorLightTracksSkyWithoutBlockLight() {
        for (int sky = 0; sky <= 15; sky++) {
            int sample = LightTexture.pack(0, sky);
            assertEquals(sample, RVP_RemoteVehicleVisualRenderer.normalizeRemoteLight(sample, false));
            assertEquals(LightTexture.pack(0, (int) (sky / 1.5F)),
                    RVP_RemoteVehicleVisualRenderer.normalizeRemoteLight(sample, true));
        }
    }

    @Test
    void fullBrightThermalPassDimsOnlyWrecks() {
        int day = LightTexture.pack(15, 15);
        assertEquals(day, RVP_RemoteVehicleVisualRenderer.normalizeRemoteLight(day, false));
        int destroyedDay = RVP_RemoteVehicleVisualRenderer.normalizeRemoteLight(day, true);
        assertEquals(10, LightTexture.block(destroyedDay));
        assertEquals(10, LightTexture.sky(destroyedDay));

    }
}
