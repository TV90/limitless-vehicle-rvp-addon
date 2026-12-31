package org.ywzj.rvp.artillery;

import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.artillery.RVP_ArtillerySolver.Context;
import org.ywzj.rvp.network.C2SRemoteArtillery;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CRemoteArtillery;
import org.ywzj.rvp.uav.RVP_DeployableUavService;
import org.ywzj.rvp.weapon.RVP_RocketBallistics;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.rvp.weapon.gps.GPSTargetManager;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 服务端每个有效驾驶员只保留一个母车地图。关闭页面后仅推送资格变化。 */
public final class RVP_RemoteArtillery {
    /** 玩家离线、失去座位或服务器关闭时释放。 */
    private static final Map<UUID, RVP_RemoteArtillery> MAPS = new HashMap<>();
    /** 首次打开时绑定的子机实体号。 */
    private final int child;
    /** 本次授权的母车实体号。 */
    private final int parent;
    /** 地图下拉框到实际发射站主武器槽的映射。 */
    private final List<Integer> slots = new ArrayList<>();
    /** 仅显示能使用炮兵地图的弹种。 */
    private final List<Component> names = new ArrayList<>();
    /** 单次点击的对准等待状态。 */
    private final RVP_ArtillerySolver.PendingFire fire = new RVP_ArtillerySolver.PendingFire();
    /** 仅地图打开时接受选点和人工发射，关图后仍可跟随 GPS。 */
    private boolean open;
    /** 当前弹道偏好。 */
    private boolean high = true;
    /** 已处理的最后一条地图操作。 */
    private long revision;
    /** 服务端确认的驾驶员 GPS 点，独立于页面开关和悬停。 */
    private Vec3 gps;
    /** 当前调炮使用的原始坐标。 */
    private Vec3 target;
    /** 实际炮口当前预测落点。 */
    private Vec3 impact;
    /** 当前目标的候选解。 */
    private RVP_ArtillerySolver.Solution solution;
    /** 上次逆解的母车刻，用于合并连续悬停。 */
    private int lastSolve = -8;
    /** 最后一次逆解的车体姿态和炮管，静止且已有精确解时只正推当前落点。 */
    private Pose solvedPose;
    /** 位置、继承速度和车体欧拉角以母车为准，炮管轮换也会改变发射原点。 */
    private record Pose(Vec3 position, Vec3 velocity, float pitch, float yaw, float roll,
                        org.ywzj.vehicle.vehicle.pojo.Bolt bolt) {
        static Pose of(Context c) {
            // 调用本体取得当前真实姿态。
            var v = c.vehicle();
            return new Pose(v.position(), v.getDeltaMovement(), v.getXRot(), v.getYRot(), v.getZRot(),
                    c.bolt());
        }
    }
    /** 上一次下发的状态，抑制静止时的重复包。 */
    private S2CRemoteArtillery last;
    /** 当前实际武器，外部换弹时清除旧目标。 */
    private RVP_WeaponBase selected;

    RVP_RemoteArtillery(int child, Context c) {
        this.child = child;
        this.parent = c.vehicle().getId();
        selected = c.weapon();
        // 代理操作站可能只有一个入口，切换必须使用实际发射站上的列表。
        var weapons = c.launchUnit().weapons;
        for (int i = 0; i < weapons.size(); i++) {
            var weapon = weapons.get(i);
            if (weapon instanceof RVP_WeaponBase w && RVP_RocketBallistics.supportsArtilleryMap(w.getData())
                    || weapon == c.launchUnit().getCurrentWeapon().orElse(null)) {
                slots.add(i);
                names.add(weapon.getDisplayName());
            }
        }
    }

    static Context resolve(ServerPlayer player) {
        // 以服务器上的当前驾驶员、座位和双向关系为准，包中的编号只用于拒绝过期操作。
        WeaponUnit unit = RVP_DeployableUavService.remoteStation(player);
        if (unit == null) return null;
        AbstractVehicle vehicle = unit.getVehicle();
        // 与本地炮兵地图共用叶子武器解析。
        Context c = RVP_ArtillerySolver.resolveContext(vehicle, unit);
        return c == null || c.launchUnit().isDestroyed() ? null : c;
    }

    public static void tick(MinecraftServer server) {
        // 清理离线驾驶员，换乘或失联向仍在线的客户端撤销地图资格。
        var players = server.getPlayerList();
        MAPS.keySet().removeIf(id -> players.getPlayer(id) == null);
        for (ServerPlayer player : players.getPlayers()) {
            var id = player.getUUID();
            var map = MAPS.get(id);
            Context c = resolve(player);
            if (c == null) {
                if (MAPS.remove(id) != null) send(player, new S2CRemoteArtillery(-1, -1, Vec3.ZERO,
                        List.of(), -1, 0, 0, null, null, Double.NaN, false, false, true, 0));
                continue;
            }
            int child = player.getVehicle().getId();
            if (map == null || map.child != child || map.parent != c.vehicle().getId()) {
                map = new RVP_RemoteArtillery(child, c);
                MAPS.put(id, map);
            }
            // 同一刻先更新实际调炮和发射结果，再生成回执。
            var state = map.advance(player, c);
            if (!state.equals(map.last)) {
                send(player, state);
                map.last = state;
            }
        }
    }

