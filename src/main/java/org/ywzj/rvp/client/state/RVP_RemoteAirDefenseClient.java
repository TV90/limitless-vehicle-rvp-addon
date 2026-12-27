package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.rvp.radar.RVP_ExternalRadarLinkHelper;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.network.C2SRemoteAirDefense;
import org.ywzj.rvp.network.C2SRemoteAirDefense.Action;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CRemoteAirDefense;
import org.ywzj.rvp.radar.RVP_RadarRoleHelper;
import org.ywzj.vehicle.all.AllKeys;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.Locale;
import java.util.function.Consumer;

/** 雷达车驾驶与 K 键地图共用母车操作。只发送选择意图，锁定、弹药和射击结果以服务器为准。 */
public final class RVP_RemoteAirDefenseClient {
    /** 与锁定表一致的空目标，虚拟弹体可以使用其他负数。 */
    private static final int NONE = Integer.MIN_VALUE;
    /** 有效的母子车配对，服务端撤销时结束旧页面。 */
    private static RVP_RemoteAirDefenseClient active;
    /** 最新权威武器与锁定状态。 */
    private S2CRemoteAirDefense state;
    /** 本次连接的请求出口。 */
    private final Consumer<C2SRemoteAirDefense> sender;
    /** 等待服务端确认前，不用旧弹种或旧锁发射。 */
    private long revision;
    /** 刚单击指示的目标，允许未收到该次回执前紧接着按空格。 */
    private int lastIndication = NONE;

    RVP_RemoteAirDefenseClient(S2CRemoteAirDefense initial, Consumer<C2SRemoteAirDefense> sender) {
        state = initial;
        revision = initial.revision();
        this.sender = sender;
    }

    public static void clear() {
        active = null;
    }

    public static void accept(S2CRemoteAirDefense update) {
        if (update.parentId() < 0) {
            active = null;
            return;
        }
        // 只更新同一对车的会话，旧地图不能自动切换到另一对车。
        if (active == null || active.state.childId() != update.childId() || active.state.parentId() != update.parentId()) {
            active = new RVP_RemoteAirDefenseClient(update, packet -> {
                if (Minecraft.getInstance().getConnection() != null) RVP_Network.CHANNEL.sendToServer(packet);
            });
            return;
        }
        var before = active.state;
        active.update(update);
        var mc = Minecraft.getInstance();
        // 驾驶时只在弹种和余弹变化时更新动作条。
        if (mc.screen == null && current() != null && (before.selected() != update.selected()
                || before.ammo() != update.ammo())) mc.player.displayClientMessage(active.status(), true);
    }

    void update(S2CRemoteAirDefense update) {
        state = update;
        revision = Math.max(revision, update.revision());
    }

    @Nullable public static RVP_RemoteAirDefenseClient current() {
        if (active == null) return null;
        var player = Minecraft.getInstance().player;
        return player != null && player.getVehicle() != null
                && player.getVehicle().getId() == active.state.childId() ? active : null;
    }

    public S2CRemoteAirDefense state() { return state; }

    public int target() {
        return state.requested() != NONE ? state.requested() : state.locked();
    }

    /** 只画服务端确认的同一目标，不能将新指示或旧锁画成当前硬锁。 */
    public int confirmedId() {
        return state.locked() == target() ? state.locked() : NONE;
    }

    /** 沿用服务端的中继选择顺序。搜索车显示母车确认的目标，不给搜索雷达写锁。 */
    @Nullable public static RadarUnit displayRadar(WeaponUnit unit) {
        if (unit == null || current() == null) return RVP_RadarRoleHelper.getLockedRadar(unit);
        var radar = RVP_ExternalRadarLinkHelper.getPreferredRelayLockRadar(unit.getVehicle());
        return radar != null ? radar : RVP_ExternalRadarLinkHelper.getPreferredRelaySearchRadar(unit.getVehicle());
    }

