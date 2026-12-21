package org.ywzj.rvp.drive;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.VecDeltaCodec;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.List;
import java.util.Set;
import static org.ywzj.rvp.drive.RVP_MotionRoute.Reason;

/** 单一接收者的一辆车。只由服务器主线程访问，不修改原版跟踪器或共享广播。 */
final class RVP_MotionServer {
    /** 20 TPS 下对应自车的 250 ms 失联窗口。 */
    private static final int STALL_TICKS = 5;
    /** 此关系所属的可靠绑定，驾驶代次和跟踪代次不随运动选路重置。 */
    private final RVP_DriveLink.Binding binding;
    /** 登录连接确认的端点及本次连接的序号分配器。 */
    private final RVP_DriveLink link;
    /** 当前运动代次。 */
    private long motion;
    /** 上次实际采样的载具刻，停刻时不能生成伪进度。 */
    private int sampled = -1;
    /** 自车连续未推进的服务器刻数，独立输入回执不能代替物理进度。 */
    private int stalledTicks;
    /** 首次观察逐刻发送，接管后可调档，回退后另按影子节奏发送。 */
    private int interval = 1;
    /** 自车为零，只读观察使用服务端按优先级分配的物理刻间隔。 */
    private int observerPeriod;

    void observerPeriod(int ticks) { observerPeriod = ticks; }
    /** 收到影子首帧回执才允许向主连接排入接管标记。 */
    private boolean requested, active;
    /** 首次正常发送影子帧前拒绝提前接管。 */
    private boolean shadow;
    /** 最近一次确实写入运动数据报的输入进度。 */
    private long echoed;

    boolean carries(long input) { return echoed == input; }
    /** 需要可靠恢复的原因，优先于接管。 */
    private Reason recovery;
    /** 用于区分连续运动和超出相对位移范围的跳变。 */
    private Vec3 previous;
    /** 仅在本次 UDP 接管期间安装，旧接管结束时按实例移除。 */
    private RVP_MotionFilter filter;

    RVP_MotionServer(RVP_DriveLink link, RVP_DriveLink.Binding binding) {
        this.link = link;
        this.binding = binding;
        motion = binding.motion();
    }

    void request(RVP_DriveLink.Confirm reply) {
        if (reply.link() != binding.link() || reply.driving() != binding.driving()
                || reply.tracking() != binding.tracking() || reply.motion() != motion) return;
        if (reply.signal() == RVP_DriveLink.Signal.TAKEOVER) {
            if (shadow && !active) requested = true;
        } else if (reply.signal().motionTicks() != 0) {
            // 迟到的调速不能改变影子节奏或撤销待发送的可靠基准。
            if (!active || recovery != null || interval == reply.signal().motionTicks()) return;
            interval = reply.signal().motionTicks();
            if (Boolean.getBoolean("rvp.driveTrace"))
                LogUtils.getLogger().info("RVP_PACE server ms={} entity={} motion={} step={}",
                        System.currentTimeMillis(), binding.entity(), motion, interval);
        } else if (active) {
            recovery = reply.signal() == RVP_DriveLink.Signal.CORRECT ? Reason.CORRECTION : Reason.LOSS;
        }
    }

    /** 跳变必须交给可靠纠正处理，不能借自车包提前越过边界。 */
    private boolean jumped(AbstractVehicle car) {
        return active && previous != null && car.position().subtract(previous).subtract(car.getDeltaMovement()).lengthSqr() >= 64;
    }

    boolean canPair(AbstractVehicle car) {
        return binding.observer() && active && recovery == null && car.tickCount - sampled >= observerPeriod && !jumped(car);
    }

    RVP_DriveSnapshot paired(AbstractVehicle car) {
        var frame = snapshot(car, 0);
        if (!frame.encodable() || !link.admitPaired()) return null;
        // 只消费本物理刻，随后普通观察调度不能再发一份。
        previous = car.position();
        sampled = car.tickCount;
        return frame;
    }

