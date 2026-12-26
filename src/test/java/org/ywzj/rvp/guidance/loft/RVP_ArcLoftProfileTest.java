package org.ywzj.rvp.guidance.loft;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_BallisticTrajectoryMath;
import org.ywzj.rvp.guidance.trajectorymath.util.RVP_AeroSteeringLimits;
import org.ywzj.rvp.weapon.data.RVP_ArcLoftData;

import static org.junit.jupiter.api.Assertions.*;

/** 用水平航程核对弧顶与参考点，独立于弹体运动执行器。 */
class RVP_ArcLoftProfileTest {
    /** 参考发射点。 */
    private final Vec3 launch = new Vec3(0, 100, 0);
    /** 固定目标点。 */
    private final Vec3 target = new Vec3(0, 5, 1000);
    /** 默认弧线。 */
    private final RVP_ArcLoftData config = new RVP_ArcLoftData();

    @Test
    void changingSpeedOrAvailableLoadChangesTheReference() {
        // 固定设计参数，只改变速度或密度，确认前视消费本刻的可用过载。
        var full = new RVP_AeroSteeringLimits(10.0, 0.12f, 2, 1, 0, 0, true, 60);
        var thin = new RVP_AeroSteeringLimits(10.0, 0.12f, 2, 0.25, 0, 0, true, 60);
        double normal = RVP_BallisticTrajectoryMath.resolveLoftLookAhead(2, full);
        double limited = RVP_BallisticTrajectoryMath.resolveLoftLookAhead(2, thin);
        assertTrue(limited > normal);
        assertTrue(RVP_BallisticTrajectoryMath.resolveLoftLookAhead(4, full) > normal);
        // 同一位置，能力受限时先交回真实目标，正常预算仍在跟踪弧线。
        Vec3 here = target.add(0, 20, -(normal + limited) / 2);
        assertNotEquals(target, RVP_ArcLoftProfile.resolve(launch, target, here, target, config, normal).aim());
        var terminal = RVP_ArcLoftProfile.resolve(launch, target, here, target, config, limited);
        assertTrue(terminal.endpoint());
        assertEquals(target, terminal.aim());
    }

    @Test
    void zeroTurnAuthorityCannotSkipTheEntireArc() {
        // 转弯半径为无限时，前视采样仍必须有限且位于弧顶之前。
        var limits = new RVP_AeroSteeringLimits(0.0, 0, 1, 1, 0, 0, true, 60);
        double lead = RVP_BallisticTrajectoryMath.resolveLoftLookAhead(3, limits);
        Vec3 aim = RVP_ArcLoftProfile.resolve(launch, target, launch, target, config, lead).aim();
        assertTrue(aim.z > 0 && aim.z < 500 && aim.y > launch.y && aim.y < 130);
    }

    @Test
    void followsContinuousArcAndEndsAtTarget() {
        Vec3 previous = launch;
        for (int z = 0; z <= 1000; z++) {
            // 逐格检查参考点连续性；对比的是前视点，实际弹体由仿真另验。
            Vec3 aim = RVP_ArcLoftProfile.resolve(launch, target, launch.add(0, 0, z), target, config, 100).aim();
            if (z > 0) assertTrue(aim.distanceTo(previous) < 2);
            if (z == 0) assertTrue(aim.y >= launch.y && aim.y < launch.y + 5);
            if (aim.z == 500) assertEquals(130, aim.y, 1e-6);
            if (z >= 900) assertEquals(target, aim);
            previous = aim;
        }
    }

    @Test
    void respectsRangeAndHeight() {
        // 短程、竖直和零距离目标均直飞；恰好达到门槛时允许起弧。
        for (double distance : new double[]{0, 299, 300}) {
            Vec3 point = new Vec3(distance, 150, 0);
            var reference = RVP_ArcLoftProfile.resolve(launch, point, launch, point, config, 100);
            assertFalse(reference.endpoint());
            Vec3 aim = reference.aim();
            if (distance < 300) assertEquals(point, aim);
            else assertTrue(aim.y > launch.y);
        }
        assertEquals(launch, RVP_ArcLoftProfile.resolve(launch, launch, launch, launch, config, 100).aim());
    }

    @Test
    void newEmitterChangesBearingButDoesNotRestartClimb() {
        // 在下降段更换同高度的辐射源，进度仍由原始发射参考决定。
        Vec3 here = new Vec3(0, 100, 700);
        Vec3 moved = target.add(400, 0, 0);
        Vec3 oldAim = RVP_ArcLoftProfile.resolve(launch, target, here, target, config, 100).aim();
        Vec3 newAim = RVP_ArcLoftProfile.resolve(launch, target, here, moved, config, 100).aim();
        assertTrue(newAim.x > 0);
        assertEquals(oldAim.y, newAim.y, 1e-6);
    }
}
