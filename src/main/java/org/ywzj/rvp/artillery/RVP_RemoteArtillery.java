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
import org.ywzj.rvp.network.S2CRemoteArtillery.Mount;
import org.ywzj.rvp.network.S2CRemoteArtillery.Pose;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.uav.RVP_DeployableUavService;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.vehicle.RVP_ModdingWeaponPresentation;
import org.ywzj.rvp.vehicle.RVP_VehicleMultiWeapons;
import org.ywzj.rvp.weapon.RVP_RocketBallistics;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.rvp.weapon.gps.GPSTargetManager;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;
import org.ywzj.vehicle.vehicle.weapon.VehicleWeaponAgent;

/** 服务端每个有效驾驶员只保留一个母车地图。关闭页面后仅推送资格变化。 */
public final class RVP_RemoteArtillery {
    /** 玩家离线、失去座位或服务器关闭时释放。 */
    private static final Map<UUID, RVP_RemoteArtillery> MAPS = new HashMap<>();
    /** 首次打开时绑定的子机实体号。 */
    private final int child;
    /** 本次授权的母车实体号。 */
    private final int parent;
    /** 地图行对应宿主主槽和允许战斗切换的最外层弹种序号，-1 表示整槽。 */
    private record Slot(int primary, int variant, RVP_WeaponBase weapon) {}
    /** 持有武器列表的站，可能与实际炮口所在站不同。 */
    private WeaponUnit host;
    /** 仅保存可用于炮兵地图的行，名称和选中下标都从这里取得。 */
    private final List<Slot> slots = new ArrayList<>();
    /** 单次点击的对准等待状态。 */
    private final RVP_ArtillerySolver.PendingFire fire = new RVP_ArtillerySolver.PendingFire();
    /** 仅地图打开时接受选点和人工发射，关图后仍可跟随 GPS。 */
    private boolean open;
    /** 已收操作序号。悬停指令不需要逐次回执。 */
    private long revision;
    /** 需明确回执的操作序号，防止误解除换弹和开火锁。 */
    private long acknowledged;
    /** 最新的本服个人 GPS 点，用于拒绝过期的跟随、开火指令。 */
    private Vec3 gps;
    /** 已通过本服限位检查的目标角，跟随时只驱动部件，不做弹道预演。 */
    private C2SRemoteArtillery aim;
    /** 上次实际下发的状态和炮口。 */
    private S2CRemoteArtillery last;
    private Mount binding;
    /** 连续运动期间每四刻至多下发一帧姿态，操作回执和弹药变化立即同步。 */
    private int nextPoseTick;
    /** 当前实际武器，外部换弹时清除旧目标。 */
    private RVP_WeaponBase selected;

    RVP_RemoteArtillery(int child, Context c) {
        this.child = child;
        this.parent = c.vehicle().getId();
        bindWeapons(c);
    }

    /** 只沿本体代理前进。组合槽即使借用子站炮口，也仍由存放组合槽的站负责发射。 */
    private void bindWeapons(Context c) {
        selected = c.weapon();
        host = c.operatorUnit();
        while (host.weapons.get(host.getCurrentWeaponIndex()) instanceof VehicleWeaponAgent agent) {
            host = agent.getWeaponUnit();
        }
        slots.clear();
        for (int i = 0; i < host.weapons.size(); i++) {
            // 复用改装展示规则：改装专用槽仅暴露已装弹种，嵌套组只允许切换外层。
            var entry = RVP_ModdingWeaponPresentation.collapse(host, host.weapons.get(i));
            if (entry instanceof VehicleMultiWeapons multi) {
                var variants = multi.getSubWeapons();
                for (int j = 0; j < variants.size(); j++) addSlot(i, j, variants.get(j));
            } else {
                addSlot(i, -1, entry);
            }
        }
        // 配装改变后通过既有挂载快照重发列表，即使武器 ID 相同也要更新。
        binding = null;
    }

    private void addSlot(int primary, int variant, AbstractVehicleWeapon<?> entry) {
        // 展开代理及内层已装弹种，非炮兵弹种不占地图下标。
        if (RVP_WeaponResolveHelper.unwrap(entry) instanceof RVP_WeaponBase weapon
                && RVP_RocketBallistics.supportsArtilleryMap(weapon.getData())) {
            slots.add(new Slot(primary, variant, weapon));
        }
    }

