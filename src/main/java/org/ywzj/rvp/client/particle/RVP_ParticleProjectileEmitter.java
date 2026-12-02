package org.ywzj.rvp.client.particle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.ywzj.rvp.all.RVP_ParticleIds;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.weapon.data.RVP_ParticleProjectileData;

import java.util.Map;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import java.util.function.BiPredicate;

/** 真实实体和获授权克隆共用客户端视觉刻，生成纯粒子主体和实际历史路径尾迹。 */
@OnlyIn(Dist.CLIENT)
public final class RVP_ParticleProjectileEmitter {

    /** 判定主体是否确实移动的最小距离平方，避免静止位置反复堆积尾迹。 */
    private static final double MIN_MOVEMENT_SQR = 1.0E-12D;
    /** 同一飞行 UUID 共用采样声明；实体只保留弱引用，不让克隆重建或整数 ID 复用串接路径。 */
    private static final Map<UUID, SourceState> TRAIL_STATES = new HashMap<>();
    /** 当前视觉刻所属客户端世界；卸载和换世界时清空。 */
    private static ClientLevel sampleLevel;
    /** 在客户端 START 推进的采样刻，与飞行年龄和发动机时间线无关。 */
    private static long visualTick;

    private RVP_ParticleProjectileEmitter() {}

    public static void tick(RVP_BaseBullet projectile) {
        if (projectile == null) return;
        // 调用共用采样入口，真实实体仍只由原有实体 Tick 发射。
        tick(projectile, projectile.position(), visualTick, true);
    }

    /** 克隆直接消费本帧冻结显示位置和独立视觉刻，不重算外推，不推进实体 Tick。 */
    public static void tick(RVP_BaseBullet projectile, Vec3 displayPosition, long sampleTick) {
        // 克隆调用方已确认本帧来源和授权，直接消费冻结位置。
        tick(projectile, displayPosition, sampleTick, false);
    }

    /** 真实 Tick 保留主体采样，尾迹等待本帧模型来源确认；克隆沿用已授权的即时提交。 */
    private static void tick(RVP_BaseBullet projectile, Vec3 displayPosition, long sampleTick, boolean deferTrail) {
        if (projectile == null || !projectile.level().isClientSide()
                || !projectile.isAlive() || !projectile.isParticleProjectileVisual()) {
            // 模式关闭也必须断链，不能在同一刻恢复配置后连接到关闭前的路径。
            if (projectile != null) stopSource(projectile);
            return;
        }
        if (!(projectile.level() instanceof ClientLevel level)) return;
        Player player = Minecraft.getInstance().player;
        // 调用同一采样入口；提交边界可捕获参数，测试不需要启动完整客户端或替换发射算法。
        sample(projectile, displayPosition, sampleTick,
                player == null ? null : player.position(), Minecraft.getInstance().isPaused(), level.random, new ParticleOutput() {
                    @Override public void body(Vec3 position, float startScale, float targetScale,
                                               RVP_ParticleProjectileData data) {
                        // 调用既有主体工厂，保留尺寸、颜色、生长、寿命和 HITL 提交门。
                        add(RVP_WhitePhosphorusParticle.createBody(level, position, startScale, targetScale,
                                data.getBodyColorRgb(), data.getBodyEndColorRgb(),
                                data.getBodyLifetimeTicks(), data.isFullBright()), position);
                    }

                    @Override public void trail(Vec3 position, float startScale, RVP_ParticleProjectileData data,
                                                RVP_TrailLifetimeGate lifetimeGate) {
                        // 调用既有尾迹工厂，原始点和初段附加点共用全部外观与寿命参数。
                        spawnTrail(level, position, startScale, data, lifetimeGate);
                    }
                }, deferTrail);
    }

