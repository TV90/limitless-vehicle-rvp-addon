package org.ywzj.rvp.radar;

import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.network.C2SRemoteAirDefense;
import org.ywzj.rvp.network.S2CRemoteAirDefense;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.vehicle.RVP_VehicleMultiWeapons;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.ywzj.rvp.config.RVP_VehicleExtendedConfigManager;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.uav.RVP_DeployableUavService;
import org.ywzj.rvp.uav.RVP_LinkedUavStateTable;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;

/** 雷达车驾驶员通过原座位操作直属发射车，所有权限和弹种均从服务端读取。 */
public final class RVP_RemoteAirDefense {
    /** 母车、雷达车、原操作站、实际炮口所属站及已装备叶子。 */
    public record Context(AbstractVehicle parent, AbstractVehicle relay, WeaponUnit root,
                          WeaponUnit launcher, RVP_WeaponBase weapon) {}

    static Context resolve(ServerPlayer player) {
        // 只接管明确配置了直属雷达数据链的部署实例。
        if (player.isSpectator() || !(player.getVehicle() instanceof AbstractVehicle relay)
                || !"radar_relay".equals(RVP_LinkedUavStateTable.getDatalinkRole(relay))
                || !"radar_relay".equals(RVP_LinkedUavStateTable.getDeployableUavRole(relay))) return null;
        var root = RVP_DeployableUavService.remoteStation(player);
        if (root == null) return null;
        var parent = root.getVehicle();
        if (!parent.getUUID().equals(RVP_LinkedUavStateTable.getLinkedLauncherVehicleUuid(relay))) return null;
        // 父车未获子车雷达时，不通过旧式防空遥控入口建立反向中继。
        if (RVP_ExternalRadarLinkHelper.getLinkedChildRelay(parent).orElse(null) != relay) return null;
        // 与外置雷达快照采用相同的阵营访问条件。
        var identity = RVP_IffApi.identityOf(player);
        if (identity != null && (!identity.canShareMarks() || !RVP_IffApi.relation(player, parent).friendly()
                || !RVP_IffApi.relation(player, relay).friendly())) return null;
        // 兼容代理部件和嵌套的改装组，发射站从实际武器取得。
        var weapon = RVP_WeaponResolveHelper.currentPrimaryRvp(root);
        if (weapon == null || weapon.getWeaponUnit().isDestroyed()) return null;
        return new Context(parent, relay, root, weapon.getWeaponUnit(), weapon);
    }

    /** 与母车 F 键共用切换条件，只公开允许在战斗中切换的最外层组。 */
    private static VehicleMultiWeapons combatGroup(Context c) {
        if (c.root().getCurrentWeapon().orElse(null) instanceof VehicleMultiWeapons multi
                && !RVP_VehicleExtendedConfigManager.INSTANCE.shouldBlockCurrentMultiCycle(c.root())) return multi;
        return null;
    }

    static List<Component> weapons(Context c) {
        // 对改装限定的内层组合只显示当前装备型号。
        var group = combatGroup(c);
        var entries = group == null ? c.root().weapons : group.getSubWeapons();
        return entries.stream().map(w -> RVP_WeaponResolveHelper.unwrap(w).getDisplayName()).toList();
    }

    static int selected(Context c) {
        // 下标永远与本次下发的战斗列表对应。
        var group = combatGroup(c);
        return group == null ? c.root().getCurrentWeaponIndex() : group.getSelectedIndex();
    }

    /** 在线雷达车驾驶员，每名玩家只有一条指示和一次快捷发射。 */
    private static final Map<UUID, RVP_RemoteAirDefense> ACTIVE = new HashMap<>();
    /** 本次关联的母车及雷达车，防止实体换车后沿用待发。 */
    private final AbstractVehicle parent, relay;
    /** 锁定状态独立于地图生命周期，关图后继续照射。 */
    private final RVP_RemoteRadarLock lock = new RVP_RemoteRadarLock();
    /** 上次下发的地图状态。 */
    private S2CRemoteAirDefense last;
    /** 最后处理的客户端命令版本。 */
    private long revision;
    /** 快捷射击等待终点，零表示无请求。 */
    private long deadline;
    /** 连续确认硬锁的刻数。 */
    private int stable;
    /** 快捷射击锁定的具体弹种，外部更改配装后取消。 */
    private RVP_WeaponBase pendingWeapon;

    RVP_RemoteAirDefense(Context c) {
        parent = c.parent();
        relay = c.relay();
    }

    /** 只给仍在有效遥控的雷达车驾驶员保留发射架展开资格。 */
    public static boolean operating(AbstractVehicle parent) {
        if (RVP_DeployableUavService.getSeatLock(parent) == null) return false;
        // 从实际中继驾驶员重新核对双向关联，不把空座或过期锁视为有人。
        var child = RVP_DeployableUavService.getLinkedChild(parent).orElse(null);
        if (child == null || !(child.getDriver() instanceof ServerPlayer player)) return false;
        var c = resolve(player);
        return c != null && c.parent() == parent;
    }

    static boolean select(Context c, int slot) {
        // 槽位只来自当前战斗列表，禁止寻址改装组内层。
        if (slot < 0 || slot == selected(c)) return false;
        var group = combatGroup(c);
        if (group != null) {
            if (slot >= group.getSubWeapons().size()) return false;
            RVP_VehicleMultiWeapons.selectVariant(group, slot);
        } else {
            if (slot >= c.root().weapons.size()) return false;
            c.root().selectWeaponIndex(false, slot, false);
        }
        return selected(c) == slot;
    }

