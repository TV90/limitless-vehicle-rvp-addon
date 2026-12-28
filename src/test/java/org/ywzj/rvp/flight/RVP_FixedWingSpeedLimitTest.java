package org.ywzj.rvp.flight;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RVP_FixedWingSpeedLimitTest {
    @Test
    void ignoreInvalidConfig() {
        // 无效字段不注册限速。
        for (double k : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertEquals(0, RVP_FixedWingSpeedLimit.blocksPerTick(k));
        }
    }

    @Test
    void noBrakingBelowLimit() {
        // 验证起飞与临界速度下原向量保持不变。
        double cap = RVP_FixedWingSpeedLimit.blocksPerTick(150);
        for (Vec3 v : new Vec3[]{Vec3.ZERO, new Vec3(1, .2, 1), new Vec3(cap, 0, 0)}) {
            assertSame(v, RVP_FixedWingSpeedLimit.limit(v, cap));
        }
    }

    @Test
    void capFullVelocityAndKeepDirection() {
        // 验证平飞、爬升和俯冲的 HUD 合速度以及限速前后的方向。
        double cap = RVP_FixedWingSpeedLimit.blocksPerTick(150);
        for (Vec3 v : new Vec3[]{new Vec3(0, 0, 3), new Vec3(1, 3, -1), new Vec3(0, -4, 2)}) {
            Vec3 out = RVP_FixedWingSpeedLimit.limit(v, cap);
            assertEquals(150, out.length() * 72, 1e-9);
            assertEquals(1, out.normalize().dot(v.normalize()), 1e-9);
        }
    }
}