    /** 客户端 START 先推进一次，使随后真实实体 Tick 与多帧绘制共用同一个刻；暂停只断链。 */
    public static void beginTick(ClientLevel level, boolean paused) {
        if (sampleLevel != level) {
            // 调用世界清理，不能把同 UUID 或同整数 ID 的旧连接采样带入新世界。
            clear();
            sampleLevel = level;
        }
        if (level == null) return;
        if (paused) {
            TRAIL_STATES.values().forEach(state -> state.interrupted = true);
            return;
        }
        visualTick++;
        // 弱引用的来源释放后回收本地采样；这里不读取或修改授权历史表。
        TRAIL_STATES.entrySet().removeIf(entry -> {
            SourceState state = entry.getValue();
            RVP_BaseBullet source = state.source.get();
            boolean removed = source == null || !source.isAlive() || !entry.getKey().equals(source.getUUID());
            // 断流只释放旧粒子的追踪寿命门，不补点、不清粒子，也不能由缓存恢复授权。
            if (removed || state.trail.tick() < visualTick - 1) state.releaseTrail();
            return removed;
        });
    }

    /** @return 当前客户端视觉采样刻，不是飞行年龄或发动机进度。 */
    public static long visualTick() { return visualTick; }

    /** 只读返回同一来源当前实际使用的寿命门，供远粒子投影跟随真实消散时序；未采样时为 null。 */
    public static RVP_TrailLifetimeGate trailLifetimeGate(RVP_BaseBullet projectile) {
        SourceState state = TRAIL_STATES.get(projectile.getUUID());
        return state != null && state.matches(projectile, projectile.getParticleProjectileData())
                ? state.trail.trailLifetimeGate() : null;
    }

    /** 清除本地来源和时钟；已提交粒子仍交给粒子引擎按原寿命正常消散。 */
    public static void clear() {
        TRAIL_STATES.values().forEach(SourceState::releaseTrail);
        TRAIL_STATES.clear();
        sampleLevel = null;
        visualTick = 0;
    }

    /** 帧前选定来源后断开退出名单的普通克隆；真实实体和虚拟显示不受这个名单支配。 */
    public static void retainRemoteSources(Set<RVP_BaseBullet> sources) {
        for (SourceState state : TRAIL_STATES.values()) {
            RVP_BaseBullet source = state.source.get();
            if (source != null && source.isRemoteVisualClone() && !sources.contains(source)) {
                // 调用不撤销同刻声明的断链入口，重入只能从当前位置开始。
                stopSource(source);
            }
        }
    }

    /** 来源失效只断历史并释放追踪寿命门；保留本刻声明，防止恢复后重复发射。 */
    public static void stopSource(RVP_BaseBullet projectile) {
        SourceState state = TRAIL_STATES.get(projectile.getUUID());
        if (state != null && state.source.get() == projectile) {
            state.interrupted = true;
            state.pendingTrail = null;
            state.trailEligible = false;
            state.releaseTrail();
        }
    }

    /** 生产采样与粒子提交之间的窄边界；只替换最终提交，不在测试中重写采样规则。 */
    interface ParticleOutput {
        /** 提交主体；位置单位格，尺寸为倍率，其余参数读取同一份类型化配置。 */
        void body(Vec3 position, float startScale, float targetScale, RVP_ParticleProjectileData data);
        /** 提交历史尾迹；寿命门为 null 时从出生开始计时。 */
        void trail(Vec3 position, float startScale, RVP_ParticleProjectileData data, RVP_TrailLifetimeGate lifetimeGate);
    }

    /** 统一执行主体、闪动和尾迹采样，提交口只负责创建真实粒子。 */
    static void sample(RVP_BaseBullet projectile, Vec3 displayPosition, long visualTick,
                       Vec3 observerPosition, boolean paused, RandomSource random, ParticleOutput output) {
        // 已授权克隆和独立采样验证共用实际发射逻辑，不在内部另设距离或授权半径。
        sample(projectile, displayPosition, visualTick, observerPosition, paused, random, output, false);
    }

