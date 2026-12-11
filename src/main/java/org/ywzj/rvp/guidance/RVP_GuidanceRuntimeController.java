package org.ywzj.rvp.guidance;

import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.dircm.RVP_JamDeflectionHelper;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.vehicle.RVP_FcsState;
import org.ywzj.rvp.weapon.data.RVP_GuidanceData;
import org.ywzj.rvp.weapon.data.RVP_Range;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;

/** Executes exactly one guidance type from the new MAIN/TERMINAL schema. */
public final class RVP_GuidanceRuntimeController {

    private RVP_GuidanceRuntimeController() {}

    public static boolean tick(RVP_BaseBullet projectile) {
        // 调用同一个实体制导入口；游戏中的目标观测始终由已注册的制导源提供。
        return tick(projectile, null);
    }

    /**
     * 实体制导的外部观测入口：只允许替换“本刻看到了哪个目标”，其余阶段、门控、转向与气动仍执行原链。
     *
     * @param projectile 正在执行实体飞行的弹体
     * @param observation 可选目标观测提供者；null 使用生产制导源，独立数值环境可提供明确的实体/坐标观测
     * @return 本刻是否成功执行制导
     */
    public static boolean tick(RVP_BaseBullet projectile,
            java.util.function.Function<RVP_GuidanceRuntimeContext, RVP_GuidanceIntent> observation) {
        // DIRCM 被干扰：丢制导（不执行任何制导源，等效 NONE 意图直飞）+ 每 tick 强制偏转。
        // 干扰资格及永久/临时状态由 DIRCM 系统决定；临时计时归零后由管理器恢复。
        // 本入口只消费已经写入的干扰状态，不扩展受干扰弹种。双端安全：无客户端类型引用。
        if (projectile.dircmJammed) {
            if (!projectile.level().isClientSide()) {
                RVP_JamDeflectionHelper.applyDeflection(projectile);
            }
            return false;
        }
        RVP_WeaponData data = projectile.getRvpData();
        if (data == null) {
            return false;
        }
        RVP_GuidanceData guidance = data.getGuidanceData();
        // 调用统一阶段入口；导弹在管理导引头前也调用同一入口，重复调用不会越过保护门。
        updatePhase(projectile);
        RVP_GuidanceActiveConfig active = RVP_GuidanceModelResolver.resolveActive(
                guidance,
                projectile.getGuidancePhaseState().phase()
        );
        // 一般的末段搜索失败后沿用主段快照；红外闭眼后由末段飞向冻结点。
        RVP_GuidanceIntent captured = null;
        if (projectile.isTerminalSeekerHandoffPending()) {
            var previousEntity = projectile.getTargetEntity();
            Vec3 previousPoint = projectile.getTargetPos();
            var terminalContext = new RVP_GuidanceRuntimeContext(projectile, data, active);
            // 档案试飞的主段和末段都只观察场景目标，避免末段切换时搜到玩家世界里的其他实体。
            captured = observation == null
                    ? org.ywzj.rvp.guidance.runtime.RVP_RuntimeTerminalSeekerHandoff.acquire(terminalContext)
                    : observation.apply(terminalContext);
            if (projectile.isRemoved()) return false;
            if (captured.success()) {
                projectile.markTerminalSeekerCaptured();
            } else if (!projectile.isInfraredFlareReacquiring()) {
                // 失败的末段试探不能清掉主段目标；反制计时本身仍保留在导引头状态里。
                projectile.setTargetEntity(previousEntity);
                projectile.setGuidanceTargetPos(previousPoint);
                // 试探仍按末段配置，未捕获时再按共同的只读规则取本刻操纵段。
                active = projectile.getGuidancePhaseState().resolveEffectiveConfig(data, projectile.hasTerminalSeekerCaptured());
            }
        }
        projectile.setActiveStageName(projectile.getGuidancePhaseState().phase().name());
        projectile.setActiveSourceType(active.guidanceType());

        RVP_Range<Integer> tickRange = active.tickRange();
        if (tickRange != null && !tickRange.contains(projectile.getFlightTickCount())) {
            return false;
        }

        // 火控系统失效：依赖本车照射/指令链的弹种失去制导，直接按当前弹道惯性飞行。
        if (fcsBlocksGuidance(projectile, active.guidanceType())) {
            return false;
        }

        boolean activeSeekerSearch = (active.guidanceType() == RVP_EnumGuidanceType.ARH
                || active.guidanceType() == RVP_EnumGuidanceType.AIR) && projectile.isAutonomousSeekerOn();
        if (projectile.datalinkFlight().isWaiting() && !activeSeekerSearch) return false;

        RVP_RuntimeGuidanceSource source = RVP_RuntimeGuidanceSourceRegistry.get(active.guidanceType());
        if (source == null) {
            return false;
        }

        RVP_GuidanceRuntimeContext context = new RVP_GuidanceRuntimeContext(projectile, data, active);
        // 外部环境只提供观测，不能替换下面的惯性回退或实体转向执行器。
        RVP_GuidanceIntent intent = captured != null && captured.success() ? captured
                : observation == null ? source.evaluate(context) : observation.apply(context);
        // 排队弹仅保留自主搜索。即使制导源有记忆点，在真正捕获之前也不能用它转向。
        if (projectile.datalinkFlight().isWaiting()) return false;
        if (!intent.success() && active.enableInertialGuidance()) {
            Vec3 memory = projectile.getLastGuidancePos();
            if (memory != null) {
                intent = RVP_GuidanceIntent.point(memory, false, 1.0, active.guidanceType());
            }
        }
        if (!intent.success()) {
            return false;
        }
        return RVP_GuidanceRuntimeMath.applyIntent(context, intent);
    }

