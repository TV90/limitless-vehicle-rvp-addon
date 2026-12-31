package org.ywzj.rvp.client.state;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.artillery.RVP_ArtillerySolver;
import org.ywzj.rvp.network.C2SRemoteArtillery;
import org.ywzj.rvp.network.C2SRemoteArtillery.Action;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CRemoteArtillery;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 子机只提交目标角。独立的母车结构副本不加入世界，不依赖客户端是否正在追踪母车实体。 */
public final class RVP_RemoteArtilleryClient {
    /** 当前服务端授权，关图后仍可跟随个人 GPS。 */
    @Nullable private static RVP_RemoteArtilleryClient session;
    /** 跨页面和授权保持递增，旧包不能解除新的待发锁。 */
    private static long revision;
    /** 最近一帧真实姿态。 */
    private S2CRemoteArtillery state;
    /** 不随姿态帧重复传输的配置引用。 */
    private S2CRemoteArtillery.Mount mount;
    /** 只为实际开图或 GPS 跟随创建。 */
    @Nullable private RVP_ArtillerySolver.Context preview;
    /** 地图指令只发往当前连接。 */
    private final Consumer<C2SRemoteArtillery> sender;
    /** 页面开关，关闭时不接受普通鼠标目标。 */
    private boolean open;
    /** 独立于本车的弹道偏好。 */
    private boolean high = true;
    /** 等待发射、换弹的确认序号。 */
    private long awaiting;
    /** 最近一次发出的目标角，稳定后不重复发包。 */
    private C2SRemoteArtillery lastAim;
    /** 连续拖动时合并为每两刻一次，开火不受此限制。 */
    private int nextAimTick;

    public static void accept(S2CRemoteArtillery update) {
        if (update.parentId() < 0) {
            clear();
        } else if (session == null || !session.update(update)) {
            if (update.mount() == null) return;
            session = new RVP_RemoteArtilleryClient(update, packet -> {
                if (Minecraft.getInstance().getConnection() != null) RVP_Network.CHANNEL.sendToServer(packet);
            });
        }
    }

    public static void clear() {
        session = null;
        RVP_ArtilleryFireControlState.disconnect();
    }

    @Nullable
    public static RVP_RemoteArtilleryClient current() {
        if (session == null) return null;
        var player = Minecraft.getInstance().player;
        return player != null && player.getVehicle() != null && player.getVehicle().getId() == session.state.childId()
                ? session : null;
    }

    @Nullable
    public static RVP_RemoteArtilleryClient open() {
        var map = current();
        if (map != null) map.begin();
        return map;
    }

    RVP_RemoteArtilleryClient(S2CRemoteArtillery initial, Consumer<C2SRemoteArtillery> sender) {
        state = initial;
        mount = initial.mount();
        this.sender = sender;
    }

    void begin() {
        open = true;
        lastAim = null;
        send(Action.OPEN, state.selected(), 0, 0, null);
    }

    public S2CRemoteArtillery state() { return state; }
    public List<Component> weapons() { return mount.names(); }
    public boolean high() { return high; }
    boolean opened() { return open; }
    public boolean tick() { return this == current(); }

    boolean update(S2CRemoteArtillery update) {
        if (state.childId() != update.childId() || state.parentId() != update.parentId()) return false;
        if (update.mount() != null) {
            var next = update.mount();
            // 同一挂载轮换炮口时复用预览车，火控会根据新炮口重算射界和落点。
            boolean rotateBolt = next.bolt() != mount.bolt() && next.weapon().equals(mount.weapon())
                    && next.vehicle().equals(mount.vehicle()) && next.turn() == mount.turn()
                    && next.launcher() == mount.launcher();
            mount = next;
            lastAim = null;
            if (rotateBolt) {
                if (preview != null) {
                    var bolts = preview.launchUnit().getBolts();
                    preview = next.bolt() >= 0 && next.bolt() < bolts.size()
                            ? preview.withBolt(bolts.get(next.bolt())) : null;
                }
            } else {
                // 换装仍需丢弃旧目标和待发请求。
                preview = null;
                RVP_ArtilleryFireControlState.clear();
            }
        }
        state = update;
        if (preview != null) applyPose();
        return true;
    }