    /** 真实 Tick 可延后尾迹提交，保留本刻主体位置和历史样本，避免读取上一帧接管名单。 */
    static void sample(RVP_BaseBullet projectile, Vec3 displayPosition, long visualTick,
                       Vec3 observerPosition, boolean paused, RandomSource random, ParticleOutput output,
                       boolean deferTrail) {
        // 调用本项目弹体配置读取接口：取得当前武器的纯粒子主体与尾迹参数。
        RVP_ParticleProjectileData data = projectile.getParticleProjectileData();
        SourceState state = TRAIL_STATES.get(projectile.getUUID());
        if (paused || !projectile.isAlive() || !projectile.isParticleProjectileVisual()
                || !isSupported(data)
                || displayPosition == null || !Double.isFinite(displayPosition.lengthSqr())) {
            if (state != null) {
                state.interrupted = true;
                state.pendingTrail = null;
                state.trailEligible = false;
            }
            return;
        }
        boolean sameSource = state != null && state.matches(projectile, data);
        if (state != null && state.trail.tick() == visualTick) {
            // 同 UUID 即使重建对象也只能认领一次；来源变过就不再连接这一刻之前的路径。
            if (!sameSource) {
                state.interrupted = true;
                state.pendingTrail = null;
                state.trailEligible = false;
            }
            return;
        }
        TrailState previous = sameSource ? state.trail : null;
        boolean previousContinuous = previous != null && !state.interrupted && previous.tick() == visualTick - 1;
        boolean connectTrail = previousContinuous && state.trailEligible;
        if (!sameSource) {
            if (state != null) state.releaseTrail();
            state = new SourceState(projectile, data);
        }
        Vec3 projectilePosition = displayPosition;
        double distance = observerPosition == null ? 0.0D : observerPosition.distanceTo(projectilePosition);
        RVP_TrailLifetimeGate trailLifetimeGate = previous != null
                && (previous.trailLifetimeGate() == null || previous.trailLifetimeGate().shouldPauseLifetime())
                ? previous.trailLifetimeGate()
                : createTrailLifetimeGate(projectile, data);
        int flickerInterval = data.getBodyFlickerIntervalTicks();
        boolean keepPreviousSample = previousContinuous
                && visualTick - previous.sample().sampleTick() < flickerInterval;
        FlickerSample sample;
        if (keepPreviousSample) {
            sample = previous.sample();
        } else {
            double startOffsetX = previousContinuous
                    ? previous.bodyPosition().x - previous.projectilePosition().x
                    : 0.0D;
            double startOffsetZ = previousContinuous
                    ? previous.bodyPosition().z - previous.projectilePosition().z
                    : 0.0D;
            sample = createFlickerSample(random, data, visualTick,
                    startOffsetX, startOffsetZ);
        }
        int transitionElapsedTicks = (int) (visualTick - sample.sampleTick() + 1);
        double offsetX = interpolateHorizontalOffset(sample.startOffsetX(), sample.targetOffsetX(),
                transitionElapsedTicks, flickerInterval);
        double offsetZ = interpolateHorizontalOffset(sample.startOffsetZ(), sample.targetOffsetZ(),
                transitionElapsedTicks, flickerInterval);
        Vec3 bodyPosition = projectilePosition.add(offsetX, 0.0D, offsetZ);
        int bodySampleInterval = data.getBodySampleIntervalTicks();
        int effectiveBodySampleInterval = distance > 512.0D
                ? Math.max(bodySampleInterval, 2)
                : bodySampleInterval;
        boolean bodySpawned = !previousContinuous
                || visualTick % effectiveBodySampleInterval == 0;

        if (bodySpawned) {
            // 调用主体提交口：在实际显示位置附近创建沿 X/Z 平滑闪动的本刻火点。
            int bodyLifetimeTicks = data.getBodyLifetimeTicks();
            float bodyStartScale = resolveBodyStartScale(
                    data.getBodyStartScale(), sample.bodyScale(), bodyLifetimeTicks);
            output.body(bodyPosition, bodyStartScale, sample.bodyScale(), data);
        }

        int successfulTrailTicks = previous == null ? 0 : previous.successfulTrailTicks();
        state.trail = new TrailState(projectilePosition, bodyPosition,
                visualTick, sample.bodyScale(), sample,
                trailLifetimeGate, successfulTrailTicks);
        state.interrupted = false;
        // 同帧可能推进多个真实 Tick，沿用上次帧许可；当前帧拒绝仍会在提交前统一断链。
        if (!deferTrail) state.trailEligible = true;
        TRAIL_STATES.put(projectile.getUUID(), state);
        if (deferTrail) {
            // 每个来源只保留本刻采样；跳帧覆盖旧样本，不能积压后补出跨刻长线。
            state.pendingTrail = new PendingTrail(previous, connectTrail, data, random, output);
        } else {
            // 调用同一尾迹提交入口；远程授权及实际视距交接已由模型来源入口决定。
            emitTrail(state, previous, connectTrail, data, random, output);
        }
    }

