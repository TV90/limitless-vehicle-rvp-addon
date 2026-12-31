package org.ywzj.rvp.guidance;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RVP_IrRangeTest {
    private static final Vec3 ORIGIN = new Vec3(70, 100, -80);

    // 同一水平位置的目标，无论在上方还是下方都适用相同的红外距离区间。
    @Test void infraredRadiusIgnoresAltitude() {
        for (var type : new RVP_EnumGuidanceType[]{RVP_EnumGuidanceType.IR, RVP_EnumGuidanceType.AIR}) {
            for (double y : new double[]{-2500, 0, 2500}) {
                assertEquals(0.0, RVP_GuidanceRuntimeGeometry.rangeDistance(ORIGIN, ORIGIN.add(0, y, 0), type));
                assertEquals(600.0, RVP_GuidanceRuntimeGeometry.rangeDistance(ORIGIN, ORIGIN.add(360, y, -480), type));
                assertEquals(768.0, RVP_GuidanceRuntimeGeometry.rangeDistance(ORIGIN, ORIGIN.add(0, y, 768), type));
                assertTrue(RVP_GuidanceRuntimeGeometry.rangeDistance(ORIGIN, ORIGIN.add(768, y, 1), type) > 768);
            }
        }
    }

    // 其他制导方式仍使用斜距，红外视场也要保留垂直方向的夹角。
    @Test void preservesNonInfraredDistanceAndThreeDimensionalFieldOfView() {
        Vec3 offset = new Vec3(0, 600, 600);
        for (var type : RVP_EnumGuidanceType.values()) {
            if (type == RVP_EnumGuidanceType.IR || type == RVP_EnumGuidanceType.AIR) continue;
            assertEquals(offset.length(), RVP_GuidanceRuntimeGeometry.rangeDistance(ORIGIN, ORIGIN.add(offset), type), type.name());
        }
        assertFalse(RVP_GuidanceRuntimeGeometry.withinAngle(new Vec3(0, 0, 1), offset, 30));
        assertTrue(RVP_GuidanceRuntimeGeometry.withinAngle(new Vec3(0, 0, 1), offset, 60));
    }
}

