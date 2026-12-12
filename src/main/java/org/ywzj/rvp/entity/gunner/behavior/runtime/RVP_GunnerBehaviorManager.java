package org.ywzj.rvp.entity.gunner.behavior.runtime;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.entity.gunner.flight.RVP_GunnerFlightAdapter;
import org.ywzj.rvp.entity.gunner.ai.RVP_GunnerDebugMonitor;
import org.ywzj.rvp.entity.gunner.ai.profile.GunnerProfile;
import org.ywzj.rvp.entity.gunner.ai.profile.GunnerProfileManager;
import org.ywzj.rvp.entity.gunner.behavior.action.RVP_GunnerActionGateway;
import org.ywzj.rvp.entity.gunner.behavior.action.RVP_GunnerActionResult;
import org.ywzj.rvp.entity.gunner.behavior.action.RVP_GunnerMovementActions;
import org.ywzj.rvp.entity.gunner.behavior.api.RVP_GunnerBehaviorContext;
import org.ywzj.rvp.entity.gunner.behavior.api.RVP_GunnerBehaviorIntent;
import org.ywzj.rvp.entity.gunner.behavior.api.RVP_GunnerBehaviorRuntime;
import org.ywzj.rvp.entity.gunner.behavior.api.RVP_GunnerIntentSink;
import org.ywzj.rvp.entity.gunner.behavior.api.RVP_IGunnerBehavior;
import org.ywzj.rvp.entity.gunner.behavior.config.RVP_GunnerBehaviorPlan;
import org.ywzj.rvp.entity.gunner.behavior.debug.RVP_GunnerBehaviorDebugSnapshot;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gunner schema v2 行为组合管理器。
 *
 * <p>管理器只负责固定阶段、行为生命周期、意图仲裁和动作提交；每个 Profile 提供自身编译后的计划。</p>
 */
public final class RVP_GunnerBehaviorManager {

    /** 全局 JSON 计划管理器。 */
    public static final RVP_GunnerBehaviorManager INSTANCE = new RVP_GunnerBehaviorManager(
            new RVP_GunnerActionIntentExecutor(RVP_GunnerActionGateway.INSTANCE));

    /** 确定性意图仲裁器。 */
    private final RVP_GunnerIntentArbiter arbiter = new RVP_GunnerIntentArbiter();
    /** 已仲裁意图执行器。 */
    private final RVP_IGunnerIntentExecutor executor;
    RVP_GunnerBehaviorManager(RVP_IGunnerIntentExecutor executor) {
        this.executor = executor;
    }