    /** 帧前模型来源选定后仅提交本刻真实尾迹；没有合法来源时不能借其它弹体的远投影新增。 */
    public static void submitRealTrails(BiPredicate<RVP_BaseBullet, Vec3> allowed, boolean paused) {
        for (var entry : TRAIL_STATES.entrySet()) {
            SourceState state = entry.getValue();
            PendingTrail pending = state.pendingTrail;
            if (pending == null) continue;
            state.pendingTrail = null;
            if (paused) {
                state.interrupted = true;
                state.trailEligible = false;
                continue;
            }
            RVP_BaseBullet source = state.source.get();
            if (source == null || !source.isAlive() || source.isRemoteVisualClone()
                    || !entry.getKey().equals(source.getUUID()) || !state.matches(source, source.getParticleProjectileData())
                    || state.interrupted || state.trail.tick() != visualTick || !source.isParticleProjectileVisual()
                    || !isSupported(pending.data())) {
                state.interrupted = true;
                state.trailEligible = false;
                state.releaseTrail();
                continue;
            }
            if (!allowed.test(source, state.trail.projectilePosition())) {
                // 只断尾迹；主体的远距降频与闪动样本继续沿用真实 Tick，不能被尾迹许可重置。
                state.trailEligible = false;
                state.releaseTrail();
                continue;
            }
            state.trailEligible = true;
            // 调用原始历史尾迹算法；许可确认后才消耗成功 Tick 的初段附加点配额。
            emitTrail(state, pending.previous(), pending.connectTrail(), pending.data(), pending.random(), pending.output());
        }
    }

    /** 采样和延后提交都核对当前类型化粒子配置，重载或暂缺时不提交过期样本。 */
    private static boolean isSupported(RVP_ParticleProjectileData data) {
        return data.isEnabled() && RVP_ParticleIds.WHITE_PHOSPHORUS.equals(ResourceLocation.tryParse(data.getParticleType()));
    }

    /** 主体与尾迹共用的实际历史点提交，距离不再代替调用方的合法模型来源。 */
    private static void emitTrail(SourceState state, TrailState previous, boolean connectTrail,
                                  RVP_ParticleProjectileData data, RandomSource random, ParticleOutput output) {
        TrailState current = state.trail;
        if (!data.isTrailEnabled() || !connectTrail
                || current.projectilePosition().distanceToSqr(previous.projectilePosition()) <= MIN_MOVEMENT_SQR) {
            return;
        }
        // 调用尾迹提交口：把上一视觉刻的实际平滑主体位置沉积为原始历史点。
        output.trail(previous.bodyPosition(), previous.bodyScale(), data, current.trailLifetimeGate());
        float initialSpread = data.getTrailInitialSpread();
        int initialExtraCount = resolveInitialExtraCount(data.getTrailInitialExtraCount(),
                data.getTrailInitialExtraTicks(), initialSpread, current.successfulTrailTicks());
        for (int index = 0; index < initialExtraCount; index++) {
            Vec3 offset = sampleUniformSphereOffset(initialSpread, random::nextDouble);
            // 调用本项目白磷粒子工厂：附加点完整复用原尾迹的外观、寿命、全亮与落地寿命门。
            output.trail(previous.bodyPosition().add(offset), previous.bodyScale(), data, current.trailLifetimeGate());
        }
        state.trail = new TrailState(current.projectilePosition(), current.bodyPosition(),
                current.tick(), current.bodyScale(), current.sample(), current.trailLifetimeGate(),
                nextSuccessfulTrailTicks(current.successfulTrailTicks(), true));
    }