    static boolean isFcsDependentGuidance(RVP_EnumGuidanceType type) {
        return type == RVP_EnumGuidanceType.LH || type == RVP_EnumGuidanceType.SALH
                || type == RVP_EnumGuidanceType.LBR || type == RVP_EnumGuidanceType.SACLOS
                || type == RVP_EnumGuidanceType.SARH;
    }

    private static boolean fcsBlocksGuidance(RVP_BaseBullet projectile, RVP_EnumGuidanceType type) {
        return isFcsDependentGuidance(type) && RVP_FcsState.isDestroyed(projectile.getShooterVehicle());
    }

    /** 统一实体与通用制导的阶段更新，避免实体先切段绕过冷发射保护。 */
    public static void updatePhase(RVP_BaseBullet projectile) {
        // 调用配置出口，无配置或被强制干扰时不推进阶段。
        RVP_WeaponData data = projectile.getRvpData();
        if (data == null || projectile.dircmJammed) return;
        RVP_GuidanceData guidance = data.getGuidanceData();
        if (guidance.getTerminalGuidance() == null || projectile.getGuidancePhaseState().isTerminal()) return;
        if (guidance.getGuidanceType() != RVP_EnumGuidanceType.GPS
                || !RVP_PresetBallisticProfile.of(guidance).active()) {
            // 非预设弹只调用原状态机，不增加世界高度查询与姿态门。
            projectile.getGuidancePhaseState().update(guidance.getTerminalGuidance(),
                    RVP_GuidanceTransitionContext.from(projectile));
            return;
        }
        // 调用共同目标解析器，切段距离和可接管方向必须对着同一个目标。
        Vec3 target = RVP_GuidanceTransitionContext.resolveTarget(projectile);
        RVP_GuidanceActiveConfig terminal = RVP_GuidanceModelResolver.resolveActive(
                guidance, RVP_GuidancePhase.TERMINAL);
        // 预设弹先完成上升转弯，进入下降侧后才交给末段雷达，避免近距离发射刚转头就切走。
        boolean canSteer = target != null && projectile.getDeltaMovement().y <= 0.0
                && RVP_GuidanceRuntimeGeometry.passesTrackLimits(projectile, target, terminal);
        // 调用可单测阶段入口；计时、初始化、姿态就绪必须一起通过。
        updatePhase(projectile.getGuidancePhaseState(), guidance,
                RVP_GuidanceTransitionContext.from(projectile), projectile.getColdLaunchTimeTick(),
                data.getResolvedIgnitionDelayTick(), projectile.hasPresetProfileInitialized(), canSteer);
    }

    /** 纯阶段编排供边界回归使用；非 PRESET 保留原有切换条件。 */
    static boolean updatePhase(RVP_GuidancePhaseState state, RVP_GuidanceData guidance,
            RVP_GuidanceTransitionContext context, int coldLaunchTick, int ignitionTick,
            boolean presetInitialized, boolean terminalCanSteer) {
        // 调用 PRESET 参数与冷发射门；未初始化或姿态不可接管时继续主段转弯。
        boolean preset = guidance.getGuidanceType() == RVP_EnumGuidanceType.GPS
                && RVP_PresetBallisticProfile.of(guidance).active();
        if (preset && (shouldDeferPresetTerminalTransition(guidance, context.tick(),
                coldLaunchTick, ignitionTick) || !presetInitialized || !terminalCanSteer)) return false;
        // 调用原状态机保留单向切换语义，不倒退已生效的阶段。
        return state.update(guidance.getTerminalGuidance(), context);
    }

    /**
     * 判断 PRESET 弹是否仍处于必须保留主段制导的发射窗口。
     *
     * <p>该门只影响已经配置 PRESET 且带终端段的弹体；普通 GPS/ARH 弹仍完全使用原有
     * 终端切换条件。窗口取冷发射时长和发动机点火延迟的较大值，确保主段至少有机会
     * 写入一帧非竖直速度后，再允许近距离目标触发终端段。</p>
     */
    static boolean shouldDeferPresetTerminalTransition(
            RVP_GuidanceData guidance,
            int flightTick,
            int coldLaunchTick,
            int ignitionDelayTick
    ) {
        if (guidance == null
                || guidance.getTerminalGuidance() == null
                || !RVP_PresetBallisticProfile.of(guidance).active()) {
            return false;
        }
        int launchWindowEnd = Math.max(
                Math.max(coldLaunchTick, 0), Math.max(ignitionDelayTick, 0));
        return Math.max(flightTick, 0) < launchWindowEnd;
    }
}
