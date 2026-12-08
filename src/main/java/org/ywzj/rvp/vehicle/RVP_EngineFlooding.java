package org.ywzj.rvp.vehicle;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.vehicle.api.event.VehicleMoveEvent;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.vehicle.BaseVehicleData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;

import java.lang.StackWalker.StackFrame;
import java.util.Map;
import java.util.WeakHashMap;

/** 非浮渡载具持续进水时，由服务端按游戏刻限制功率。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID)
public final class RVP_EngineFlooding {
    /** 每阶段 5 秒，按 20 游戏刻每秒计算。 */
    private static final int PHASE_TICKS = 100;
    /** 本体地面驱动的最低功率门槛，衰减阶段由驱动力系数覆盖这段区间。 */
    private static final float GROUND_DRIVE_POWER_THRESHOLD = 20.0f;
    /** 仅在写入进水产生的零功率时确认本体调用路径。 */
    private static final StackWalker POWER_CALLS = StackWalker.getInstance();
    /** 车辆本次连续进水的数据。仅在服务端线程访问。 */
    private static final Map<AbstractVehicle, Flooding> FLOODING = new WeakHashMap<>();
    /** 每位乘员当前动作栏上的进水提示，用于只同步变化。 */
    private static final Map<ServerPlayer, Warning> SHOWN_WARNINGS = new WeakHashMap<>();

    private RVP_EngineFlooding() {
    }

    /** 返回本刻可以保留的功率。0 表示继续本体原有写入。 */
    public static float replacementPower(Entity owner, EntityDataAccessor<?> key, Object value) {
        if (!(value instanceof Float amount) || amount != 0.0f
                || !(owner instanceof AbstractVehicle vehicle) || key != AbstractVehicle.POWER
                || vehicle.level().isClientSide()) {
            return 0;
        }
        // 使用本体同一个采样位置。仅在主受击盒中心进液时检查调用路径。
        var mainCube = vehicle.getMainCubeOBB();
        if (mainCube == null || vehicle.level().getFluidState(BlockPos.containing(new Vec3(mainCube.obb().center()))).isEmpty()
                || !isTickPowerWrite()) {
            return 0;
        }
        // 与载具初始化一致，通过公开数据 API 识别浮渡载具及船只。
        boolean canWade = CommonAssetsManager.vehicleDataManager().getVehicleData(vehicle.getVehicleId())
                .map(BaseVehicleData::canWade).orElse(true);
        if (canWade) {
            return 0;
        }

        long tick = vehicle.level().getGameTime();
        Flooding flood = FLOODING.computeIfAbsent(vehicle, ignored -> new Flooding(tick));
        flood.wetTick = tick;
        long elapsed = tick - flood.startedTick;
        if (elapsed >= 2 * PHASE_TICKS) {
            // 进水完毕后真正关机，后续只要还在水里就维持关机。
            if (vehicle.isEngineOn()) {
                vehicle.toggleEngine(false);
            }
            return 0;
        }

        float normalPower = normalPower(vehicle);
        if (elapsed < PHASE_TICKS) {
            return normalPower;
        }
        if (flood.powerAtReduction < 0) {
            flood.powerAtReduction = normalPower;
        }
        float remaining = (2 * PHASE_TICKS - elapsed) / (float) PHASE_TICKS;
        if (flood.powerAtReduction > GROUND_DRIVE_POWER_THRESHOLD && normalPower > GROUND_DRIVE_POWER_THRESHOLD
                && vehicle.isEngineOn() && !vehicle.isDestroyed()) {
            flood.restoreDrive = scaleGroundDrive(vehicle, remaining);
            if (flood.restoreDrive != null) {
                // 地面本体只按门槛开关驱动，保持最小运转功率直到最后一刻，把衰减落实到真实驱动力。
                return Math.min(normalPower, Mth.lerp(remaining, Math.nextUp(GROUND_DRIVE_POWER_THRESHOLD), flood.powerAtReduction));
            }
        }
        return Math.min(normalPower, flood.powerAtReduction * remaining);
    }

    /** 只接管 AbstractVehicle.tickPower 直接调用 setPower 的写入。 */
    private static boolean isTickPowerWrite() {
        String owner = AbstractVehicle.class.getName();
        String setter = SynchedEntityData.class.getName();
        return POWER_CALLS.walk(stack -> {
            var frames = stack.skip(2).dropWhile(frame -> frame.getClassName().equals(setter)).iterator();
            return frames.hasNext() && matches(frames.next(), owner, "setPower")
                    && frames.hasNext() && matches(frames.next(), owner, "tickPower");
        });
    }

    private static boolean matches(StackFrame frame, String owner, String method) {
        return frame.getClassName().equals(owner) && frame.getMethodName().equals(method);
    }

    /** 延时和衰减期间保留本体的燃料、击毁及手动发动机开关限制。 */
    private static float normalPower(AbstractVehicle vehicle) {
        if (vehicle.getEnergy() == 0) {
            return 0;
        }
        float power = vehicle.getPower();
        if (vehicle.isDestroyed()) {
            return Math.max(0, power - 10);
        }
        return Mth.clamp(power + (vehicle.isEngineOn() ? 1 : -5), 0, 100);
    }

    /** 令轮式驱动力和履带加速、转向随进水衰减。返回当刻移动后的参数恢复操作。 */
    private static Runnable scaleGroundDrive(AbstractVehicle vehicle, float scale) {
        if (vehicle instanceof WheeledVehicle wheeled) {
            float forward = wheeled.forwardForce;
            float backward = wheeled.backwardForce;
            wheeled.forwardForce = forward * scale;
            wheeled.backwardForce = backward * scale;
            return () -> {
                wheeled.forwardForce = forward;
                wheeled.backwardForce = backward;
            };
        }
        if (vehicle instanceof TrackedVehicle tracked) {
            float forward = tracked.forwardAcceleration;
            float backward = tracked.backwardAcceleration;
            float turnAcceleration = tracked.turnAcceleration;
            float maxTurn = tracked.maxTurn;
            tracked.forwardAcceleration = forward * scale;
            tracked.backwardAcceleration = backward * scale;
            tracked.turnAcceleration = turnAcceleration * scale;
            tracked.maxTurn = maxTurn * scale;
            return () -> {
                tracked.forwardAcceleration = forward;
                tracked.backwardAcceleration = backward;
                tracked.turnAcceleration = turnAcceleration;
                tracked.maxTurn = maxTurn;
            };
        }
        return null;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void afterMovement(VehicleMoveEvent event) {
        // 在本体的移动事件中先恢复临时驱动参数，离水时丢弃整段计时。
        AbstractVehicle vehicle = event.getVehicle();
        if (!vehicle.level().isClientSide()) {
            Flooding flood = FLOODING.get(vehicle);
            if (flood != null) {
                if (flood.restoreDrive != null) {
                    flood.restoreDrive.run();
                    flood.restoreDrive = null;
                }
                if (flood.wetTick != vehicle.level().getGameTime()) {
                    FLOODING.remove(vehicle);
                }
            }
        }
    }

    @SubscribeEvent
    public static void warnOccupants(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }
        Warning warning = warningFor(player);
        Warning previous = SHOWN_WARNINGS.get(player);
        if (warning == null) {
            if (previous != null) {
                SHOWN_WARNINGS.remove(player);
                player.displayClientMessage(Component.empty(), true);
            }
        } else if (!warning.equals(previous)) {
            SHOWN_WARNINGS.put(player, warning);
            String key = warning.reducing ? "rvp.engine_flooding.shutdown" : "rvp.engine_flooding.delay";
            player.displayClientMessage(Component.translatable(key, warning.seconds).withStyle(ChatFormatting.RED), true);
        }
    }

    private static Warning warningFor(ServerPlayer player) {
        if (!(player.getVehicle() instanceof AbstractVehicle vehicle)) {
            return null;
        }
        Flooding flood = FLOODING.get(vehicle);
        if (flood == null) {
            return null;
        }
        long elapsed = vehicle.level().getGameTime() - flood.startedTick;
        if (elapsed >= 2 * PHASE_TICKS) {
            return null;
        }
        boolean reducing = elapsed >= PHASE_TICKS;
        long remaining = (reducing ? 2 * PHASE_TICKS : PHASE_TICKS) - elapsed;
        return new Warning(vehicle.getId(), reducing, (int) ((remaining + 19) / 20));
    }

    private static final class Flooding {
        /** 触发本体进水条件的第一刻。 */
        private final long startedTick;
        /** 最近一次触发本体进水条件的服务端刻。 */
        private long wetTick;
        /** 衰减开始时的功率，作为整段线性下降的起点。 */
        private float powerAtReduction = -1;
        /** 当刻车轮或履带驱动参数的恢复操作。 */
        private Runnable restoreDrive;

        private Flooding(long tick) {
            startedTick = tick;
        }
    }

    /** 乘员当前所在载具、倒计时阶段及显示秒数。 */
    private record Warning(int vehicleId, boolean reducing, int seconds) {
    }
}