    /** 按当前配置生成一组可跨 Tick 保持的主体尺寸与水平目标点随机样本。 */
    private static FlickerSample createFlickerSample(RandomSource random,
                                                      RVP_ParticleProjectileData data,
                                                      long sampleTick,
                                                      double startOffsetX,
                                                      double startOffsetZ) {
        // 调用本项目纯粒子配置读取接口：按当前幅度生成可由闪动间隔复用的尺寸和目标位置样本。
        float flicker = data.getBodyFlicker();
        float bodyScale = Math.max(data.getBodyScale()
                * (1.0f + (random.nextFloat() * 2.0f - 1.0f) * flicker), 0.0f);
        float horizontalFlicker = data.getBodyHorizontalFlicker();
        double targetOffsetX = horizontalFlicker > 0.0f ? randomSigned(random, horizontalFlicker) : 0.0D;
        double targetOffsetZ = horizontalFlicker > 0.0f ? randomSigned(random, horizontalFlicker) : 0.0D;
        return new FlickerSample(bodyScale, startOffsetX, startOffsetZ,
                targetOffsetX, targetOffsetZ, sampleTick);
    }

    /**
     * 使用平滑步进曲线从上一实际偏移移动到新随机目标，避免目标刷新时直接瞬移。
     *
     * @param startOffset 上一实际单轴偏移，单位格
     * @param targetOffset 本轮随机目标单轴偏移，单位格
     * @param elapsedTicks 本轮已经移动的 Tick 数
     * @param transitionTicks 完成过渡所需 Tick 数
     * @return 当前 Tick 的平滑单轴偏移
     */
    static double interpolateHorizontalOffset(double startOffset, double targetOffset,
                                              int elapsedTicks, int transitionTicks) {
        int safeTransitionTicks = Math.max(transitionTicks, 1);
        double progress = Math.max(0.0D,
                Math.min(elapsedTicks / (double) safeTransitionTicks, 1.0D));
        double smoothProgress = progress * progress * (3.0D - 2.0D * progress);
        return startOffset + (targetOffset - startOffset) * smoothProgress;
    }

    /**
     * 解析主体本次实际出生尺寸；0 关闭生长，大于目标时钳到目标以避免反向缩小。
     *
     * @param configuredStartScale 配置的主体出生尺寸倍率
     * @param targetScale 本次 body_flicker 抽取的目标尺寸倍率
     * @param lifetimeTicks 单个主体寿命，单位 Tick
     * @return 本次主体实际出生尺寸倍率
     */
    static float resolveBodyStartScale(float configuredStartScale, float targetScale,
                                       int lifetimeTicks) {
        if (configuredStartScale <= 0.0f || lifetimeTicks < 2) {
            return targetScale;
        }
        return Math.min(configuredStartScale, targetScale);
    }

    /**
     * 解析当前成功尾迹 Tick 应追加的粒子数；计数用尽或任一启用条件关闭时保持旧行为。
     *
     * @param configuredExtraCount 每个初段成功尾迹 Tick 的附加粒子数
     * @param configuredExtraTicks 初段增密持续的成功尾迹 Tick 数
     * @param configuredSpread 附加点的球体积散布半径，单位格
     * @param successfulTrailTicks 当前实体此前已经成功沉积尾迹的 Tick 数
     * @return 当前 Tick 应追加的尾迹粒子数
     */
    static int resolveInitialExtraCount(int configuredExtraCount, int configuredExtraTicks,
                                        double configuredSpread, int successfulTrailTicks) {
        if (configuredExtraCount <= 0 || configuredExtraTicks <= 0
                || !(configuredSpread > 0.0D) || !Double.isFinite(configuredSpread)
                || successfulTrailTicks < 0 || successfulTrailTicks >= configuredExtraTicks) {
            return 0;
        }
        return configuredExtraCount;
    }

