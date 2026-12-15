package org.ywzj.rvp.uav;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.flight.RVP_FlightRequest;
import org.ywzj.rvp.flight.RVP_FlightTickService;
import org.ywzj.rvp.flight.RVP_FlightTuning;
import org.ywzj.rvp.flight.RVP_FlightTypes;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.network.RVP_TacticalRevealSyncService;
import org.ywzj.rvp.network.S2CLoiterStateSync.LoiterCircle;
import org.ywzj.rvp.config.RVP_LoiterConfig;
import org.ywzj.rvp.config.RVP_LoiterConfigCache;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CLoiterStateSync;
import org.ywzj.rvp.uav.RVP_UavLoiterManager.LoiterPhase;
import org.ywzj.rvp.uav.RVP_UavLoiterManager.LoiterState;
import org.ywzj.rvp.uav.RVP_UavLoiterManager.MutableState;
import org.ywzj.rvp.uav.RVP_UavLoiterGuidance.GuidanceOutput;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 无人机盘旋服务端 tick 处理器。遍历 active UAV，计算制导并写入 ControlUnit。
 * <p>非 Mixin，通过 Forge 事件总线挂载。</p>
 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_UavLoiterTickService {

    private RVP_UavLoiterTickService() {}

    /** 目标高度的地形余量（格），与 {@link RVP_LoiterConfig#TERRAIN_CLEARANCE} 同源。 */
    private static final double TERRAIN_CLEARANCE = RVP_LoiterConfig.TERRAIN_CLEARANCE;
    /** 客户端同步间隔（tick）。 */
    private static final int SYNC_INTERVAL_TICKS = 10;
    /** 阶段超时（tick）。 */
    private static final int CLIMB_TIMEOUT_TICKS = 200;
    private static final int TRANSIT_TIMEOUT_TICKS = 1200;
    private static final int APPROACH_TIMEOUT_TICKS = 400;

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }
        MinecraftServer server = event.getServer();
        int tickCount = server.getTickCount();

        // 遍历所有盘旋状态
        for (Map.Entry<UUID, MutableState> entry : RVP_UavLoiterManager.getAllInternal().entrySet()) {
            UUID uavUuid = entry.getKey();
            MutableState state = entry.getValue();
            if (!state.active || state.signalPaused) {
                continue;
            }
            // 查找 UAV 实体：EntityLeaveLevelEvent 会仅清理 runtime；盘旋计划保存在实体 persistentData。
            AbstractVehicle uav = resolveVehicle(server, uavUuid);
            if (uav == null || !uav.isAlive() || uav.isRemoved()) {
                continue;
            }
            if (uav.isDestroyed() || !RVP_UavLoiterManager.supportsLoiter(uav)) {
                stopLoiterAndResetControls(uav);
                RVP_UavLoiterManager.persist(uav);
                continue;
            }
            // 调用 UAV 干扰状态：干扰期间暂停盘旋制导并清输入，计划保留到干扰结束后继续。
            if (org.ywzj.rvp.ecm.RVP_UavJamManager.isJammed(uav)) {
                uav.controlUnit.reset();
                continue;
            }
            if (RVP_UavFlightOptions.USE_SHARED_FIXED_WING_FLIGHT && uav instanceof FixedWingVehicle) {
                // 新固定翼由公共START入口先准备再执行，原路径只保留已有客户端同步。
                continue;
            }
            // 盘旋激活时制导优先；玩家运动输入由 ControlUnitMixin 屏蔽，
            // 玩家仍可操作武器（functional 输入）和按 F 键退出盘旋
            // 获取配置
            RVP_LoiterConfig config = resolveConfig(uav);
            // 更新圆心（跟随母车模式）
            updateCenterIfFollowing(server, state);
            // 计算目标高度（圆心偏移与地形余量取最大）
            double targetAltitude = resolveTargetAltitude(uav, state, config);
            // 制导计算
            boolean isRotaryWing = uav instanceof RotaryWingVehicle;
            GuidanceOutput out = computeGuidance(uav, state, targetAltitude, isRotaryWing, tickCount, config);
            // 写入 ControlUnit
            applyControlUnit(uav, out);
            // 阶段切换
            updatePhase(state, out, tickCount);
            RVP_UavLoiterManager.persist(uav);
            // UAV 自身当前与速度前探区块由 RVP 远距载具租约服务统一提交，避免盘旋服务重复加票。
        }
        // 定期同步盘旋状态到客户端
        if (server.getTickCount() % SYNC_INTERVAL_TICKS == 0) {
            syncLoiterStateToClients(server);
        }
    }

    /**
     * 关闭盘旋并清空 ControlUnit（2026-10-06 修复油门/航向锁存直飞）：
     * 旧版只置 active=false，最后一次制导输出（满油门/航向）被锁存，UAV 按旧指令永久直飞。
     * 所有盘旋关闭点（F 键/信号范围回收/实体移除）一律走本方法。
     */
    public static void stopLoiterAndResetControls(AbstractVehicle uav) {
        if (uav == null) {
            return;
        }
        RVP_UavLoiterManager.disable(uav.getUUID());
        if (RVP_UavFlightOptions.USE_SHARED_FIXED_WING_FLIGHT && uav instanceof FixedWingVehicle fixedWing) {
            // 调用公共代次检查释放本UAV会话，保留武器功能键，不清其他业务持有者。
            RVP_FlightTickService.release(fixedWing, fixedWing.getUUID());
        } else {
            uav.controlUnit.reset();
        }
        RVP_UavLoiterManager.persist(uav);
    }

    /** 公共调度的业务准备回调：坏参数只影响对应飞机，其他计划继续准备。 */
    public static void prepareSharedFlight(MinecraftServer server) {
        if (!RVP_UavFlightOptions.USE_SHARED_FIXED_WING_FLIGHT) return;
        for (Map.Entry<UUID, MutableState> entry : RVP_UavLoiterManager.getAllInternal().entrySet()) {
            MutableState state = entry.getValue();
            try {
                // 调用本业务单机请求构造，实际输入仍只由公共执行器写入。
                prepareSharedVehicle(server, entry.getKey(), state);
                state.sharedFlightFailure = "";
            } catch (IllegalArgumentException | IllegalStateException exception) {
                if (state.sharedFlightSession != null) state.sharedFlightSession.close();
                state.sharedFlightSession = null;
                String failure = exception.getClass().getSimpleName() + ":" + exception.getMessage();
                if (!failure.equals(state.sharedFlightFailure))
                    com.mojang.logging.LogUtils.getLogger().warn("[RVP Flight] UAV计划{}无效: {}", entry.getKey(), failure);
                state.sharedFlightFailure = failure;
            }
        }
    }

    /** UAV业务转换一个活动计划；不包含飞行控制算法或运动字段写入。 */
    private static void prepareSharedVehicle(MinecraftServer server, UUID uuid, MutableState state) {
        AbstractVehicle resolved = resolveVehicle(server, uuid);
        if (!(resolved instanceof FixedWingVehicle vehicle)) {
            if (state.sharedFlightSession != null) state.sharedFlightSession.close();
            state.sharedFlightSession = null;
            return;
        }
        // 调用 UAV 干扰状态：受干扰的部署式子车释放公共飞行会话，干扰结束后再按计划重建。
        if (org.ywzj.rvp.ecm.RVP_UavJamManager.isJammed(vehicle)) {
            if (state.sharedFlightSession != null) {
                state.sharedFlightSession.close();
                state.sharedFlightSession = null;
            }
            vehicle.controlUnit.reset();
            return;
        }
        // Gunner司机拥有自己的驾驶业务；停用自动计划但保留几何信息，避免两个旧/新写入者争抢。
        if (vehicle.getDriver() instanceof GunnerEntity) {
            RVP_UavLoiterManager.disable(vehicle.getUUID());
        }
        if (!state.active || state.signalPaused || !vehicle.isAlive() || vehicle.isRemoved() || vehicle.isDestroyed()) {
            if (state.sharedFlightSession != null) state.sharedFlightSession.close();
            state.sharedFlightSession = null;
            RVP_UavLoiterManager.persist(vehicle);
            return;
        }
        updateCenterIfFollowing(server, state);
        RVP_LoiterConfig config = resolveConfig(vehicle);
        if (state.sharedFlightConfig != null && !state.sharedFlightConfig.equals(config)) {
            if (state.sharedFlightSession != null) state.sharedFlightSession.close();
            state.sharedFlightSession = null;
            state.sharedFlightRevision++;
        }
        state.sharedFlightConfig = config;
        if (state.sharedFlightSession == null || !state.sharedFlightSession.valid()) {
            // 资格直接复用本业务的活动/信号/实例状态，不把业务类传进公共计算器。
            state.sharedFlightSession = RVP_FlightTickService.acquire(vehicle, vehicle.getUUID(),
                    current -> RVP_UavLoiterManager.getAllInternal().get(current.getUUID()) == state
                            && state.active && !state.signalPaused
                            && !(current.getDriver() instanceof GunnerEntity));
            if (state.sharedFlightSession == null) return;
        }
        var feedback = state.sharedFlightSession.feedback();
        if (feedback != null) {
            state.effectiveRadius = feedback.effectiveRadius() > 0 ? feedback.effectiveRadius() : state.radius;
            LoiterPhase nextPhase = feedback.status() == RVP_FlightTypes.Status.RECOVERING ? LoiterPhase.RECOVERY
                    : feedback.status() == RVP_FlightTypes.Status.CAPTURED ? LoiterPhase.LOITER
                    : feedback.altitudeError() > 15 ? LoiterPhase.CLIMB : LoiterPhase.APPROACH;
            if (nextPhase != state.phase) {
                state.phase = nextPhase; state.phaseTickCounter = 0; state.phaseTimeout = resolvePhaseTimeout(nextPhase);
            } else state.phaseTickCounter = (state.phaseTickCounter + 1) % Math.max(1, state.phaseTimeout);
        }
        Vec3 center = new Vec3(state.centerX, state.centerY, state.centerZ);
        boolean takeoff = vehicle.level().getBlockState(vehicle.blockPosition().below()).isSolid();
        if (takeoff && !state.sharedTakeoff) state.sharedTakeoffHeading = vehicle.getYRot();
        if (state.sharedLastCenter == null || state.sharedLastCenter.distanceToSqr(center) > 2500
                || state.sharedLastRadius != state.radius || state.sharedTakeoff != takeoff) state.sharedFlightRevision++;
        state.sharedLastCenter = center; state.sharedLastRadius = state.radius; state.sharedTakeoff = takeoff;
        RVP_FlightRequest.Goal goal = takeoff
                ? new RVP_FlightRequest.Takeoff(state.sharedTakeoffHeading)
                : new RVP_FlightRequest.Orbit(
                        new RVP_FlightTypes.Vector(center.x, center.y, center.z),
                        Math.max(1, state.radius), RVP_LoiterConfig.LOITER_DIRECTION);
        var request = new RVP_FlightRequest(vehicle.getUUID() + ":loiter", state.sharedFlightRevision,
                goal, RVP_FlightRequest.Altitude.worldY(state.centerY + config.loiterAltitudeOffset()),
                RVP_FlightRequest.Speed.safeCruise(1.25),
                RVP_FlightRequest.Limits.cruiseDefaults().withMaxBankDeg(RVP_LoiterConfig.LOITER_BANK)
                        .withAltitudeLimits(RVP_LoiterConfig.TERRAIN_CLEARANCE, 4096));
        // 同一公共入口按业务参数调用，不复刻本体输入补偿与三轴控制。
        state.sharedFlightSession.submit(request, RVP_FlightTuning.smoothCruise(), 3);
        RVP_UavLoiterManager.persist(vehicle);
    }

    /** 局外仍共享普通世界的计划。局内只向实际控制席同步同阵营的盘旋圆。 */
    private static void syncLoiterStateToClients(MinecraftServer server) {
        List<LoiterCircle> publicCircles = new java.util.ArrayList<>();
        Map<AbstractVehicle, LoiterCircle> matchCircles = new java.util.IdentityHashMap<>();
        for (Map.Entry<UUID, MutableState> entry : RVP_UavLoiterManager.getAllInternal().entrySet()) {
            MutableState state = entry.getValue();
            if (!state.active) {
                continue;
            }
            // 查找 UAV 所在维度
            AbstractVehicle uav = resolveVehicle(server, entry.getKey());
            if (uav == null || !(uav.level() instanceof ServerLevel level)) {
                continue;
            }
            ResourceLocation dim = level.dimension().location();
            LoiterCircle circle = new LoiterCircle(dim, state.centerX, state.centerZ, state.effectiveRadius, state.active, uav.getId());
            // 同一服务器中主城及其他房间也不能拿到本局的坐标。
            if (RVP_IffApi.findMatch(level) == null) publicCircles.add(circle);
            else matchCircles.put(uav, circle);
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            S2CLoiterStateSync msg = new S2CLoiterStateSync();
            msg.dimension = player.serverLevel().dimension().location();
            // 读取与战术快照同源的对局及授权版本，空包也用于撤销之前的显示。
            msg.scope = RVP_TacticalRevealSyncService.scope(player);
            if (!msg.scope.managed()) {
                msg.circles = publicCircles;
            } else if (!matchCircles.isEmpty() && player.getVehicle() instanceof AbstractVehicle seat) {
                // 只检查本车和与本车有明确关联的子车。
                var target = matchCircles.containsKey(seat) ? seat : RVP_DeployableUavService.getLinkedChild(seat).orElse(null);
                if (target != null && matchCircles.containsKey(target) && canReadMatchCircle(player, target)) {
                    msg.circles = List.of(matchCircles.get(target));
                }
            }
            RVP_Network.CHANNEL.send(
                    net.minecraftforge.network.PacketDistributor.PLAYER.with(() -> player), msg);
        }
    }

    /** 检查当前部署的观察者是否仍有权读取本车或已关联子车的盘旋计划。 */
    public static boolean canReadMatchCircle(ServerPlayer player, AbstractVehicle target) {
        if (target.level() != player.level() || !(player.getVehicle() instanceof AbstractVehicle seat)) return false;
        // 必须在当前局具备接收资格，异方同车不能借座位取得地图坐标。
        var viewer = RVP_IffApi.identityOf(player);
        if (viewer == null || !viewer.canShareMarks() || !RVP_IffApi.relation(player, seat).friendly()) return false;
        // 独立受控的子车可能已换边，不能仅凭原有的母车关联取得权限。
        if (target != seat && (RVP_DeployableUavService.getLinkedChild(seat).orElse(null) != target
                || !RVP_IffApi.relation(player, target).friendly())) return false;
        return RVP_DeployableUavService.isLoiterControlOperator(player, seat, target);
    }

    /** 计算制导输出。 */
    private static GuidanceOutput computeGuidance(AbstractVehicle uav, MutableState state,
                                                   double targetAltitude, boolean isRotaryWing,
                                                   int tickCount, RVP_LoiterConfig config) {
        double uavX = uav.getX();
        double uavY = uav.getY();
        double uavZ = uav.getZ();
        float uavYaw = uav.getYRot();
        // 垂直速度（m/s）与空速（m/s、blocks/tick 水平分量）
        double climbRateMps = uav.getDeltaMovement().y * 20.0;
        double hSpeedMps = Math.sqrt(uav.getDeltaMovement().horizontalDistanceSqr()) * 20.0;
        double hSpeedBlocks = hSpeedMps / 20.0;
        double airSpeedBlocks = uav.getDeltaMovement().length();

        double radius = state.radius;
        double solutionBank = 0;
        double solutionSpeed = 0;
        if (!isRotaryWing) {
            // 固定翼：解出满足升力约束的（实际半径， 坡度， 速度）——配置半径权威，
            // 升力不足（v_min² > gR·sinφ_cap）时才按坡度上限反算最小半径兜底
            double vMinMps = resolveFixedWingMinSpeedMps(uav);
            RVP_UavLoiterGuidance.FixedWingLoiterSolution solution =
                    RVP_UavLoiterGuidance.resolveFixedWingLoiterSolution(state.radius, vMinMps, hSpeedBlocks);
            radius = solution.actualRadius();
            solutionBank = solution.targetBankDeg();
            solutionSpeed = solution.targetSpeedMps();
            state.effectiveRadius = radius;
            // requested radius 不被实际可行半径覆盖，避免高度/失速变化造成半径只增不减。
        }

        return switch (state.phase) {
            case CLIMB -> RVP_UavLoiterGuidance.computeClimb(
                    uavX, uavY, uavZ, uavYaw,
                    state.centerX, state.centerY, state.centerZ,
                    targetAltitude, climbRateMps, hSpeedMps, solutionSpeed, isRotaryWing, tickCount,
                    uav.getZRot());
            case TRANSIT -> RVP_UavLoiterGuidance.computeTransit(
                    uavX, uavY, uavZ, uavYaw,
                    state.centerX, state.centerY, state.centerZ,
                    radius, targetAltitude, climbRateMps, hSpeedMps, solutionSpeed, isRotaryWing, tickCount,
                    uav.getZRot());
            case APPROACH -> RVP_UavLoiterGuidance.computeApproach(
                    uavX, uavY, uavZ, uavYaw,
                    state.centerX, state.centerY, state.centerZ,
                    radius, targetAltitude, climbRateMps,
                    RVP_LoiterConfig.LOITER_DIRECTION, isRotaryWing, tickCount, uav.getZRot(),
                    hSpeedMps, solutionSpeed);
            case LOITER -> RVP_UavLoiterGuidance.computeLoiter(
                    uavX, uavY, uavZ, uavYaw,
                    state.centerX, state.centerY, state.centerZ,
                    radius, targetAltitude, climbRateMps, isRotaryWing, tickCount,
                    uav.getZRot(), hSpeedMps, solutionBank, solutionSpeed,
                    resolveAxisRatePerInput(uav, airSpeedBlocks, true),
                    resolveAxisRatePerInput(uav, airSpeedBlocks, false));
            case RECOVERY -> RVP_UavLoiterGuidance.computeRecovery(
                    uavX, uavY, uavZ, uavYaw, state.centerX, state.centerY, state.centerZ,
                    radius, targetAltitude, climbRateMps, RVP_LoiterConfig.LOITER_DIRECTION,
                    tickCount, uav.getZRot(), hSpeedMps, solutionBank, solutionSpeed);
        };
    }

    /**
     * 固定翼最小平飞速度（m/s）：升力（=阻力×升阻比，随速度²缩放）恰好等于重力的速度，
     * v_min = sqrt(G·m/(k_min·liftToDrag))。气动字段/质量不可得时返回 0（解算器走几何回退）。
     */
    private static double resolveFixedWingMinSpeedMps(AbstractVehicle uav) {
        if (!(uav instanceof FixedWingVehicle fw)
                || fw.liftToDragK <= 0 || fw.airDragKMin <= 0
                || uav.physicsEngine == null || uav.physicsEngine.physicsInfo == null
                || uav.physicsEngine.physicsInfo.mass <= 0) {
            return 0;
        }
        double scaleAir = uav.getY() < 64.0 ? 1.0
                : Math.sqrt(Math.max(0.0, fw.ceiling - uav.getY()) / Math.max(1.0, fw.ceiling - 64.0));
        scaleAir = Math.max(0.001, scaleAir);
        // FixedWingVehicle.tickMove：f=v²·400·k，升力系数为 L/D·scaleAir 加迎角修正；
        // angleOfAttack 取温和正迎角，另留 12% 速度余量覆盖操纵阻力与数值耦合。
        double aoaDeg = Math.max(0.0, Math.min(5.0, fw.angleOfAttackMax));
        return RVP_UavLoiterGuidance.estimateFixedWingMinSpeedMps(
                uav.physicsEngine.physicsInfo.mass, fw.airDragKMin, fw.airDragKMax,
                fw.liftToDragK, scaleAir, aoaDeg, fw.angleOfAttackMax);
    }

    /** 本体 tickMove 每单位持续输入实际能提供的单 tick 旋转角。 */
    private static double resolveAxisRatePerInput(AbstractVehicle uav, double speedBlocksPerTick,
                                                  boolean pitchAxis) {
        if (!(uav instanceof FixedWingVehicle fw)) {
            return 0.0;
        }
        double scaleAir = uav.getY() < 64.0 ? 1.0
                : Math.sqrt(Math.max(0.0, fw.ceiling - uav.getY()) / Math.max(1.0, fw.ceiling - 64.0));
        scaleAir = Math.max(0.001, scaleAir);
        double rate = pitchAxis ? fw.xTurnRate : fw.yTurnRate;
        return Math.min(rate, scaleAir * speedBlocksPerTick * fw.turnRateBySpeed * rate);
    }

    /** 写入 ControlUnit。 */
    private static void applyControlUnit(AbstractVehicle uav, GuidanceOutput out) {
        boolean functionalUp = uav.controlUnit.functionalUp;
        boolean functionalDown = uav.controlUnit.functionalDown;
        boolean functionalLeft = uav.controlUnit.functionalLeft;
        boolean functionalRight = uav.controlUnit.functionalRight;
        uav.controlUnit.reset();
        uav.controlUnit.functionalUp = functionalUp;
        uav.controlUnit.functionalDown = functionalDown;
        uav.controlUnit.functionalLeft = functionalLeft;
        uav.controlUnit.functionalRight = functionalRight;
        uav.controlUnit.forward = out.forward();
        uav.controlUnit.backward = out.backward();
        uav.controlUnit.up = out.up();
        uav.controlUnit.down = out.down();
        uav.controlUnit.left = out.left();
        uav.controlUnit.right = out.right();
        if (out.useAnalogYaw()) {
            // 旋翼机：设置目标偏航角，物理引擎自动平滑追踪（yawAimControl 无 driver 检查，无人可用）
            uav.controlUnit.yRot = out.targetYRot();
            uav.controlUnit.yRotKeep = false;
        } else if (uav instanceof FixedWingVehicle fixedWing) {
            // 每个轴都持续指定正向键并在 setter 预减 inputStep；tickMove 消费后得到目标杆量。
            // up/leftYaw/left 非空挡输入阻断本体自动俯仰/偏航/滚转控制；零yaw仍保留气动尾舵回正。
            float xStep = fixedWing.xRotInputStep;
            float yStep = fixedWing.yRotInputStep;
            float zStep = fixedWing.zRotInputStep;
            float pitchTarget = out.pitchInput();
            float rollTarget = out.rollInput();
            uav.controlUnit.up = true;
            uav.controlUnit.leftYaw = true;
            uav.controlUnit.left = true;
            fixedWing.setPitchInput(RVP_UavLoiterGuidance.compensateInput(pitchTarget, -xStep).setterValue());
            fixedWing.setYawInput(RVP_UavLoiterGuidance.compensateInput(out.yawInput(), yStep).setterValue());
            fixedWing.setRollInput(RVP_UavLoiterGuidance.compensateInput(rollTarget, -zStep).setterValue());
            uav.controlUnit.yRot = out.targetYRot();
            uav.controlUnit.yRotKeep = false;
        } else {
            uav.controlUnit.leftYaw = out.leftYaw();
            uav.controlUnit.rightYaw = out.rightYaw();
            uav.controlUnit.yRot = out.targetYRot();
            uav.controlUnit.yRotKeep = false;
        }
    }

    /** 只按传感器判据切换阶段；阶段计时器不跳过捕获或恢复条件。 */
    private static void updatePhase(MutableState state, GuidanceOutput out, int tickCount) {
        LoiterPhase current = state.phase;
        LoiterPhase next = out.nextPhase();
        if (next != current) {
            state.phase = next;
            state.phaseTickCounter = 0;
            state.phaseTimeout = resolvePhaseTimeout(next);
        } else {
            state.phaseTickCounter++;
            // 超时仅重新评估当前阶段；不可跳过捕获条件盲进盘旋。
            if (state.phaseTickCounter > state.phaseTimeout) {
                state.phaseTickCounter = 0;
            }
        }
    }

    /** 更新圆心（跟随母车模式）。 */
    private static void updateCenterIfFollowing(MinecraftServer server, MutableState state) {
        if (state.followParentUuid == null) {
            return;
        }
        AbstractVehicle parent = resolveVehicle(server, state.followParentUuid);
        if (parent != null && parent.isAlive() && !parent.isRemoved()) {
            state.centerX = parent.getX();
            state.centerY = parent.getY();
            state.centerZ = parent.getZ();
        }
        // 母车不存在时保持最后已知位置
    }

    /** 计算目标高度（圆心+偏移 与 地表+余量 取最大；min_safe_altitude 已随参数精简删除）。 */
    private static double resolveTargetAltitude(AbstractVehicle uav, MutableState state, RVP_LoiterConfig config) {
        double altFromCenter = state.centerY + config.loiterAltitudeOffset();
        // 地形高度（当前正下方）
        double terrainY = sampleTerrainAt(uav.level(), uav.getX(), uav.getZ());
        double speed = Math.sqrt(uav.getDeltaMovement().horizontalDistanceSqr());
        double lookAhead = Math.min(80.0, Math.max(24.0, speed * 20.0 * 2.0));
        Vec3 forward = uav.getLookAngle().scale(lookAhead);
        double aheadX = uav.getX() + forward.x;
        double aheadZ = uav.getZ() + forward.z;
        double aheadTerrain = uav.level().hasChunkAt(
                net.minecraft.core.BlockPos.containing(aheadX, uav.getY(), aheadZ))
                ? sampleTerrainAt(uav.level(), aheadX, aheadZ) : terrainY;
        return Math.max(altFromCenter, Math.max(terrainY, aheadTerrain) + TERRAIN_CLEARANCE);
    }

    /** 采样正下方地形高度。 */
    private static double sampleTerrainAt(Level level, double x, double z) {
        return level.getHeight(Heightmap.Types.WORLD_SURFACE,
                net.minecraft.util.Mth.floor(x), net.minecraft.util.Mth.floor(z));
    }

    /** 阶段最长计数仅用于周期性计数回绕，不改变制导阶段或捕获条件。 */
    private static int resolvePhaseTimeout(LoiterPhase phase) {
        return switch (phase) {
            case CLIMB -> CLIMB_TIMEOUT_TICKS;
            case TRANSIT -> TRANSIT_TIMEOUT_TICKS;
            case APPROACH -> APPROACH_TIMEOUT_TICKS;
            case LOITER -> Integer.MAX_VALUE;
            case RECOVERY -> 600;
        };
    }

    /** 通过 UUID 在服务端查找载具。 */
    private static AbstractVehicle resolveVehicle(MinecraftServer server, UUID uuid) {
        if (uuid == null) {
            return null;
        }
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(uuid);
            if (entity instanceof AbstractVehicle vehicle) {
                return vehicle;
            }
        }
        return null;
    }

    /** 获取盘旋配置。优先查母车配置（可部署 UAV 场景），其次查载具自身配置（AC130 等通用场景）。 */
    private static RVP_LoiterConfig resolveConfig(AbstractVehicle uav) {
        UUID parentUuid = RVP_LinkedUavStateTable.getLinkedParentVehicleUuid(uav);
        if (parentUuid != null) {
            AbstractVehicle parent = resolveVehicle(uav.getServer(), parentUuid);
            if (parent != null) {
                RVP_LoiterConfig parentConfig = RVP_LoiterConfigCache.get(parent.getVehicleId());
                if (parentConfig.isConfigured()) {
                    return parentConfig;
                }
            }
        }
        // 回退到载具自身配置（AC130、空中炮艇等通用盘旋场景）
        return RVP_LoiterConfigCache.get(uav.getVehicleId());
    }
}