    /** 运行 KERNEL_PREPARE 到 KERNEL_CLEANUP 的阶段 D 固定行为计划。 */
    public void tick(GunnerEntity gunner, AbstractVehicle vehicle) {
        long behaviorStartedNanos = System.nanoTime();
        GunnerProfileManager profiles = GunnerProfileManager.INSTANCE;
        String profileId = profiles.normalizeProfileId(gunner.getProfileId()).toString();
        GunnerProfile profile = profiles.getProfile(profiles.normalizeProfileId(profileId));
        RVP_GunnerBehaviorPlan plan = profile.getBehaviorPlan();
        RVP_GunnerBehaviorContext context = RVP_GunnerBehaviorContext.create(
                gunner, vehicle, profile, profileId, profiles.getGeneration());
        RVP_GunnerBehaviorRuntime runtime = gunner.getBehaviorRuntime();
        if (runtime.requiresExit(context)) {
            // 对局身份、档案或载具变化时先释放旧方计划，不能把原目标保留到新方。
            exitBehaviors(gunner, runtime, runtime.previousPlan());
            cleanup(gunner, runtime.previousVehicle(), runtime.previousWeaponUnit());
            runtime.clear();
            context = context.withTarget(null);
        } else if (context.target() != null) {
            // 两次扫描之间目标也会换边，下一次决策开始前先撤销失效引用。
            var relation = context.observations().managedRelation(context.target());
            if (relation != null && relation != RVP_EnumIffRelation.HOSTILE) {
                gunner.setTrackedTarget(null);
                context = context.withTarget(null);
            }
        }
        runtime.bind(context, plan);
        synchronizeBehaviors(context, runtime, plan);

        // KERNEL_PREPARE：统一推进公共冷却，行为不得各自重复推进。
        gunner.tickCooldowns();
        TickSession session = new TickSession(context, arbiter, executor);

        // TARGET：所有适用索敌行为提交候选，再确定本 tick 唯一权威目标。
        planStage(RVP_IGunnerBehavior.Stage.TARGET, context, runtime, session, plan);
        session.execute(EnumSet.of(RVP_GunnerBehaviorIntent.Channel.TARGET));
        context = context.withTarget(gunner.getTrackedTarget());
        session.setContext(context);

        // EXECUTE_SUPPORT：补给、反制、雷达与在途制导先执行，使 Smoke 等结果可影响同 tick 移动。
        planStage(RVP_IGunnerBehavior.Stage.SUPPORT, context, runtime, session, plan);
        session.execute(EnumSet.of(
                RVP_GunnerBehaviorIntent.Channel.SUPPLY,
                RVP_GunnerBehaviorIntent.Channel.COUNTERMEASURE,
                RVP_GunnerBehaviorIntent.Channel.ECM,
                RVP_GunnerBehaviorIntent.Channel.RADAR_LOCK,
                RVP_GunnerBehaviorIntent.Channel.GUIDANCE_MAINTAIN));

        // PLAN/EXECUTE_MOVEMENT/EXECUTE_COMBAT：独立行为通过优先级竞争唯一移动和开火通道。
        planStage(RVP_IGunnerBehavior.Stage.TACTICS, context, runtime, session, plan);
        session.ensureDriverStopFallback();
        session.execute(EnumSet.of(
                RVP_GunnerBehaviorIntent.Channel.COUNTERMEASURE,
                RVP_GunnerBehaviorIntent.Channel.MOVEMENT,
                RVP_GunnerBehaviorIntent.Channel.FIRE,
                RVP_GunnerBehaviorIntent.Channel.SYNC));

        // KERNEL_CLEANUP：保存候选、胜者、拒因和动作结果，供诊断命令/监控读取。
        runtime.setDebugSnapshot(session.snapshot());
        long behaviorNanos = System.nanoTime() - behaviorStartedNanos;
        if (FMLEnvironment.dist == Dist.CLIENT) {
            // 调用现有客户端诊断监控，保持阶段 A 的观察输出；服务器不会加载客户端专属类型。
            RVP_GunnerDebugMonitor.onTick(gunner, vehicle, context.weaponUnit(), context.target(),
                    context.observations());
        }
        // 调用阶段 E 性能记录器，将单 Gunner 行为耗时与最终共享观察统计并入当前服务端 tick。
        RVP_GunnerPerformanceRecorder.recordGunnerTick(context.observations().statistics(), behaviorNanos);
    }

    /** Gunner 离座、死亡或实体移除时释放固定计划状态。 */
    public void exit(GunnerEntity gunner) {
        RVP_GunnerBehaviorRuntime runtime = gunner.getBehaviorRuntime();
        exitBehaviors(gunner, runtime, runtime.previousPlan());
        cleanup(gunner, runtime.previousVehicle(), runtime.previousWeaponUnit());
        runtime.clear();
    }

    /** 调用指定阶段的全部适用行为；行为只可提交意图。 */
    private void planStage(RVP_IGunnerBehavior.Stage stage, RVP_GunnerBehaviorContext context,
                           RVP_GunnerBehaviorRuntime runtime, RVP_GunnerIntentSink sink,
                           RVP_GunnerBehaviorPlan plan) {
        List<RVP_IGunnerBehavior> ordered = plan.behaviors();
        for (RVP_IGunnerBehavior behavior : plan.applicable(stage, context)) {
            int planOrder = ordered.indexOf(behavior);
            // 使用编译后的实例元数据覆盖行为内部常量，使 JSON 顺序和优先级成为唯一仲裁依据。
            behavior.plan(stage, context, runtime,
                    intent -> sink.submit(intent.withArbitration(behavior.id(), planOrder, behavior.priority())));
        }
    }