    /**
     * 仅在确实沉积原始尾迹时推进初段计数，静止、断续追踪和超距 Tick 均不消耗配额。
     *
     * @param successfulTrailTicks 当前累计成功尾迹 Tick 数
     * @param trailDeposited 当前 Tick 是否成功沉积原始尾迹
     * @return 更新后的成功尾迹 Tick 数，最多保留到配置上限 100
     */
    static int nextSuccessfulTrailTicks(int successfulTrailTicks, boolean trailDeposited) {
        int normalizedTicks = Math.max(successfulTrailTicks, 0);
        return trailDeposited ? Math.min(normalizedTicks + 1, 100) : normalizedTicks;
    }

    /**
     * 在球体积内均匀采样附加尾迹偏移；半径为 0 时直接返回零向量且不消耗随机数。
     *
     * @param spread 球体散布半径，单位格
     * @param random 随机数来源，每次应返回 [0, 1) 的均匀样本
     * @return 相对原尾迹点的三维偏移
     */
    static Vec3 sampleUniformSphereOffset(double spread, DoubleSupplier random) {
        if (!(spread > 0.0D) || !Double.isFinite(spread)) {
            return Vec3.ZERO;
        }
        double vertical = random.getAsDouble() * 2.0D - 1.0D;
        double azimuth = random.getAsDouble() * Math.PI * 2.0D;
        double radius = spread * Math.cbrt(random.getAsDouble());
        double horizontal = Math.sqrt(Math.max(0.0D, 1.0D - vertical * vertical));
        return new Vec3(radius * horizontal * Math.cos(azimuth),
                radius * vertical,
                radius * horizontal * Math.sin(azimuth));
    }

    /** 按同一份数据配置创建尾迹，保证原始点与初段附加点完全复用视觉参数。 */
    private static void spawnTrail(ClientLevel level, Vec3 position, float startScale,
                                   RVP_ParticleProjectileData data,
                                   RVP_TrailLifetimeGate trailLifetimeGate) {
        // 调用本项目白磷粒子工厂：统一创建原始或附加尾迹粒子，避免两条视觉参数链分叉。
        add(RVP_WhitePhosphorusParticle.createTrail(level, position,
                startScale, data.getTrailEndScale(),
                data.getTrailStartAlpha(), data.getTrailEndAlpha(),
                data.getTrailStartColorRgb(), data.getTrailEndColorRgb(),
                data.getTrailHotPhaseTicks(), data.getTrailHotColorRgb(),
                data.getTrailLifetimeTicks(), data.isFullBright(), trailLifetimeGate), position);
    }

    /** 按配置为同一弹体创建共享的落地寿命门；默认关闭时返回 null 并保持原即时计时。 */
    private static RVP_TrailLifetimeGate createTrailLifetimeGate(
            RVP_BaseBullet projectile, RVP_ParticleProjectileData data) {
        // 调用本项目纯粒子配置读取接口：仅为启用落地后计时的尾迹分配共享寿命门。
        return data.isTrailEnabled() && data.isTrailLifetimeStartOnLanding()
                ? new RVP_TrailLifetimeGate(projectile)
                : null;
    }

    /** 在指定幅度内生成单轴均匀随机偏移，供主体 X/Z 闪动共用。 */
    private static double randomSigned(RandomSource random, float amplitude) {
        return (random.nextDouble() * 2.0D - 1.0D) * amplitude;
    }

    private static void add(Particle particle, Vec3 position) {
        if (particle == null) {
            return;
        }
        // HITL 视角屏蔽：白磷纯粒子弹体不走 ClientLevel.addParticle（particleEngine 直加），
        // ClientLevelHitlTrailParticleMixin 拦不到——这里按生成位置单独过抑制球判定，
        // 保证发射者本人在导弹视角内看不到自己的主体/尾迹粒子（其他玩家不受影响）
        if (org.ywzj.rvp.client.state.RVP_ClientHitlState.shouldSuppressParticleNearActiveMissile(
                position.x, position.y, position.z)) {
            return;
        }
        // 调用原版客户端粒子引擎：粒子仅在本地生成，不产生服务端广播包。
        Minecraft.getInstance().particleEngine.add(particle);
    }