    /** 只读显示，避免本体 setLockedEntity 在客户端反向发包。 */
    @Nullable public static Entity displayLock(@Nullable RadarUnit radar) {
        if (radar == null) return null;
        var remote = current();
        if (remote == null) return radar.getLockedEntity();
        // 沿用雷达探测表中的实际实体或远距克隆，绝不按指示编号创建航迹。
        var hit = radar.getDetectedEntities().get(remote.confirmedId());
        return hit == null ? null : hit.entity;
    }

    public boolean canFire() {
        return state.revision() == revision && confirmedId() != NONE
                && !state.pending() && state.ammo() > 0 && state.reload() <= 0;
    }

    public Component status() {
        String key = state.pending() ? "pending" : target() == NONE ? "idle"
                : confirmedId() != NONE ? "locked" : "tracking";
        var text = Component.translatable("gui.ywzj_rvp.tactical_map.relay." + key);
        if (state.selected() >= 0 && state.selected() < state.weapons().size())
            text.append("  ").append(state.weapons().get(state.selected()));
        text.append("  ×" + state.ammo());
        if (state.reload() > 0) text.append("  ").append(Component.translatable("gui.ywzj_rvp.hud.value_reload",
                String.format(Locale.ROOT, "%.1f", state.reload() / 20.0)));
        return text;
    }

    /** 本体锁定键复用既有候选排序，搜索雷达只指示，不能在本地生成硬锁。 */
    public static boolean handleLock(WeaponUnit unit) {
        var relay = current();
        if (relay == null || unit.getVehicle().getId() != relay.state.childId()) return false;
        if (relay.target() != NONE) relay.send(Action.CLEAR, relay.state.selected(), NONE);
        else {
            var target = RVP_RadarRoleHelper.findManualLockCandidate(unit);
            if (target != null) relay.lock(target.getId(), false);
        }
        return true;
    }

    /** 与本体绑定规则一致，只在驾驶状态响应主武器和切弹按键。 */
    public static void press(int key, int scanCode) {
        var relay = current();
        if (relay == null || Minecraft.getInstance().screen != null) return;
        if (AllKeys.MAIN_WEAPON_SHOOT.matches(key, scanCode) || AllKeys.MAIN_WEAPON_SHOOT.matchesMouse(key)) {
            if (relay.canFire()) relay.fire();
            else Minecraft.getInstance().player.displayClientMessage(relay.status(), true);
        } else if (AllKeys.MULTI_WEAPON_SWITCH.matches(key, scanCode) || AllKeys.MULTI_WEAPON_SWITCH.matchesMouse(key)) {
            relay.cycle(true);
        }
    }

    public void lock(int entityId, boolean quick) {
        if (entityId == NONE || (quick && lastIndication != entityId
                && (state.pending() || state.revision() < revision))) return;
        // 快捷发射由服务端等待确认，普通锁定只做指示。
        send(quick ? Action.QUICK_FIRE : Action.LOCK, state.selected(), entityId);
    }

    public void cycle(boolean next) {
        int count = state.weapons().size();
        if (count > 1) select(Math.floorMod(state.selected() + (next ? 1 : -1), count));
    }

    public void select(int index) {
        // 只选择服务端提供的可战斗切换项，不解包改装槽。
        if (index >= 0 && index < state.weapons().size() && index != state.selected())
            send(Action.SWITCH, index, NONE);
    }

    public void fire() {
        if (canFire()) send(Action.FIRE, state.selected(), state.locked());
    }

    public void close() {
        // 关闭地图只撤销快捷待发，继续维持在飞半主动弹的照射。
        send(Action.CANCEL, state.selected(), NONE);
    }

    private void send(Action action, int selected, int target) {
        lastIndication = action == Action.LOCK ? target : NONE;
        sender.accept(new C2SRemoteAirDefense(state.childId(), state.parentId(), action, selected, target, ++revision));
    }
}
