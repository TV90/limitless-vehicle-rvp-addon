package org.ywzj.rvp.client.drive;

import com.mojang.logging.LogUtils;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.ywzj.rvp.drive.RVP_DriveClock;
import org.ywzj.rvp.drive.RVP_DriveLink;
import org.ywzj.rvp.drive.RVP_DriveSnapshot;
import org.ywzj.rvp.drive.RVP_MotionRoute;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.lang.reflect.Field;
import java.util.List;
import static org.ywzj.rvp.drive.RVP_DriveLink.Signal;

/** 双发期间只让一个来源写入本体。网络线程只识别消息和编号，来源判断与解码均在游戏线程。 */
final class RVP_MotionClient extends ChannelInboundHandlerAdapter {
    /** 原版相对包没有公开的编号 getter，不能从网络线程查询世界。 */
    private static final Field MOVE_ID = ObfuscationReflectionHelper.findField(ClientboundMoveEntityPacket.class, "f_132499_");
    /** 同一主连接上的驾驶和只读观察分别安装。 */
    private static final String HANDLER = "rvp_self_motion";
    /** 超时按实际进度计，不拿快照时间戳当接收时间。 */
    private static final long LOSS_NS = 250_000_000L;
    /** 本次接收者与授权对象。 */
    private final Connection main;
    private final AbstractVehicle car;
    private final RVP_DriveLink.Binding binding;
    /** 当前输入通道已经校准的专服时钟。 */
    private final RVP_DriveClock clock;
    /** 切换运动来源不重置驾驶授权和输入序号。 */
    private long motion;
    /** 每个游戏刻最多保留一个最新快照。 */
    private RVP_DriveSnapshot pending;
    /** 当前代次已接受的最高物理刻及接管标记的起始刻。 */
    private int highest, start;
    /** 首次接收、上次有效进度、上次请求的本机单调时间。 */
    private long since, progress, requested;
    /** 可靠边界生效后才允许 UDP 写入，回退等待中两条路径都不得写旧目标。 */
    private boolean udp, waiting, cooling;
    /** 仅用于判断回退期间的影子流是否连续，不延长单帧时效和接管后的断流阈值。 */
    private long shadowGap = LOSS_NS;
    /** 仅对本客户端已接管的自车反馈。未开启时不发调速消息。 */
    private final Pace pace = Boolean.getBoolean("rvp.driveMotionPacing") ? new Pace() : null;
    /** 原版绝对包校准时用于区分接地切换与强制纠正。 */
    private boolean tcpGround;
    /** 跟踪器可能早于本次换乘数百刻就已创建，周期不能从接管时刻起算。 */
    private long calibration;
    /** 安装与销毁均由客户端游戏线程负责。 */
    private boolean hooked, closed;

    RVP_MotionClient(Connection main, AbstractVehicle car, RVP_DriveLink.Binding binding, RVP_DriveClock clock) {
        this.main = main;
        this.car = car;
        this.binding = binding;
        this.clock = clock;
        motion = binding.motion();
        highest = (int)binding.baseline();
    }

    void lost() {
        // 客户端实体被撤销，识别原始绑定而不是中途换代后的运动编号。
        RVP_Network.CHANNEL.sendToServer(new RVP_DriveLink.Confirm(binding.link(), Signal.LOST,
                0, binding.tracking(), binding.motion()));
        close();
    }

    boolean current() {
        var mc = Minecraft.getInstance();
        return !closed && main.isConnected() && mc.getConnection() != null && mc.getConnection().getConnection() == main
                && mc.level == car.level() && mc.player != null && mc.player.isAlive() && !mc.player.isSpectator()
                && (binding.observer() ? car.getDriver() != mc.player
                    : mc.player.getVehicle() == car && car.getDriver() == mc.player)
                && car.isAlive() && !car.isDestroyed()
                && binding.matches(car) && mc.level.getEntity(binding.entity()) == car;
    }

    boolean receive(RVP_DriveSnapshot sample, long now) {
        if (sample == null || waiting || sample.entity() != binding.entity() || sample.tracking() != binding.tracking()
                || sample.motion() != motion || sample.tick() <= highest || !sample.fresh(clock.estimate(now)) || !current()) return false;
        // 较老影子帧仍可证明采纳，但不延续恢复观察期。
        if (progress == 0 || now - progress >= shadowGap
                || cooling && !udp && clock.estimate(now) - sample.sentMs() > 150) {
            since = now;
            if (!udp) trace("shadow", sample.tick(), "");
        }
        highest = sample.tick();
        progress = now;
        pending = sample;
        return true;
    }