    void tick(ServerPlayer player, AbstractVehicle car, long input) {
        if (!binding.observer()) {
            stalledTicks = sampled == car.tickCount ? stalledTicks + 1 : 0;
            if (stalledTicks == STALL_TICKS) {
                LogUtils.getLogger().warn("RVP_MOTION event=stalled entity={} tick={} chunk={} ticking={} center={}",
                        car.getId(), car.tickCount, car.chunkPosition(),
                        player.serverLevel().isPositionEntityTicking(car.blockPosition()), player.getLastSectionPos());
                if (active && recovery == null) recovery = Reason.STOP;
            }
        }
        if (!Boolean.parseBoolean(System.getProperty("rvp.driveDownlink", "true")) || !link.canSendMotion()) {
            if (active) recovery = Reason.STOP;
            else return;
        }
        if (recovery == null && sampled == car.tickCount) return;
        // 跳跃超过原版相对包可表示范围时用可靠绝对状态换代。
        if (jumped(car)) recovery = Reason.CORRECTION;
        previous = car.position();
        // 限频只跳过普通快照。每刻仍检查真实跳变，可靠纠正和重新接管都不等下一档。
        int period = Math.max(interval, observerPeriod);
        if (binding.observer() && active && RVP_DriveServer.driving(player)) period = Math.max(period, 3);
        if (recovery == null && !requested && sampled >= 0 && car.tickCount - sampled < period) return;
        var sample = snapshot(car, input);
        boolean ready = recovery == null && sample.encodable();
        if (ready && !link.admitMotion(sample.tick(), active, observerPeriod)) {
            // 已接管的观察帧被拒后，下一物理刻重采最新状态，不再额外等一整个周期。
            if (!active || !binding.observer()) sampled = car.tickCount;
            return;
        }
        sampled = car.tickCount;
        if (ready && link.sendMotion(player, sample, binding.observer())) {
            echoed = input;
            if (!shadow) trace("shadow", sample, null);
            shadow = true;
            trace("tx", sample, null);
            if (!requested) return;
        } else if (active) {
            if (recovery == null) recovery = Reason.STOP;
        } else {
            requested = false;
            return;
        }
        // 每次切换都从当前实体对应的 ServerEntity 读取，不使用 entity.getPositionCodec()。
        var tracker = tracker(player, car);
        if (tracker == null) return;
        VecDeltaCodec codec = ObfuscationReflectionHelper.getPrivateValue(ServerEntity.class, tracker, "f_214995_");
        var base = codec.decode(0, 0, 0);
        int delay = ObfuscationReflectionHelper.getPrivateValue(ServerEntity.class, tracker, "f_8522_");
        if (!RVP_MotionRoute.finite(base, sample)) return;
        long before = motion;
        var reason = recovery == null ? Reason.UDP : recovery;
        active = reason == Reason.UDP;
        interval = RVP_MotionRoute.shadowTicks(reason);
        if (!active) {
            motion = link.nextMotion();
            // 只换代，不再读取第二次物理状态或更改采样时间。
            sample = new RVP_DriveSnapshot(sample.entity(), sample.tracking(), motion, sample.tick(), sample.sentMs(),
                    sample.input(), sample.x(), sample.y(), sample.z(), sample.vx(), sample.vy(), sample.vz(),
                    sample.pitch(), sample.yaw(), sample.bank(), sample.grounded());
            shadow = false;
        }
        requested = false;
        recovery = null;
        var marker = new RVP_MotionRoute(binding.link(), before, reason, base, sample, delay);
        // 补齐的相对位移必须排在可靠原点之前，绝不能在重置后再叠加。
        if (!active) unhook(player.connection.connection);
        RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), marker);
        if (active && Boolean.getBoolean("rvp.driveSuppressMotion"))
            // 只有本人驾驶且整车没有武器单元时，本体客户端才一定不读雷达记录。
            filter = RVP_MotionFilter.install(player.connection.connection.channel(), binding,
                    !binding.observer() && car.getDriver() == player
                            && car.getPartUnits().stream().noneMatch(org.ywzj.vehicle.vehicle.part.WeaponUnit.class::isInstance));
        trace(active ? "udp" : "tcp", sample, marker);
    }

    private void unhook(Connection main) {
        if (filter == null) return;
        filter.remove(main.channel());
        filter = null;
    }

    void revoke(Connection main, ServerPlayer player, AbstractVehicle car) {
        if (filter == null && !active && stalledTicks < STALL_TICKS) return;
        unhook(main);
        // 撤权后客户端不再接收运动基准。仍在跟踪的旧车按普通观察者补齐速度和三轴。
        if (!main.isConnected() || player.connection.connection != main || player.connection.player != player
                || player.level() != car.level() || !car.isAlive() || tracker(player, car) == null) return;
        // 相对位移已追平，用零增量让原版立即采用跟踪原点，无需等下一次周期校正。
        player.connection.send(new ClientboundMoveEntityPacket.Pos(car.getId(), (short)0, (short)0, (short)0, car.onGround()));
        player.connection.send(stalledTicks >= STALL_TICKS ? new ClientboundSetEntityMotionPacket(car.getId(), Vec3.ZERO)
                : new ClientboundSetEntityMotionPacket(car));
        player.connection.send(new ClientboundSetEntityDataPacket(car.getId(), List.of(
                DataValue.create(AbstractVehicle.X_ROT, car.getXRot()),
                DataValue.create(AbstractVehicle.Y_ROT, car.getYRot()),
                DataValue.create(AbstractVehicle.Z_ROT, car.getZRot()))));
    }

    private RVP_DriveSnapshot snapshot(AbstractVehicle car, long input) {
        // 停刻回退只传真实位置，不能让本体按停刻前的速度继续移动。
        var v = stalledTicks >= STALL_TICKS ? Vec3.ZERO : car.getDeltaMovement();
        return new RVP_DriveSnapshot(car.getId(), binding.tracking(), motion, car.tickCount, RVP_DriveClock.serverNow(), input,
                car.getX(), car.getY(), car.getZ(), v.x, v.y, v.z, car.getXRot(), car.getYRot(), car.getZRot(), car.onGround());
    }

    static ServerEntity tracker(ServerPlayer player, AbstractVehicle car) {
        var map = player.serverLevel().getChunkSource().chunkMap;
        Int2ObjectMap<?> tracked = ObfuscationReflectionHelper.getPrivateValue(ChunkMap.class, map, "f_140150_");
        Object entry = tracked.get(car.getId());
        if (entry == null) return null;
        try {
            Class<?> type = entry.getClass();
            if (ObfuscationReflectionHelper.findField(type, "f_140472_").get(entry) != car
                    || !((Set<?>)ObfuscationReflectionHelper.findField(type, "f_140475_").get(entry)).contains(player.connection))
                return null;
            return (ServerEntity)ObfuscationReflectionHelper.findField(type, "f_140471_").get(entry);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("vehicle tracker unavailable", e);
        }
    }

    private static void trace(String event, RVP_DriveSnapshot sample, RVP_MotionRoute marker) {
        if (!Boolean.getBoolean("rvp.driveTrace")) return;
        var extra = marker == null ? "" : " base=" + marker.base().x + "," + marker.base().y + "," + marker.base().z
                + " reason=" + marker.reason();
        LogUtils.getLogger().info("RVP_MOTION event={} ms={} entity={} tick={} motion={} input={}{}",
                event, System.currentTimeMillis(), sample.entity(), sample.tick(), sample.motion(), sample.input(), extra);
    }
}
