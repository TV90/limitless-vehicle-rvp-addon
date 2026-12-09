package org.ywzj.rvp.weapon.effects;

import com.google.gson.Gson;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.network.visual.S2CNapalmArea;
import org.ywzj.rvp.weapon.data.RVP_DetonateData;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RVP_NapalmAreasTest {
    @Test
    void acceptsSharedBurnDataAndUsesActualExplosionRadius() {
        var data = new Gson().fromJson("""
                {"napalm_data":{"area_duration_ticks":160,
                "burn":{"ignite_chance":1,"total_damage":30,"duration_ticks":60}}}
                """, RVP_DetonateData.class).getNapalmData();
        assertTrue(data.isEnabled(12));
        assertFalse(data.isEnabled(0));
        assertFalse(data.isEnabled(65));
        assertFalse(data.isEnabled(Float.NaN));
        assertEquals(160, data.getAreaDurationTicks());
        assertEquals(30, data.getBurn().getTotalDamage());
        assertEquals(60, data.getBurn().getDurationTicks());
        assertNull(new Gson().fromJson("{}", RVP_DetonateData.class).getNapalmData());
    }

    @Test
    void contactNeedsARealCircleAndProximityToTheSampledFloor() {
        assertTrue(RVP_NapalmAreas.insideDisk(0, 0, 10, 0, 0));
        assertTrue(RVP_NapalmAreas.insideDisk(0, 0, 10, 6, 8));
        assertFalse(RVP_NapalmAreas.insideDisk(0, 0, 10, 8, 8));
        assertTrue(RVP_NapalmAreas.contactHeight(64.5, 64.5, 0.22));
        assertFalse(RVP_NapalmAreas.contactHeight(67, 64.5, 0.65));
        assertFalse(RVP_NapalmAreas.contactHeight(62, 64.5, 0.65));
    }

    @Test
    void separateFireRadiusDoesNotChangeExplosionRadius() {
        var data = new Gson().fromJson("""
                {"explosion_data":{"explode":true,"radius":10},
                "napalm_data":{"area_radius":20,"area_duration_ticks":200,
                "burn":{"ignite_chance":1,"total_damage":50,"duration_ticks":100}}}
                """, RVP_DetonateData.class).getNapalmData();
        assertTrue(data.isEnabled(10));
        assertEquals(20F, data.resolveAreaRadius(10));
        assertTrue(RVP_NapalmAreas.insideDisk(0, 0, data.resolveAreaRadius(10), 18, 0));
        assertFalse(RVP_NapalmAreas.insideDisk(0, 0, data.resolveAreaRadius(10), 20.01, 0));
    }

    @Test
    void snapshotPreservesFractionalSurfaceHeightAndFarEdges() {
        var packet = new S2CNapalmArea(new ResourceLocation("minecraft", "overworld"),
                new UUID(1, 2), new Vec3(-80.25, 64.125, 17.875), 64, 100, 260,
                List.of(new S2CNapalmArea.Surface(-145, 17, 60.5), new S2CNapalmArea.Surface(-17, 17, 64)));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            S2CNapalmArea.encode(packet, buf);
            assertEquals(packet, S2CNapalmArea.decode(buf));
            assertEquals(0, buf.readableBytes());
        } finally {
            buf.release();
        }
    }
}