    void tick(long now, RVP_DriveClientLink link) {
        if (!current() || waiting) return;
        if (udp && RVP_MotionRoute.stalled(now - progress, binding.observer(),
                Minecraft.getInstance().player.getVehicle() == car)) {
            recover(Signal.FALLBACK);
            return;
        }
        if (udp && pace != null && !binding.observer()) {
            // 控制包和影子帧都不能推动升档。
            long age = pending == null || pending.tick() < start ? Long.MIN_VALUE : clock.estimate(now) - pending.sentMs();
            var rate = pace.update(age, (now - progress) / 1_000_000L);
            if (rate != null) {
                signal(rate);
                if (Boolean.getBoolean("rvp.driveTrace"))
                    LogUtils.getLogger().info("RVP_PACE client ms={} entity={} motion={} step={} age={} gap={}",
                            System.currentTimeMillis(), binding.entity(), motion, rate.motionTicks(), age,
                            (now - progress) / 1_000_000L);
            }
        }
        if (pending == null) return;
        if (!udp) {
            if (now - progress >= LOSS_NS || !pending.fresh(clock.estimate(now))) return;
            if (cooling && (now - since < 2_000_000_000L || !link.usable(since))) return;
            if (requested != 0 && now - requested < 1_000_000_000L) return;
            if (!hooked) {
                // 先排入观察器，再发确认。可靠标记以前 TCP 完整地驱动本体。
                main.channel().pipeline().addBefore("packet_handler", binding.observer() ? "rvp_observer_motion_" + binding.tracking() : HANDLER, this);
                hooked = true;
            }
            requested = now;
            signal(Signal.TAKEOVER);
            return;
        }
        var frame = pending;
        pending = null;
        if (frame.tick() < start || !frame.fresh(clock.estimate(now))) return;
        apply(frame, false);
        trace("use", frame.tick(), " input=" + frame.input());
    }

    void route(RVP_MotionRoute marker) {
        var state = marker.state();
        if (!current() || marker.link() != binding.link() || marker.previous() != motion
                || state.tracking() != binding.tracking() || state.entity() != binding.entity()) return;
        if (marker.reason() == RVP_MotionRoute.Reason.UDP) {
            if (udp || !hooked || requested == 0) return;
            udp = true;
            if (pace != null) pace.reset();
            shadowGap = LOSS_NS;
            start = state.tick();
            calibration = (long)start + RVP_MotionRoute.CALIBRATION - marker.trackerDelay();
            tcpGround = state.grounded();
            progress = System.nanoTime();
            trace("udp", start, "");
            return;
        }
        // 可靠数据排在全部旧运动之后、后续原版相对包之前。精确基准独立于当前显示位置。
        boolean advanced = state.tick() > highest;
        udp = waiting = false;
        cooling = true;
        int interval = RVP_MotionRoute.shadowTicks(marker.reason());
        shadowGap = interval == 1 ? LOSS_NS : interval * 50_000_000L + LOSS_NS;
        motion = state.motion();
        pending = null;
        highest = state.tick();
        requested = since = progress = 0;
        car.getPositionCodec().setBase(marker.base());
        apply(state, marker.reason() == RVP_MotionRoute.Reason.CORRECTION);
        // 同一物理刻的可靠回退可以校正位置，不能重新启用已过期的速度。
        if (!advanced) car.setDeltaMovement(Vec3.ZERO);
        var base = car.getPositionCodec().decode(0, 0, 0);
        trace("tcp", highest, " base=" + base.x + "," + base.y + "," + base.z + " reason=" + marker.reason());
    }

    /** 只在换档时沿主路反馈，连续四份新鲜采样才上调一档。 */
    static final class Pace {
        /** 当前请求档位和连续低延迟样本数。 */
        private Signal rate = Signal.RATE_20;
        private int good;

        void reset() {
            rate = Signal.RATE_20;
            good = 0;
        }

        Signal update(long ageMs, long gapMs) {
            Signal next = rate;
            if (ageMs >= 150 || gapMs >= 150 && rate != Signal.RATE_5) next = Signal.RATE_5;
            else if (rate == Signal.RATE_20 && (ageMs >= 80 || gapMs >= 100)) next = Signal.RATE_10;
            else if (ageMs == Long.MIN_VALUE) return null;
            else if (ageMs > 60 || rate == Signal.RATE_20) good = 0;
            else if (++good == 4) next = rate == Signal.RATE_5 ? Signal.RATE_10 : Signal.RATE_20;
            else return null;
            good = 0;
            if (next == rate) return null;
            rate = next;
            return next;
        }
    }

    private void recover(Signal reason) {
        if (waiting) return;
        pending = null;
        waiting = true;
        stopExtrapolation();
        trace("request", highest, " reason=" + (reason == Signal.CORRECT ? "correction" : "loss"));
        signal(reason);
    }

    /** 本体在插值之后仍按速度逐刻移动。只停本次接管的旧实体，保留原版相对包基准。 */
    private void stopExtrapolation() {
        var game = Minecraft.getInstance();
        if (!udp || closed || game.level != car.level() || binding.observer() && car.getDriver() == game.player
                || car.isRemoved() || car.level().getEntity(binding.entity()) != car) return;
        car.setDeltaMovement(Vec3.ZERO);
        car.lerpTo(car.getX(), car.getY(), car.getZ(), car.getYRot(), car.getXRot(), 0, false);
    }