    /**
     * 上一客户端 Tick 的主体与尾迹采样状态。
     *
     * @param projectilePosition 调用方实际显示位置，仅用于判断主体是否真实移动
     * @param bodyPosition 已叠加水平闪动的主体位置，供下一 Tick 沉积尾迹
     * @param tick 独立视觉采样刻，用于拒绝追踪中断后的跨 Tick 连接
     * @param bodyScale 主体本次随机目标尺寸，供对应尾迹继承
     * @param sample 当前保持中的尺寸与水平目标点随机样本
     * @param trailLifetimeGate 对应尾迹共享的落地寿命门；null 表示出生后立即计时
     * @param successfulTrailTicks 已成功沉积原始尾迹的 Tick 数，只由合法来源的连续移动尾迹推进
     */
    private record TrailState(Vec3 projectilePosition, Vec3 bodyPosition,
                              long tick, float bodyScale,
                              FlickerSample sample, RVP_TrailLifetimeGate trailLifetimeGate,
                              int successfulTrailTicks) {}

    /**
     * 本刻真实来源的待确认尾迹；不保存粒子或补点队列。
     * @param previous 上一刻的实际主体采样
     * @param connectTrail 上一刻是否连续且已获模型来源许可
     * @param data 本刻类型化配置
     * @param random 原客户端随机源
     * @param output 真实粒子工厂或测试提交捕获口
     */
    private record PendingTrail(TrailState previous, boolean connectTrail, RVP_ParticleProjectileData data,
                                RandomSource random, ParticleOutput output) { }

    /**
     * 主体尺寸与水平闪动目标点随机样本。
     *
     * @param bodyScale 主体本次随机目标尺寸
     * @param startOffsetX 本轮开始时相对实际显示位置的 X 偏移，单位格
     * @param startOffsetZ 本轮开始时相对实际显示位置的 Z 偏移，单位格
     * @param targetOffsetX 本轮随机目标点相对实际显示位置的 X 偏移，单位格
     * @param targetOffsetZ 本轮随机目标点相对实际显示位置的 Z 偏移，单位格
     * @param sampleTick 本组随机值开始生效的视觉刻
     */
    private record FlickerSample(float bodyScale,
                                 double startOffsetX, double startOffsetZ,
                                 double targetOffsetX, double targetOffsetZ,
                                 long sampleTick) {}

    /** 同一飞行当前认领的对象和配置；来源切换只断历史，不绕过同刻去重。 */
    private static final class SourceState {
        /** 来源实体弱引用，避免本地粒子采样延长实体的生命周期。 */
        private final WeakReference<RVP_BaseBullet> source;
        /** 采样时的整数 ID，防止同对象重新绑定编号后复用旧路径。 */
        private final int entityId;
        /** 采样时的武器身份，身份变化后不连接旧配置的路径。 */
        private final ResourceLocation weaponId;
        /** 本轮类型化配置对象，配置重载后重新播种闪动与寿命门。 */
        private final RVP_ParticleProjectileData data;
        /** 上一轮实际主体及尾迹采样。 */
        private TrailState trail;
        /** 最近帧是否允许连续尾迹，仅供历史连接；待提交仍重新核对当前帧许可。 */
        private boolean trailEligible;
        /** 真实 Tick 本刻的待确认采样；后续 Tick 覆盖它，禁止积累历史提交。 */
        private PendingTrail pendingTrail;
        /** 暂停、无效输入或同刻来源切换后必须重新播种。 */
        private boolean interrupted;

        private SourceState(RVP_BaseBullet projectile, RVP_ParticleProjectileData data) {
            source = new WeakReference<>(projectile);
            entityId = projectile.getId();
            weaponId = projectile.getWeaponId();
            this.data = data;
        }

        /** 核对实际对象、编号和武器配置，不把相同 ID 当作连续飞行。 */
        private boolean matches(RVP_BaseBullet projectile, RVP_ParticleProjectileData config) {
            return source.get() == projectile && entityId == projectile.getId()
                    && Objects.equals(weaponId, projectile.getWeaponId()) && data == config;
        }

        /** 释放已排出尾迹的寿命门，粒子仍由原引擎继续 Tick 和消散。 */
        private void releaseTrail() {
            if (trail != null && trail.trailLifetimeGate() != null) trail.trailLifetimeGate().release();
        }
    }
}