    private static boolean supportsRadar(Context c) {
        // 使用发射阶段制导类型，排除对地 GPS 等后段才有导引头的弹种。
        return switch (c.weapon().getData().getGuidanceData().getGuidanceType()) {
            case SARH, ARH, AIR -> true;
            default -> false;
        };
    }

    static boolean fire(ServerPlayer player, Context c, RVP_RemoteRadarLock lock, int targetId) {
        // 仅接受对应目标的实际硬锁，不以本体软跟踪或客户端选中标记替代。
        var target = lock.confirmed(c);
        if (target == null || target.getId() != targetId || !supportsRadar(c)
                || c.weapon().isReloading() || c.weapon().getRemainAmmo() <= 0
                || (c.root().needPower || c.launcher().needPower) && !c.parent().hasPower()) return false;
        // 与本体发射包一致，使用持有当前槽的站和实际发射架炮口。组合槽自行转发到已装备叶子。
        var current = c.root().getCurrentWeapon().orElseThrow();
        var host = c.launcher().getCurrentWeapon().orElse(null) == current ? c.launcher() : c.root();
        int before = c.weapon().getRemainAmmo();
        host.shoot(current.getIndex(), List.of(c.launcher().aimContext()), player);
        return c.weapon().getRemainAmmo() < before;
    }

    public static void handle(ServerPlayer player, C2SRemoteAirDefense msg) {
        if (player == null) return;
        var control = ACTIVE.get(player.getUUID());
        // 每次重新验证现有驾驶关系，过期包既不能开火也不能解除其他人的锁。
        if (control == null || control.parent.getId() != msg.parentId() || control.relay.getId() != msg.childId()
                || msg.revision() <= control.revision) return;
        Context c = resolve(player);
        if (c != null && c.parent() == control.parent && c.relay() == control.relay)
            control.accept(player, c, msg);
    }

    void accept(ServerPlayer player, Context c, C2SRemoteAirDefense msg) {
        revision = msg.revision();
        cancel();
        // 关闭只撤销未发请求，保留在飞半主动弹依赖的锁。
        switch (msg.action()) {
            case CANCEL -> { return; }
            case CLEAR -> { lock.clear(); return; }
            case SWITCH -> { select(c, msg.selected()); return; }
            default -> { }
        }
        if (msg.selected() != selected(c)) return;
        if (msg.action() != C2SRemoteAirDefense.Action.FIRE && !lock.request(c, msg.target())) return;
        if (msg.action() == C2SRemoteAirDefense.Action.LOCK) return;
        if (!supportsRadar(c)) {
            notify(player, "unavailable");
        } else if (msg.action() == C2SRemoteAirDefense.Action.QUICK_FIRE) {
            pendingWeapon = c.weapon();
            deadline = player.level().getGameTime() + 160;
        } else if (lock.locked() == msg.target() && !fire(player, c, lock, msg.target())) {
            notify(player, "rejected");
        }
    }

    private static void notify(ServerPlayer player, String reason) {
        player.displayClientMessage(Component.translatable("message.ywzj_rvp.remote_aa." + reason), true);
    }

    private void cancel() {
        deadline = 0;
        stable = 0;
        pendingWeapon = null;
    }

    S2CRemoteAirDefense advance(ServerPlayer player, Context c) {
        // 普通指示从不开火，快捷射击沿用战术地图的两刻稳定和 160 刻上限。
        lock.tick(c);
        if (pendingWeapon != null) {
            if (pendingWeapon != c.weapon() || player.level().getGameTime() >= deadline
                    || lock.requested() == Integer.MIN_VALUE) {
                cancel();
            } else {
                stable = lock.confirmed(c) == null ? 0 : stable + 1;
                if (stable >= 2 && !c.weapon().isReloading()) {
                    cancel();
                    if (!fire(player, c, lock, lock.requested())) notify(player, "rejected");
                }
            }
        }
        return new S2CRemoteAirDefense(relay.getId(), parent.getId(), weapons(c), selected(c),
                c.weapon().getRemainAmmo(), c.weapon().getReloadTime(), lock.requested(), lock.locked(),
                pendingWeapon != null, revision);
    }

    public static void tick(MinecraftServer server) {
        var players = server.getPlayerList();
        ACTIVE.entrySet().removeIf(entry -> {
            if (players.getPlayer(entry.getKey()) != null) return false;
            entry.getValue().lock.clear();
            return true;
        });
        for (var player : players.getPlayers()) {
            // 原有母车会话直接接续硬锁，其他退出路径解除遥控持有的照射。
            var c = resolve(player);
            var id = player.getUUID();
            var control = ACTIVE.get(id);
            if (control != null && (c == null || control.relay != c.relay() || control.parent != c.parent())) {
                if (player.getVehicle() != control.parent) control.lock.clear();
                ACTIVE.remove(id);
                control = null;
                send(player, S2CRemoteAirDefense.EMPTY);
            }
            if (c == null) continue;
            if (control == null) {
                control = new RVP_RemoteAirDefense(c);
                ACTIVE.put(id, control);
            }
            var state = control.advance(player, c);
            if (!state.equals(control.last)) {
                send(player, state);
                control.last = state;
            }
        }
    }

    private static void send(ServerPlayer player, S2CRemoteAirDefense state) {
        // 仅向当前驾驶员发送状态，不广播母车弹药或雷达航迹。
        RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), state);
    }

    public static void clear() { ACTIVE.clear(); }
}
