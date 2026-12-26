package org.ywzj.rvp.guidance.loft;

import org.junit.jupiter.api.Test;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AeroSteeringLimits;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_TargetMotionState;

import static org.junit.jupiter.api.Assertions.*;

/** 普通高抛的距离曲线和动态时间上限。 */
class RVP_LoftProfileTest {
    /** 用满动压下的匀速目标核对退出距离之前的可用时间。 */
    private static double dynamic(double distance, double dy, double vz) {
        var motion = new RVP_TargetMotionState(new Vec3(0, dy, distance), new Vec3(0, 0, vz), Vec3.ZERO, 0);
        var limits = new RVP_AeroSteeringLimits(null, 0.1f, 6.2, 1, 0, 0, true, 60);
        // 调用正式入口，保证时间预测使用真实目标。
        return RVP_LoftProfile.resolveWeight(Vec3.ZERO, new Vec3(0, 0, 6.2), motion, 100, 700, 700, limits);
    }

    @Test
    void closingAndHeightLimitOnlyTheRemainingLoft() {
        // 对比同一水平距离下的迎头、追尾、高差和退出边界。
        assertEquals(0.3948, dynamic(1100, 0, -5), 0.0001);
        assertEquals(0.4868, dynamic(1100, 0, 3), 0.0001);
        assertEquals(0.0251, dynamic(1100, 50, -5), 0.0001);
        assertEquals(dynamic(1100, 50, -5), dynamic(1100, -50, -5));
        assertEquals(0, dynamic(700, 0, -5));
        assertEquals(0, dynamic(800, 0, -5));
        assertEquals(0, dynamic(1100, 150, -5));
        assertEquals(dynamic(1100, 0, 3), dynamic(1100, 0, 8));
    }

    /** 从转向因子折算过载，开启攻角响应。 */
    private static final RVP_AeroSteeringLimits AERO =
            new RVP_AeroSteeringLimits(null, 0.12f, 2, 1, 0, 0, true, 60);

    @Test
    void speedAndPressureAffectTheTransition() {
        // 调用正式高抛权重，在相同位置比较满动压下的不同速率和同速下的不同密度。
        var thin = new RVP_AeroSteeringLimits(null, 0.12f, 2, 0.25, 0, 0, true, 60);
        double normal = RVP_LoftProfile.weight(800, 200, 700, 2, AERO);
        assertTrue(RVP_LoftProfile.weight(800, 200, 700, 4, AERO) < normal);
        assertTrue(RVP_LoftProfile.weight(800, 200, 700, 2, thin) < normal);
        assertTrue(RVP_LoftProfile.weight(900, 200, 700, 2, AERO) < 1);
    }

    @Test
    void explicitGAndZeroAuthorityRemainBounded() {
        // 用显式过载检查两个预算档位，以及零过载时无穷转弯半径的上限。
        var weak = new RVP_AeroSteeringLimits(1.0, 0.12f, 2, 1, 0, 0, true, 60);
        var strong = new RVP_AeroSteeringLimits(100.0, 0.12f, 2, 1, 0, 0, true, 60);
        var zero = new RVP_AeroSteeringLimits(0.0, 0.12f, 2, 1, 0, 0, true, 60);
        assertTrue(RVP_LoftProfile.weight(80, 65, 18, 2, weak)
                < RVP_LoftProfile.weight(80, 65, 18, 2, strong));
        assertEquals(0.5, RVP_LoftProfile.weight(83, 65, 18, 2, zero), 1e-9);
    }

    @Test
    void keepsDistanceGateAndExistingDisabledCurve() {
        var disabled = new RVP_AeroSteeringLimits(null, 0.12f, 2, 1, 0, 0, false, 0);
        // 关闭气动和速度为零时保持原有半程权重；显式硬切不引入额外区间。
        assertEquals(0.5, RVP_LoftProfile.weight(100, 80, 40, 2, disabled));
        assertEquals(0.5, RVP_LoftProfile.weight(100, 80, 40, 0, AERO));
        assertEquals(0, RVP_LoftProfile.weight(80, 80, 0, 2, AERO));
        assertEquals(1, RVP_LoftProfile.weight(81, 80, 0, 2, AERO));
        assertEquals(0, RVP_LoftProfile.weight(600, 700, 700, 3, AERO));
    }

    @Test
    void shortBlendIsContinuousAndMonotoneAtFixedBudget() {
        double previous = 0;
        for (int i = 0; i <= 400; i++) {
            // 逐点经过退出边界与完整高抛区间，检查不会突然跳变或产生负权重。
            double weight = RVP_LoftProfile.weight(64 + i * 0.1, 65, 18, 3, AERO);
            assertTrue(weight >= previous && weight <= 1 && weight - previous < 0.01);
            previous = weight;
        }
        assertEquals(1, previous);
    }
}