    public static void clear() { MAPS.clear(); }

    private static void send(ServerPlayer player, S2CRemoteArtillery state) {
        // 武器和弹药状态仅发给驾驶员。
        RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), state);
    }

    public static void handle(ServerPlayer player, C2SRemoteArtillery msg) {
        if (player == null) return;
        var map = MAPS.get(player.getUUID());
        if (map == null || map.child != msg.childId() || map.parent != msg.parentId()
                || msg.revision() <= map.revision) return;
        // 每条操作重新验证当前驾驶关系，不信任过期的上刻快照。
        var c = resolve(player);
        if (c != null && player.getVehicle().getId() == map.child && c.vehicle().getId() == map.parent) {
            // 同一刻可能先清空或替换 GPS，再收到地图操作。
            map.syncGPS(player, c);
            map.accept(c, msg);
        }
    }

    void accept(Context c, C2SRemoteArtillery msg) {
        revision = msg.revision();
        if (msg.action() == C2SRemoteArtillery.Action.OPEN || msg.action() == C2SRemoteArtillery.Action.CLOSE) {
            reset();
            open = msg.action() == C2SRemoteArtillery.Action.OPEN;
            return;
        }
        if (!open || msg.selected() < 0 || msg.selected() >= slots.size() || selected != c.weapon()) return;
        int slot = slots.get(msg.selected());
        if (msg.action() == C2SRemoteArtillery.Action.SWITCH) {
            reset();
            // 通过本体切换以保留卸弹、切入切出和音效。
            if (slot != c.launchUnit().getCurrentWeaponIndex()) c.launchUnit().selectWeaponIndex(false, slot, false);
            return;
        }
        Vec3 point = msg.target();
        // 不允许悬停或旧页面的点击偏离当前 GPS。
        if (gps != null && !gps.equals(point)) return;
        if (fire.active() || slot != c.launchUnit().getCurrentWeaponIndex() || point == null
                || !Double.isFinite(point.y) || point.y < c.vehicle().level().getMinBuildHeight()
                || point.y > c.vehicle().level().getMaxBuildHeight()
                || !c.vehicle().level().getWorldBorder().isWithinBounds(point.x, point.z)) return;
        if (!point.equals(target) || high != msg.high()) reset();
        target = point;
        high = msg.high();
        // 悬停只更新瞄准，必须收到显式开火操作才进入待发。
        if (msg.action() == C2SRemoteArtillery.Action.FIRE) fire.request(c.vehicle().tickCount);
    }

    private void reset() {
        fire.cancel();
        target = gps;
        impact = null;
        solution = null;
    }

    private void syncGPS(ServerPlayer player, Context c) {
        // 只读驾驶员自己的点，保持武器轮射队列和侦察标记独立。
        Vec3 latest = GPSTargetManager.latestIn(player, c.vehicle().level().dimension().location());
        if (Objects.equals(gps, latest)) return;
        gps = latest;
        reset();
    }

    S2CRemoteArtillery advance(ServerPlayer player, Context c) {
        syncGPS(player, c);
        if (selected != c.weapon()) {
            reset();
            selected = c.weapon();
        }
        int tick = c.vehicle().tickCount;
        if (target != null && (open || gps != null)) {
            // 复用地图逆解节奏，拖动时合并目标，稳定后定期校正母车姿态。
            if ((gps != null && solution == null || tick - lastSolve >= (solution == null ? 2 : 8))
                    && (solution == null || !solution.exact() || !solvedPose.equals(Pose.of(c)))) {
                solution = RVP_ArtillerySolver.solve(c, target, revision, high);
                solvedPose = Pose.of(c);
                lastSolve = tick;
            }
            if (solution != null && (gps == null || solution.predictedImpact() != null)) {
                RVP_ArtillerySolver.applySolvedAim(c, solution);
                if (open) impact = RVP_ArtillerySolver.impactForAim(c, c.currentAim(), target.y);
            }
            // 只有实际炮口连续对准才消费一次请求，仍经过本体事件和 RVP 射击门控。
            if (open && fire.consume(tick, RVP_ArtillerySolver.aligned(c, solution, target, impact, gps != null))) {
                var launcher = c.launchUnit();
                var aims = launcher.getFiringMode() == WeaponUnitData.FiringMode.RIPPLE
                        ? List.of(launcher.aimContext()) : launcher.aimContexts();
                launcher.shoot(selected.getIndex(), aims, player);
            }
        }
        // 未打开时保持资格快照不变，避免移动或装填期间持续传输。
        if (!open && last != null && last.revision() == revision
                && last.selected() == slots.indexOf(c.launchUnit().getCurrentWeaponIndex())) return last;
        return new S2CRemoteArtillery(child, parent, c.vehicle().position(), names,
                slots.indexOf(c.launchUnit().getCurrentWeaponIndex()), selected.getRemainAmmo(), selected.getReloadTime(),
                target, impact, solution == null ? Double.NaN : solution.elevationDeg(),
                solution != null && solution.exact(), fire.active(), high, revision);
    }
}
