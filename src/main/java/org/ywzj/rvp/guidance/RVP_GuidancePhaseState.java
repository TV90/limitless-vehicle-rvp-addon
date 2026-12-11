package org.ywzj.rvp.guidance;

import org.ywzj.rvp.weapon.data.RVP_TerminalGuidanceData;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;

/** Owns the one-way MAIN to TERMINAL transition for one projectile. */
public final class RVP_GuidancePhaseState {

    /** 当前搜索阶段；开始末段搜索后，操纵权可能仍在主段。 */
    private RVP_GuidancePhase phase = RVP_GuidancePhase.MAIN;

    public RVP_GuidancePhase phase() {
        return phase;
    }

    public boolean isTerminal() {
        return phase == RVP_GuidancePhase.TERMINAL;
    }

    /** 只读本刻生效的完整配置。调用方可传入发射配置或从客户端武器索引补取的配置。 */
    public RVP_GuidanceActiveConfig resolveEffectiveConfig(RVP_WeaponData data, boolean captured) {
        // 只选择要读取的段；搜索阶段和交接标志仍由飞行控制器推进。
        var effective = !captured && usesTerminalSeekerHandoff(data) ? RVP_GuidancePhase.MAIN : phase;
        return RVP_GuidanceModelResolver.resolveActive(data, effective);
    }

    /** 已进入需要捕获才接管的末段；捕获后仍保留这一配置语义。 */
    public boolean usesTerminalSeekerHandoff(RVP_WeaponData data) {
        if (!isTerminal() || data == null) return false;
        var guidance = data.getGuidanceData();
        var terminal = guidance.getTerminalGuidance();
        if (terminal == null) return false;
        if (!terminal.isRetainMainGuidanceUntilCapture()) {
            return guidance.getGuidanceType() == RVP_EnumGuidanceType.SACLOS && guidance.getDatalinkLimit() > 0
                    && (terminal.getGuidanceType() == RVP_EnumGuidanceType.ARH
                    || terminal.getGuidanceType() == RVP_EnumGuidanceType.IR
                    || terminal.getGuidanceType() == RVP_EnumGuidanceType.AIR);
        }
        // 使用配置规范化后的类型，末段 AIR 与 IR 共用同一交接规则。
        return switch (terminal.getGuidanceType()) {
            case IR, ARH, ARM -> true;
            default -> false;
        };
    }

    /**
     * 直接恢复持久化的 MAIN/TERMINAL 状态，不重新计算转换条件。
     *
     * @param restoredPhase SavedData 中保存的相位；null 安全回退 MAIN
     */
    public void restore(RVP_GuidancePhase restoredPhase) {
        phase = restoredPhase == null ? RVP_GuidancePhase.MAIN : restoredPhase;
    }

    public boolean update(
            RVP_TerminalGuidanceData terminal,
            RVP_GuidanceTransitionContext context
    ) {
        if (phase == RVP_GuidancePhase.TERMINAL || terminal == null || context == null) {
            return false;
        }
        if (!matches(terminal, context)) {
            return false;
        }
        phase = RVP_GuidancePhase.TERMINAL;
        return true;
    }

    public static boolean matches(
            RVP_TerminalGuidanceData terminal,
            RVP_GuidanceTransitionContext context
    ) {
        if (terminal == null || context == null) {
            return false;
        }

        Integer startTick = terminal.getGuidanceStartTick();
        if (startTick != null && context.tick() < startTick) {
            return false;
        }

        Float startDistance = terminal.getGuidanceStartDist();
        if (startDistance != null
                && (context.targetDistance() < 0 || context.targetDistance() > startDistance)) {
            return false;
        }

        Float startHorizontalDistance = terminal.getGuidanceStartHorizontalDist();
        if (startHorizontalDistance != null
                && (context.targetHorizontalDistance() < 0
                || context.targetHorizontalDistance() > startHorizontalDistance)) {
            return false;
        }
        return true;
    }
}
