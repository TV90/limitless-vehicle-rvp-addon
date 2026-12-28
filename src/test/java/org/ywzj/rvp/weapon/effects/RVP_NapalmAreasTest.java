package org.ywzj.rvp.weapon.effects;

import com.google.gson.Gson;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.network.visual.S2CNapalmArea;
import org.ywzj.rvp.weapon.data.RVP_DetonateData;
import org.ywzj.rvp.weapon.data.RVP_DamageFactor;
import org.ywzj.rvp.weapon.data.RVP_IncendiaryData;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RVP_NapalmAreasTest {
    @Test
    void nuclearFireMatchesCurrentIncendiaryAndIgnoresBlastDamage() {
        assertEquals(64f, RVP_NapalmAreas.nuclearRadius(128f));
        assertEquals(85f, RVP_NapalmAreas.nuclearRadius(170f));
        assertEquals(0, RVP_NapalmAreas.nuclearRadius(Float.NaN));
        assertEquals(0, RVP_NapalmAreas.nuclearRadius(-1));
        var burn = RVP_IncendiaryData.nuclearGroundFire();
        assertEquals(1, burn.getIgniteChance());
        assertEquals(50, burn.getTotalDamage());
        assertEquals(100, burn.getDurationTicks());
        var factors = RVP_DamageFactor.nuclearGroundFire();
        assertEquals(1, factors.getPlayer());
        assertEquals(1, factors.getLiving());
        assertEquals(4f, factors.getVehicles().get("ywzj_vehicle:tracked_vehicle"));
        assertEquals(10f, factors.getVehicles().get("ywzj_vehicle:fixed_wing_vehicle"));
    }

    @Test
    void samplesPartialHeightAndSkipsColumnsWithoutCenterSupport() {
        assertEquals(-59.5, RVP_NapalmAreas.surfaceHeight(Shapes.box(0,0,0,1,.5,1), -60));
        assertEquals(64, RVP_NapalmAreas.surfaceHeight(Shapes.block(), 63));
        assertFalse(Double.isFinite(RVP_NapalmAreas.surfaceHeight(Shapes.empty(), 64)));
        assertFalse(Double.isFinite(RVP_NapalmAreas.surfaceHeight(Shapes.box(0,0,0,.2,1,1), 64)));
    }

    @Test
    void nuclearDiskSurvivesNetworkTilingExactlyOncePerCell() {
        var dimension = ResourceLocation.fromNamespaceAndPath("minecraft","overworld");
        var center = new Vec3(-.375, 93.25, -7.125);
        for (int radius : new int[]{64,85,128}) {
            var cells = new java.util.ArrayList<S2CNapalmArea.Surface>();
            for (int x=-radius-1; x<=radius; x++) for (int z=-radius-8; z<=radius-7; z++) {
                if (RVP_NapalmAreas.insideDisk(center.x,center.z,radius,x+.5,z+.5)) {
                    double y = x < -40 ? center.y-radius : x > 40 ? center.y+radius : 64.5;
                    cells.add(new S2CNapalmArea.Surface(x,z,y));
                }
            }
            var packets = RVP_NapalmAreas.nuclearSnapshots(dimension,center,radius,600,cells);
            assertEquals(radius == 64, packets.size() == 1);
            var all = new java.util.HashSet<S2CNapalmArea.Surface>();
            for (var packet : packets) {
                FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                try {
                    S2CNapalmArea.encode(packet,buf);
                    var received = S2CNapalmArea.decode(buf);
                    assertEquals(0,buf.readableBytes());
                    assertTrue(received.groundOnly());
                    assertEquals(600,received.start());
                    assertEquals(800,received.end());
                    for (var cell : received.surfaces()) {
                        assertTrue(all.add(cell));
                        assertTrue(RVP_NapalmAreas.insideDisk(received.center().x,received.center().z,
                                received.radius(),cell.x()+.5,cell.z()+.5));
                    }
                } finally {
                    buf.release();
                }
            }
            assertEquals(new java.util.HashSet<>(cells),all);
        }
    }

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