    /** 使用已加载的车型和弹种配置恢复骨骼、安装偏置与实际发射口，绝不写入被追踪的真实母车。 */
    @Nullable
    RVP_ArtillerySolver.Context context() {
        var level = Minecraft.getInstance().level;
        if (level == null) return null;
        if (preview == null || preview.vehicle().level() != level) {
            var data = CommonAssetsManager.vehicleDataManager().getVehicleData(mount.vehicle()).orElse(null);
            var index = CommonAssetsManager.vehicleWeaponManager().getIndex(mount.weapon()).orElse(null);
            if (data == null || index == null) return null;
            var vehicle = data.construct(level, state.pose().position(), 0, 0);
            if (vehicle.seats.isEmpty()) vehicle.initData();
            vehicle.remote = true;
            if (!(vehicle.getPartUnit(mount.turn()).orElse(null) instanceof WeaponUnit turn)
                    || !(vehicle.getPartUnit(mount.launcher()).orElse(null) instanceof WeaponUnit launcher)
                    || mount.bolt() < 0 || mount.bolt() >= launcher.getBolts().size()
                    || !(index.create(vehicle, launcher, 0, "artillery_preview") instanceof RVP_WeaponBase weapon)) return null;
            var config = weapon.getData();
            preview = new RVP_ArtillerySolver.Context(vehicle, turn, turn, launcher, weapon, config, config.getWeaponKind(),
                    mount.weapon(), RVP_ArtilleryFireControlState::terrainHeight, true, launcher.getBolts().get(mount.bolt()));
            applyPose();
        }
        // 副本不参与世界 tick，使用客户端游戏时钟做解算节流和超时判断。
        preview.vehicle().tickCount = (int) level.getGameTime();
        return preview;
    }

    private void applyPose() {
        var pose = state.pose();
        var vehicle = preview.vehicle();
        vehicle.setPos(pose.position());
        vehicle.setDeltaMovement(pose.velocity());
        vehicle.setXRot(pose.x());
        vehicle.setYRot(pose.y());
        vehicle.setZRot(pose.z());
        // 共用骨骼时遵循本体部件的更新顺序。
        for (var part : vehicle.getPartUnits()) {
            if (part == preview.yawUnit()) rotate(preview.yawUnit(), pose.turnX(), pose.turnY());
            else if (part == preview.launchUnit()) rotate(preview.launchUnit(), pose.launchX(), pose.launchY());
        }
    }

    private static void rotate(WeaponUnit unit, float x, float y) {
        unit.setXRot(x);
        unit.setYRot(y);
        unit.updateRot();
    }

    private boolean locked() {
        return state.revision() < awaiting || state.pending();
    }

    public void designate(Vec3 point) {
        if (!locked() && !RVP_ArtilleryFireControlState.hasPendingFire()) RVP_ArtilleryFireControlState.designate(point);
    }

    public void toggleTrajectory() {
        if (locked() || RVP_ArtilleryFireControlState.hasPendingFire()) return;
        high = !high;
        RVP_ArtilleryFireControlState.invalidateSolution();
    }

    public void fire(@Nullable Vec3 point) {
        if (locked() || !open || RVP_ArtilleryFireControlState.hasPendingFire()) return;
        if (point == null) point = RVP_ArtilleryFireControlState.getDesignatedTarget();
        if (point != null && preview != null) RVP_ArtilleryFireControlState.requestFire(preview, point);
    }

    public void select(int slot) {
        if (slot == state.selected() || slot < 0 || slot >= weapons().size()) return;
        RVP_ArtilleryFireControlState.clear();
        lastAim = null;
        awaiting = send(Action.SWITCH, slot, 0, 0, null);
    }

    void clearAim() { lastAim = null; }

    public void close() {
        open = false;
        RVP_ArtilleryFireControlState.clear();
        lastAim = null;
        send(Action.CLOSE, state.selected(), 0, 0, null);
    }

    /** 不上传悬停坐标或落点。GPS 同步后即使页面关闭也能调炮，但不得自动开火。 */
    void control(int tick, float yaw, float pitch, @Nullable Vec3 gps, boolean fire) {
        if (locked() || !open && (gps == null || fire)) return;
        if (!fire && lastAim != null && Objects.equals(gps, lastAim.gps())
                && (tick < nextAimTick || Math.abs(lastAim.yaw() - yaw) < 0.001F
                && Math.abs(lastAim.pitch() - pitch) < 0.001F)) return;
        long id = send(fire ? Action.FIRE : Action.AIM, state.selected(), yaw, pitch, gps);
        if (fire) awaiting = id;
        nextAimTick = tick + 2;
    }

    private long send(Action action, int slot, float yaw, float pitch, @Nullable Vec3 gps) {
        var message = new C2SRemoteArtillery(state.childId(), state.parentId(), action, slot, ++revision, yaw, pitch, gps);
        if (action == Action.AIM || action == Action.FIRE) lastAim = message;
        sender.accept(message);
        return revision;
    }
}