    private void signal(Signal signal) {
        RVP_Network.CHANNEL.sendToServer(new RVP_DriveLink.Confirm(binding.link(), signal,
                binding.driving(), binding.tracking(), motion));
    }

    private void apply(RVP_DriveSnapshot s, boolean correction) {
        if (correction) {
            car.setPos(s.x(), s.y(), s.z());
            car.setXRot(s.pitch());
            car.setYRot(s.yaw());
            car.setZRot(s.bank());
            // 真实传送还须清除渲染使用的上一刻位置，避免在两地之间拉出一帧。
            car.setOldPosAndRot();
            car.zRotO = s.bank();
        }
        // 位置、速度、接地与三轴同刻应用。旋转只让本体重设一次三步插值。
        car.lerpTo(s.x(), s.y(), s.z(), s.yaw(), s.pitch(), correction ? 0 : 3, correction);
        car.lerpMotion(s.vx(), s.vy(), s.vz());
        car.setOnGround(s.grounded());
        car.getEntityData().assignValues(List.of(DataValue.create(AbstractVehicle.X_ROT, s.pitch()),
                DataValue.create(AbstractVehicle.Y_ROT, s.yaw()), DataValue.create(AbstractVehicle.Z_ROT, s.bank())));
    }

    @Override public void channelRead(ChannelHandlerContext ctx, Object packet) throws Exception {
        int id = binding.entity();
        if (packet instanceof ClientboundMoveEntityPacket move && MOVE_ID.getInt(move) == id
                || packet instanceof ClientboundTeleportEntityPacket tp && tp.getId() == id
                || packet instanceof ClientboundSetEntityMotionPacket speed && speed.getId() == id
                || packet instanceof ClientboundSetEntityDataPacket data && data.id() == id) {
            Minecraft.getInstance().execute(() -> {
                var listener = Minecraft.getInstance().getConnection();
                if (listener != null && listener.getConnection() == main && main.isConnected()) dispatch(listener, packet);
            });
        } else ctx.fireChannelRead(packet);
    }

    private void dispatch(ClientPacketListener listener, Object packet) {
        boolean owned = udp && current();
        if (packet instanceof ClientboundMoveEntityPacket move) {
            if (!owned) listener.handleMoveEntity(move);
            else {
                var codec = car.getPositionCodec();
                if (move.hasPosition()) codec.setBase(codec.decode(move.getXa(), move.getYa(), move.getZa()));
                tcpGround = move.isOnGround();
            }
        } else if (packet instanceof ClientboundTeleportEntityPacket tp) {
            if (!owned) listener.handleTeleportEntity(tp);
            else {
                var pos = new Vec3(tp.getX(), tp.getY(), tp.getZ());
                var codec = car.getPositionCodec();
                var delta = pos.subtract(codec.decode(0, 0, 0));
                boolean sameCell = codec.encodeX(pos) == 0 && codec.encodeY(pos) == 0 && codec.encodeZ(pos) == 0;
                codec.setBase(pos);
                // 可靠校准可能先于最近几刻 UDP 被处理。仅在有效运动窗口内允许这个偏差。
                boolean jump = Math.max(Math.abs(delta.x), Math.max(Math.abs(delta.y), Math.abs(delta.z))) >= 8;
                if (jump || !sameCell && tcpGround == tp.isOnGround() && highest + LOSS_NS / 50_000_000L < calibration)
                    recover(Signal.CORRECT);
                else trace("calibrate", highest, " stationary=" + sameCell);
                calibration = highest + (long)RVP_MotionRoute.CALIBRATION;
                tcpGround = tp.isOnGround();
            }
        } else if (packet instanceof ClientboundSetEntityMotionPacket speed) {
            if (!owned) listener.handleSetEntityMotion(speed);
        } else if (packet instanceof ClientboundSetEntityDataPacket data) {
            if (!owned) listener.handleSetEntityData(data);
            else {
                var rest = data.packedItems().stream().filter(v -> v.id() != AbstractVehicle.X_ROT.getId()
                        && v.id() != AbstractVehicle.Y_ROT.getId() && v.id() != AbstractVehicle.Z_ROT.getId()).toList();
                if (!rest.isEmpty()) listener.handleSetEntityData(new ClientboundSetEntityDataPacket(data.id(), rest));
            }
        }
    }

    void close() {
        stopExtrapolation();
        closed = true;
        pending = null;
        if (hooked && main.channel().pipeline().context(this) != null) main.channel().pipeline().remove(this);
    }

    private void trace(String event, int tick, String extra) {
        if (Boolean.getBoolean("rvp.driveTrace"))
            LogUtils.getLogger().info("RVP_MOTION event={} ms={} entity={} tick={} motion={}{}", event,
                    System.currentTimeMillis(), binding.entity(), tick, motion, extra);
    }
}