    private int selectedRow() {
        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            if (slot.primary() == host.getCurrentWeaponIndex() && slot.weapon() == selected) return i;
        }
        return -1;
    }

    /** 仅供母车判断是否有人操作。收起时也能取得展开资格，不能据此调炮或开火。 */
    public static boolean operating(AbstractVehicle parent) {
        // 没有原座位锁时无需查找子机，保留锁本身不能证明玩家仍在驾驶。
        if (RVP_DeployableUavService.getSeatLock(parent) == null) return false;
        var child = RVP_DeployableUavService.getLinkedChild(parent).orElse(null);
        if (child == null || !(child.getDriver() instanceof ServerPlayer player)) return false;
        Context c = inspectStation(player);
        return c != null && c.vehicle() == parent;
    }

    static Context resolve(ServerPlayer player) {
        // 地图授权和操作仍要求发射架完全展开。
        Context c = inspectStation(player);
        return c != null && c.deployed() ? c : null;
    }

    private static Context inspectStation(ServerPlayer player) {
        // 以服务器上的当前驾驶员、座位和双向关系为准，包中的编号只用于拒绝过期操作。
        WeaponUnit unit = RVP_DeployableUavService.remoteStation(player);
        if (unit == null) return null;
        AbstractVehicle vehicle = unit.getVehicle();
        // 与本地炮兵地图共用叶子武器解析。
        Context c = RVP_ArtillerySolver.inspectMount(vehicle, unit, null);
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
                if (MAPS.remove(id) != null) send(player, S2CRemoteArtillery.revoke());
                continue;
            }
            int child = player.getVehicle().getId();
            if (map == null || map.child != child || map.parent != c.vehicle().getId()) {
                map = new RVP_RemoteArtillery(child, c);
                MAPS.put(id, map);
            }
            // 同一刻先更新实际调炮和发射结果，再生成回执。
            var state = map.advance(player, c);
            if (state != null) send(player, state);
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
        if (msg.revision() <= revision || msg.childId() != child || msg.parentId() != parent) return;
        revision = msg.revision();
        if (msg.action() != C2SRemoteArtillery.Action.AIM) acknowledged = revision;
        switch (msg.action()) {
            case OPEN, CLOSE -> {
                open = msg.action() == C2SRemoteArtillery.Action.OPEN;
                fire.cancel();
                if (gps == null) aim = null;
            }
            case SWITCH -> {
                if (!open || selected != c.weapon() || msg.selected() < 0 || msg.selected() >= slots.size()) return;
                reset();
                Slot slot = slots.get(msg.selected());
                // 先切本体主槽，再按战斗列表切组合槽，不直接写内部弹种索引。
                if (slot.primary() != host.getCurrentWeaponIndex()) host.selectWeaponIndex(false, slot.primary(), false);
                if (slot.variant() >= 0 && host.weapons.get(slot.primary()) instanceof VehicleMultiWeapons multi) {
                    RVP_VehicleMultiWeapons.selectVariant(multi, slot.variant());
                }
            }
            case AIM, FIRE -> {
                boolean shoot = msg.action() == C2SRemoteArtillery.Action.FIRE;
                if ((!open && (shoot || gps == null)) || !Objects.equals(gps, msg.gps())
                        || fire.active() || selected != c.weapon() || msg.selected() < 0
                        || msg.selected() != selectedRow()
                        || !withinLimits(RVP_ArtillerySolver.limits(c), msg.yaw(), msg.pitch())) return;
                aim = msg;
                if (shoot) fire.request(c.vehicle().tickCount);
            }
        }
    }

    /** 地图仰角向上为正，本体俯仰角向下为正。非有限值不可写入武器站。 */
    static boolean withinLimits(RVP_ArtillerySolver.Limits limits, float yaw, float pitch) {
        return Float.isFinite(yaw) && Float.isFinite(pitch)
                && yaw >= limits.left() && yaw <= limits.right()
                && -pitch >= limits.minimum() && -pitch <= limits.maximum();
    }

    private void reset() {
        fire.cancel();
        aim = null;
    }

    private void syncGPS(ServerPlayer player, Context c) {
        // 只读驾驶员自己的点，保持武器轮射队列和侦察标记独立。
        Vec3 latest = GPSTargetManager.latestIn(player, c.vehicle().level().dimension().location());
        if (Objects.equals(gps, latest)) return;
        gps = latest;
        reset();
    }

    /** 仅驱动真实轴角，保留本体的旋转速度、供电、装填和单发事件。 */
    @Nullable
    S2CRemoteArtillery advance(ServerPlayer player, Context c) {
        syncGPS(player, c);
        if (selected != c.weapon()) {
            reset();
            bindWeapons(c);
        }
        var turn = c.yawUnit();
        var launcher = c.launchUnit();
        var vehicle = c.vehicle();
        int tick = vehicle.tickCount;
        if (aim != null) {
            // 射界变化或武器重新收放后不继承旧角度。
            if (!withinLimits(RVP_ArtillerySolver.limits(c), aim.yaw(), aim.pitch())) reset();
            else {
                RVP_ArtillerySolver.applyAngles(c, aim.yaw(), aim.pitch());
                boolean aligned = Math.abs(Mth.wrapDegrees(turn.getYRot() - aim.yaw())) <= 0.05F
                        && Math.abs(launcher.getXRot() - aim.pitch()) <= 0.05F;
                if (open && fire.consume(tick, aligned)) {
                    // 从本服真实炮口出射，客户端不能指定弹体位置、落点或剩余弹量。
                    var aims = launcher.getFiringMode() == WeaponUnitData.FiringMode.RIPPLE
                            ? List.of(c.currentAim()) : launcher.aimContexts();
                    // 本体 shoot 查宿主 indexedWeapons，组合槽自行转发给当前弹种。
                    var outer = host.weapons.get(host.getCurrentWeaponIndex());
                    host.shoot(outer.getIndex(), aims, player);
                }
            }
        }
        int index = selectedRow();
        int ammo = selected.getRemainAmmo(), reload = selected.getReloadTime();
        boolean urgent = last == null || acknowledged != last.revision() || last.selected() != index
                || last.pending() != fire.active() || last.ammo() != ammo || binding == null
                || !binding.weapon().equals(c.weaponId()) || (last.reload() == 0) != (reload == 0);
        if (!urgent && ((!open && gps == null) || tick < nextPoseTick)) return null;
        nextPoseTick = tick + 4;
        // 母车可完全离开子机的实体跟踪范围。仅在实际武器或出膛口变化时发配置引用。
        int bolt = launcher.getBolts().indexOf(c.bolt());
        boolean rebind = binding == null || binding.bolt() != bolt || !binding.weapon().equals(c.weaponId())
                || binding.turn() != turn.getIndex() || binding.launcher() != launcher.getIndex();
        if (rebind) {
            List<Component> names = slots.stream().map(slot -> slot.weapon().getDisplayName()).toList();
            binding = new Mount(vehicle.getVehicleId(), c.weaponId(), turn.getIndex(), launcher.getIndex(), bolt, names);
        }
        var pose = new Pose(vehicle.position(), vehicle.getDeltaMovement(), vehicle.getXRot(), vehicle.getYRot(),
                vehicle.getZRot(), turn.getXRot(), turn.getYRot(), launcher.getXRot(), launcher.getYRot());
        if (!urgent && !rebind && reload == last.reload() && !moved(last.pose(), pose)) return null;
        last = new S2CRemoteArtillery(child, parent, rebind ? binding : null, pose, index, ammo, reload,
                fire.active(), acknowledged);
        return last;
    }

    /** 与上一次已发送值比较，小幅连续移动会累积，静置时的物理抖动不产生回包。 */
    static boolean moved(Pose a, Pose b) {
        return a.position().distanceToSqr(b.position()) >= 0.0004D
                || a.velocity().distanceToSqr(b.velocity()) >= 0.0001D
                || Math.abs(a.x() - b.x()) >= 0.01F || Math.abs(a.y() - b.y()) >= 0.01F
                || Math.abs(a.z() - b.z()) >= 0.01F
                || Math.abs(a.turnX() - b.turnX()) >= 0.005F || Math.abs(a.turnY() - b.turnY()) >= 0.005F
                || Math.abs(a.launchX() - b.launchX()) >= 0.005F || Math.abs(a.launchY() - b.launchY()) >= 0.005F;
    }
}