    /** 根据硬能力变化调用行为 enter/exit，并更新运行时活动实例集合。 */
    private void synchronizeBehaviors(RVP_GunnerBehaviorContext context, RVP_GunnerBehaviorRuntime runtime,
                                      RVP_GunnerBehaviorPlan plan) {
        Set<String> previous = runtime.activeBehaviorIds();
        Set<String> current = new LinkedHashSet<>();
        for (RVP_IGunnerBehavior behavior : plan.behaviors()) {
            if (behavior.isApplicable(context)) {
                current.add(behavior.id());
                if (!previous.contains(behavior.id())) {
                    behavior.onEnter(context, runtime);
                }
            }
        }
        for (String behaviorId : previous) {
            if (!current.contains(behaviorId)) {
                RVP_IGunnerBehavior behavior = plan.behavior(behaviorId);
                if (behavior != null) {
                    behavior.onExit(context.gunner(), runtime);
                }
            }
        }
        runtime.setActiveBehaviorIds(current);
    }

    /** 退出当前计划中所有活动行为，确保实例状态不会跨换车/Profile 泄漏。 */
    private void exitBehaviors(GunnerEntity gunner, RVP_GunnerBehaviorRuntime runtime,
                               RVP_GunnerBehaviorPlan plan) {
        for (String behaviorId : runtime.activeBehaviorIds()) {
            RVP_IGunnerBehavior behavior = plan.behavior(behaviorId);
            if (behavior != null) {
                behavior.onExit(gunner, runtime);
            }
        }
        runtime.setActiveBehaviorIds(List.of());
    }

    /** 通过动作层清理不再续租的雷达、制导、补给与同步状态。 */
    private void cleanup(GunnerEntity gunner, AbstractVehicle vehicle, WeaponUnit weaponUnit) {
        // 调用业务适配器交还新固定翼会话；旧开关关闭时没有此状态，不改变旧操纵。
        RVP_GunnerFlightAdapter.release(gunner);
        RVP_GunnerActionGateway actions = RVP_GunnerActionGateway.INSTANCE;
        if (vehicle != null) {
            // 调用补给动作适配器，清除离座或换 Profile 后的装填覆盖计时。
            actions.supply().clearDriverAmmoTimers(vehicle);
            // 调用雷达动作适配器，以空目标清除本车锁。
            actions.radar().maintainLocalLock(vehicle, weaponUnit, null);
            // 调用外置雷达动作适配器，撤销不再续租的中继状态。
            actions.radar().clearExternalLock(vehicle, weaponUnit);
        }
        // 调用制导动作适配器，按当前 Gunner 所有者键释放 GPS 与照射会话。
        actions.guidance().clear(gunner);
        gunner.setControlledWeaponIndex(-1);
        gunner.setTrackedTarget(null);
        gunner.clearDriverRideState();
    }

    /** 单 tick 候选收集、分阶段仲裁和调试记录。 */
    private static final class TickSession implements RVP_GunnerIntentSink {
        /** 当前阶段上下文。 */
        private RVP_GunnerBehaviorContext context;
        /** 仲裁器。 */
        private final RVP_GunnerIntentArbiter arbiter;
        /** 动作执行器。 */
        private final RVP_IGunnerIntentExecutor executor;
        /** 尚未执行的候选。 */
        private final List<RVP_GunnerBehaviorIntent> pending = new ArrayList<>();
        /** 本 tick 所有候选描述。 */
        private final List<String> candidates = new ArrayList<>();
        /** 本 tick 各资源胜者。 */
        private final Map<String, String> winners = new LinkedHashMap<>();
        /** 本 tick 仲裁拒绝记录。 */
        private final List<String> rejections = new ArrayList<>();
        /** 本 tick 动作结果。 */
        private final Map<String, String> results = new LinkedHashMap<>();

