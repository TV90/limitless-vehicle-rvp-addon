package org.ywzj.rvp.radar;

import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.*;

class RVP_AspectRcsRangeTest {
    @BeforeAll static void bootstrap() { initialize(); }

    @AfterEach void clearProfiles() { RVP_AspectRcs.clear(); }

    /** 使用真实的剖面解析和方位插值，隔离载具加载与世界状态。 */
    private static TestJet jet(String factors) {
        TestJet jet = environment(TestJet.class);
        jet.setVehicleId(new ResourceLocation("rvp", "test_aspect_range"));
        write(Entity.class, jet, "position", new Vec3(-9, 100, 72));
        if (factors != null) {
            RVP_AspectRcs.parse(jet.getVehicleId(), JsonParser.parseString(
                    "{\"rvp_radar_rcs_factor\":" + factors + "}").getAsJsonObject());
        }
        return jet;
    }

    /** 正侧后方分别命中边界，超出一格时拒绝。高差不改变截面。 */
    @Test void stealthCylinderPreservesAspectBoundaries() {
        TestJet jet = jet("[0.125,0.5,0.25]");
        for (int dy : new int[]{-4000, 0, 4000}) {
            Vec3 origin = jet.position().add(0, dy, 0);
            for (Vec3 edge : List.of(new Vec3(0,0,250), new Vec3(1000,0,0),
                    new Vec3(-1000,0,0), new Vec3(0,0,-500))) {
                assertFalse(RVP_AspectRcs.outsideDetectionRange(jet, origin.add(edge), 2000));
                assertTrue(RVP_AspectRcs.outsideDetectionRange(jet, origin.add(edge).add(edge.normalize()), 2000));
            }
            assertFalse(RVP_AspectRcs.outsideDetectionRange(jet, origin, 2000));
        }
    }

    /** 剖面中的侧向因子已达上限，仍按水平距离计算。 */
    @Test void cappedAspectDoesNotRevertToSlantRange() {
        TestJet jet = jet("[0.25,1,0.5]");
        assertFalse(RVP_AspectRcs.outsideDetectionRange(jet, jet.position().add(1999, 3500, 0), 2000));
        assertTrue(RVP_AspectRcs.outsideDetectionRange(jet, jet.position().add(2001, 3500, 0), 2000));
    }

    /** 普通固定翼及纯坐标目标仍保留空间距离。 */
    @Test void otherTargetsRetainSlantRange() {
        for (String profile : new String[]{null, "[1,1,1]", "[600,600,600]"}) {
            TestJet jet = jet(profile);
            Vec3 start = jet.position();
            Vec3 end = start.add(0, 400, 300);
            assertEquals(250000.0, RVP_AspectRcs.radarDistanceSqr(jet, start, end));
            assertEquals(250000.0, RVP_AspectRcs.radarDistanceSqr(null, start, end));
        }
    }

    private static final class TestJet extends FixedWingVehicle {
        private TestJet() { super(null, null); }
        @Override public List<PartUnit<?>> getPartUnits() { return List.of(); }
    }
}
