package org.ywzj.rvp.guidance;

import org.ywzj.rvp.weapon.data.RVP_Range;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record RVP_GuidanceActiveConfig(
        RVP_GuidancePhase phase,
        RVP_EnumGuidanceType guidanceType,
        RVP_Range<Integer> tickRange,
        RVP_Range<Float> targetDistanceRange,
        RVP_Range<Float> altitudeRange,
        int maxLockAngle,
        /** 末段自主搜索半角，单位度；null 时使用基础锁定半角。 */
        Float seekerSearchHalfAngle,
        int maxGuidanceAngle,
        Integer guidanceAngleSwitchTick,
        Integer lateMaxGuidanceAngle,
        Integer scanIntervalTick,
        boolean predictTargetPos,
        float predictTargetPosGain,
        float maxLateralAccel,
        int predictTargetPosStartTick,
        Float topAttackHeight,
        Integer cruiseStartTick,
        float cruiseEndHorizontalDist,
        float cruiseGravityScale,
        float cruiseLevelingFactor,
        Map<RVP_Range<Float>, RVP_Range<Float>> angleGate,
        int angleGateLockOutTick,
        int activeRadarActivationRange,
        int relayLostSelfDestructTick,
        boolean enableInertialGuidance,
        boolean ignoreFlares,
        boolean ignoreChaff,
        float jamResistance,
        float dircmResistance,
        boolean homeOnJam,
        float decoyFilter,
        int radiationPulseMemoryTick,
        int armMemoryTick,
        float armLockedEmitterBonus,
        float gpsSpreadRadius,
        int hitlMaxTurnDegPerTick,
        String hitlSignalSource,
        int hitlMaxControlDist,
        int hitlMaxControlTick,
        int hitlMaxLookOffset,
        List<String> hitlVideoModes,
        boolean semiCorrectionEnabled,
        float semiCorrectionStiffness,
        float semiCorrectionDamping,
        float semiCorrectionWobble,
        RVP_PresetBallisticProfile presetBallistic,
        float loftHeightAboveTarget,
        float loftEndDistance,
        float loftBlendDistance,
        boolean antiShipSeeker,
        int seekerJamLimit,
        float seekerFovShrinkFactor,
        Integer seekerShutOffTime,
        float chaffResistance,
        /** 迎头角度门（度），0 关闭；目标朝弹体飞行且速度与弹目视线夹角不超过本值时干扰不脱锁。 */
        float seekerAngleGateHeadOn,
        /** 尾追角度门（度），0 关闭；目标背离弹体飞行且速度与弹目视线夹角不超过本值时干扰不脱锁。 */
        float seekerAngleGateTailChase,
        /** 加力迎头角度门（度），仅固定翼战斗机加力状态替代常规迎头门；未配置时等于常规迎头门。 */
        float seekerAngleGateAfterburnerHeadOn,
        /** 加力尾追角度门（度），仅固定翼战斗机加力状态替代常规尾追门；未配置时等于常规尾追门。 */
        float seekerAngleGateAfterburnerTailChase
) {
    public RVP_GuidanceActiveConfig {
        phase = phase == null ? RVP_GuidancePhase.MAIN : phase;
        guidanceType = guidanceType == null ? RVP_EnumGuidanceType.NONE : guidanceType;
        maxLockAngle = Math.max(maxLockAngle, 0);
        maxGuidanceAngle = Math.max(maxGuidanceAngle, 0);
        scanIntervalTick = scanIntervalTick == null ? null : Math.max(scanIntervalTick, 1);
        predictTargetPosGain = Math.max(predictTargetPosGain, 0f);
        maxLateralAccel = Math.max(maxLateralAccel, 0f);
        predictTargetPosStartTick = Math.max(predictTargetPosStartTick, 0);
        cruiseStartTick = cruiseStartTick == null ? null : Math.max(cruiseStartTick, 0);
        cruiseEndHorizontalDist = Math.max(cruiseEndHorizontalDist, 0f);
        cruiseLevelingFactor = Math.max(cruiseLevelingFactor, 0f);
        angleGate = immutableMapAllowingNullValues(angleGate);
        angleGateLockOutTick = Math.max(angleGateLockOutTick, 0);
        activeRadarActivationRange = Math.max(activeRadarActivationRange, 0);
        relayLostSelfDestructTick = Math.max(relayLostSelfDestructTick, 0);
        jamResistance = Math.max(jamResistance, 0f);
        dircmResistance = Math.max(dircmResistance, 0f);
        decoyFilter = Math.max(decoyFilter, 0f);
        radiationPulseMemoryTick = Math.max(radiationPulseMemoryTick, 0);
        armMemoryTick = Math.max(armMemoryTick, 0);
        gpsSpreadRadius = Math.max(gpsSpreadRadius, 0f);
        hitlMaxTurnDegPerTick = Math.max(hitlMaxTurnDegPerTick, 0);
        hitlSignalSource = hitlSignalSource == null ? "RADIO" : hitlSignalSource;
        hitlMaxControlDist = Math.max(hitlMaxControlDist, 0);
        hitlMaxControlTick = Math.max(hitlMaxControlTick, 0);
        hitlMaxLookOffset = Math.max(hitlMaxLookOffset, 0);
        hitlVideoModes = hitlVideoModes == null ? List.of() : List.copyOf(hitlVideoModes);
        semiCorrectionStiffness = Math.max(semiCorrectionStiffness, 0f);
        semiCorrectionDamping = Math.max(semiCorrectionDamping, 0f);
        semiCorrectionWobble = Math.max(semiCorrectionWobble, 0f);
        presetBallistic = presetBallistic == null ? RVP_PresetBallisticProfile.inactive() : presetBallistic;
        loftHeightAboveTarget = Math.max(loftHeightAboveTarget, 0f);
        loftEndDistance = Math.max(loftEndDistance, 0f);
        loftBlendDistance = Math.max(loftBlendDistance, 0f);
        seekerJamLimit = Math.max(1, seekerJamLimit);
        seekerFovShrinkFactor = Float.isFinite(seekerFovShrinkFactor) ? Math.max(0.1f, seekerFovShrinkFactor) : 1.0f;
        seekerShutOffTime = seekerShutOffTime == null ? null : Math.max(0, seekerShutOffTime);
        chaffResistance = Float.isFinite(chaffResistance) ? Math.max(0f, chaffResistance) : 0f;
        // 角度门钳制到 0～90：0 表示关闭；超过 90 的锥没有物理意义。
        seekerAngleGateHeadOn = Float.isFinite(seekerAngleGateHeadOn)
                ? Math.max(0f, Math.min(90f, seekerAngleGateHeadOn)) : 0f;
        seekerAngleGateTailChase = Float.isFinite(seekerAngleGateTailChase)
                ? Math.max(0f, Math.min(90f, seekerAngleGateTailChase)) : 0f;
        seekerAngleGateAfterburnerHeadOn = Float.isFinite(seekerAngleGateAfterburnerHeadOn)
                ? Math.max(0f, Math.min(90f, seekerAngleGateAfterburnerHeadOn)) : 0f;
        seekerAngleGateAfterburnerTailChase = Float.isFinite(seekerAngleGateAfterburnerTailChase)
                ? Math.max(0f, Math.min(90f, seekerAngleGateAfterburnerTailChase)) : 0f;
    }

    public int trackAngleAt(int flightTick) {
        return guidanceAngleSwitchTick != null && guidanceAngleSwitchTick >= 0
                && flightTick >= guidanceAngleSwitchTick && lateMaxGuidanceAngle != null
                ? Math.max(0, lateMaxGuidanceAngle) : maxGuidanceAngle;
    }

    public float maxLockHalfAngle() {
        return maxLockAngle * 0.5f;
    }

    /** 提供红外与雷达候选捕获的锥角，保持持续跟踪与干扰物检测的既有角度来源。 */
    public float resolveSeekerSearchHalfAngle() {
        return seekerSearchHalfAngle == null ? maxLockHalfAngle() : seekerSearchHalfAngle;
    }

    /** 飞行期本阶段的扫描间隔，单位为 tick。缺省时沿用 2 tick，配置读数仍可为空。 */
    public int resolveScanIntervalTick() {
        return scanIntervalTick == null ? 2 : scanIntervalTick;
    }

    private static <K, V> Map<K, V> immutableMapAllowingNullValues(Map<K, V> source) {
        if (source == null) {
            return null;
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