        private TickSession(RVP_GunnerBehaviorContext context, RVP_GunnerIntentArbiter arbiter,
                            RVP_IGunnerIntentExecutor executor) {
            this.context = context;
            this.arbiter = arbiter;
            this.executor = executor;
        }

        private void setContext(RVP_GunnerBehaviorContext context) {
            this.context = context;
        }

        @Override
        public void submit(RVP_GunnerBehaviorIntent intent) {
            if (intent == null) return;
            pending.add(intent);
            candidates.add(intent.debugName());
        }

        /** 对指定阶段通道仲裁并执行胜者。 */
        private void execute(EnumSet<RVP_GunnerBehaviorIntent.Channel> channels) {
            List<RVP_GunnerBehaviorIntent> phase = pending.stream()
                    .filter(intent -> channels.contains(intent.channel())).toList();
            pending.removeIf(intent -> channels.contains(intent.channel()));
            RVP_GunnerIntentArbiter.Resolution resolution = arbiter.resolve(phase);
            rejections.addAll(resolution.rejections());
            for (RVP_GunnerBehaviorIntent rejected : resolution.rejectedIntents()) {
                rejected.notifyResult(RVP_GunnerActionResult.OCCUPIED);
            }
            List<Map.Entry<String, RVP_GunnerBehaviorIntent>> orderedWinners = new ArrayList<>(
                    resolution.winners().entrySet());
            orderedWinners.sort(java.util.Comparator
                    .comparingInt((Map.Entry<String, RVP_GunnerBehaviorIntent> entry) -> entry.getValue().channel().ordinal())
                    .thenComparingInt(entry -> entry.getValue().planOrder())
                    .thenComparing(entry -> entry.getValue().behaviorId()));
            for (Map.Entry<String, RVP_GunnerBehaviorIntent> entry : orderedWinners) {
                RVP_GunnerBehaviorIntent intent = entry.getValue();
                winners.put(entry.getKey(), intent.debugName());
                // 调用注入的执行器；生产实现再进入阶段 B 动作网关，测试实现只记录调用。
                RVP_GunnerActionResult result = executor.execute(context, intent);
                results.put(entry.getKey(), result.name());
                intent.notifyResult(result);
            }
        }

        /** 司机本 tick 没有任何移动候选时提交显式停车兜底，避免沿用旧控制输入。 */
        private void ensureDriverStopFallback() {
            // 新固定翼由START公共执行器连续操纵，不能再用旧全零停车命令覆盖它。
            if (RVP_GunnerFlightAdapter.enabled(context.gunner(), context.vehicle())) return;
            boolean hasMovement = pending.stream()
                    .anyMatch(intent -> intent.channel() == RVP_GunnerBehaviorIntent.Channel.MOVEMENT);
            if (!hasMovement && context.has(RVP_GunnerBehaviorContext.Capability.DRIVER)) {
                submit(RVP_GunnerBehaviorIntent.of("kernel_stop", "vehicle", Integer.MAX_VALUE, 0,
                        RVP_GunnerBehaviorIntent.Channel.MOVEMENT,
                        RVP_GunnerBehaviorIntent.Kind.MOVEMENT, null,
                        new RVP_GunnerMovementActions.Command(), null, false, "", null));
            }
        }

        private RVP_GunnerBehaviorDebugSnapshot snapshot() {
            return new RVP_GunnerBehaviorDebugSnapshot(context.gameTime(), context.profileId(),
                    List.copyOf(candidates), stableMap(winners), List.copyOf(rejections), stableMap(results),
                    context.observations().statistics().asDebugMap());
        }

        /** 保留固定计划执行顺序，避免调试输出重新依赖 Map 实现顺序。 */
        private static Map<String, String> stableMap(Map<String, String> source) {
            return Collections.unmodifiableMap(new LinkedHashMap<>(source));
        }
    }
}
