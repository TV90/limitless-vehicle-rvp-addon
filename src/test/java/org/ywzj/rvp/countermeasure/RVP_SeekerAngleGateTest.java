package org.ywzj.rvp.countermeasure;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 迎头/尾追双阈值角度门纯数学：验证点积符号分侧、阈值边界、关闭态与退化输入。 */
class RVP_SeekerAngleGateTest {

    /** 弹目视线单位向量：目标在弹体正 +X 方向。 */
    private static final Vec3 LOS = new Vec3(1.0, 0.0, 0.0);

    /** 两侧阈值都为 0 时角度门整体关闭，任何几何都不脱锁豁免。 */
    @Test
    void disabledWhenBothThresholdsZero() {
        assertFalse(RVP_CountermeasureState.angleGateOpen(new Vec3(-1, 0, 0), LOS, 0f, 0f));
        assertFalse(RVP_CountermeasureState.angleGateOpen(new Vec3(1, 0, 0), LOS, 0f, 0f));
    }

    /** 正迎头（目标朝弹体飞）：迎头阈值内开，超阈值关；迎头 0 时该侧不生效。 */
    @Test
    void headOnConeUsesHeadOnThresholdOnly() {
        Vec3 headOn = new Vec3(-1, 0, 0);
        assertTrue(RVP_CountermeasureState.angleGateOpen(headOn, LOS, 35f, 0f));
        // 尾追阈值再大也不能让迎头目标吃尾追门。
        assertFalse(RVP_CountermeasureState.angleGateOpen(headOn, LOS, 0f, 50f));

        // 30° 偏轴迎头：35° 门开、20° 门关。
        double rad = Math.toRadians(30);
        Vec3 off30 = new Vec3(-Math.cos(rad), 0, Math.sin(rad));
        assertTrue(RVP_CountermeasureState.angleGateOpen(off30, LOS, 35f, 0f));
        assertFalse(RVP_CountermeasureState.angleGateOpen(off30, LOS, 20f, 0f));
    }

    /** 正尾追（目标背离弹体飞）：尾追阈值内开，迎头阈值不起作用。 */
    @Test
    void tailChaseConeUsesTailChaseThresholdOnly() {
        Vec3 tail = new Vec3(1, 0, 0);
        assertTrue(RVP_CountermeasureState.angleGateOpen(tail, LOS, 0f, 50f));
        assertFalse(RVP_CountermeasureState.angleGateOpen(tail, LOS, 35f, 0f));

        // 45° 偏轴尾追：50° 门开、30° 门关。
        double rad = Math.toRadians(45);
        Vec3 off45 = new Vec3(Math.cos(rad), 0, Math.sin(rad));
        assertTrue(RVP_CountermeasureState.angleGateOpen(off45, LOS, 0f, 50f));
        assertFalse(RVP_CountermeasureState.angleGateOpen(off45, LOS, 0f, 30f));
    }

    /** 正侧向（速度垂直于视线）：两侧阈值都关，干扰物正常生效。 */
    @Test
    void beamGeometryNeverOpens() {
        Vec3 beam = new Vec3(0, 0, 1);
        assertFalse(RVP_CountermeasureState.angleGateOpen(beam, LOS, 35f, 35f));
        assertFalse(RVP_CountermeasureState.angleGateOpen(beam, LOS, 90f, 90f));
    }

    /** 悬停/静止目标不存在多普勒差，门始终关闭。 */
    @Test
    void stationaryTargetNeverOpens() {
        assertFalse(RVP_CountermeasureState.angleGateOpen(Vec3.ZERO, LOS, 35f, 35f));
        assertFalse(RVP_CountermeasureState.angleGateOpen(new Vec3(0.001, 0, 0), LOS, 35f, 35f));
    }

    /** 视线向量不做单位化假设；非归一化轴按单位化后判定。 */
    @Test
    void nonNormalizedLineOfSightStillWorks() {
        assertTrue(RVP_CountermeasureState.angleGateOpen(new Vec3(-1, 0, 0), new Vec3(5, 0, 0), 35f, 35f));
    }

    /** 超过 90 的阈值按 90 处理（正侧向仍不开），避免配置越界把整个半球都当锥内。 */
    @Test
    void oversizedThresholdClampsToNinety() {
        Vec3 beam = new Vec3(0, 0, 1);
        assertFalse(RVP_CountermeasureState.angleGateOpen(beam, LOS, 120f, 120f));
    }

    /** null 输入按门关处理（防御性，正常调用不会出现）。 */
    @Test
    void nullInputsAreClosed() {
        assertFalse(RVP_CountermeasureState.angleGateOpen(null, LOS, 35f, 35f));
        assertFalse(RVP_CountermeasureState.angleGateOpen(new Vec3(-1, 0, 0), null, 35f, 35f));
    }

    /** 加力角度门只对固定翼战斗机、有动力且油门超过 100% 生效。 */
    @Test
    void afterburnerGateRequiresFighterPoweredAndThrottleOver100() {
        assertTrue(RVP_CountermeasureState.usesAfterburnerAngleGate(true, true, 100.1f));
        assertFalse(RVP_CountermeasureState.usesAfterburnerAngleGate(true, true, 100f));
        assertFalse(RVP_CountermeasureState.usesAfterburnerAngleGate(false, true, 150f));
        assertFalse(RVP_CountermeasureState.usesAfterburnerAngleGate(true, false, 150f));
    }
}