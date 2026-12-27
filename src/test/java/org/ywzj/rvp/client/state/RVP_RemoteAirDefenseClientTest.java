package org.ywzj.rvp.client.state;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.network.C2SRemoteAirDefense;
import org.ywzj.rvp.network.C2SRemoteAirDefense.Action;
import org.ywzj.rvp.network.S2CRemoteAirDefense;

import static org.junit.jupiter.api.Assertions.*;

/** 驾驶与战术地图共用的请求顺序，不依赖真实渲染器。 */
class RVP_RemoteAirDefenseClientTest {
    /** 客户端指示、切换、发射和关闭所提交的消息。 */
    private final List<C2SRemoteAirDefense> sent = new ArrayList<>();
    /** 无目标与虚拟目标的负数实体编号分开。 */
    private static final int NONE = Integer.MIN_VALUE;

    @Test void displayOnlyConfirmedTargetIncludingVirtualMissiles() {
        // 指示、确认、换目标和撤锁依次到达，显示不得把旧锁移到新图标。
        var input = new RVP_RemoteAirDefenseClient(state(1, 0, -31, NONE, false, 1), sent::add);
        assertEquals(NONE, input.confirmedId());
        input.update(state(1, 0, -31, -31, false, 1));
        assertEquals(-31, input.confirmedId());
        input.update(state(1, 0, 7, -31, false, 2));
        assertEquals(NONE, input.confirmedId());
        input.update(state(1, 0, NONE, NONE, false, 2));
        assertEquals(NONE, input.confirmedId());
    }

    @Test void designationDoesNotAuthorizeLaunchOrReuseOldLock() {
        // 指示另一个目标后，即便收到旧硬锁状态也不能向旧目标发射。
        var input = new RVP_RemoteAirDefenseClient(state(2, 0, 9, 9, false, 4), sent::add);
        input.lock(-31, false);
        input.fire();
        input.update(state(2, 0, -31, 9, false, 5));
        input.fire();
        assertEquals(List.of(new C2SRemoteAirDefense(2, 8, Action.LOCK, 0, -31, 5)), sent);
        // 目标确认后一次点击只提交一次，回执前重复操作无效。
        input.update(state(2, 0, -31, -31, false, 5));
        input.fire();
        input.fire();
        assertEquals(2, sent.size());
        assertEquals(new C2SRemoteAirDefense(2, 8, Action.FIRE, 0, -31, 6), sent.get(1));
    }

    @Test void switchOnlyPublishedSlotsAndWaitForAcknowledgement() {
        // 不凭型号猜测额外弹种，单项不发送切弹，不能选择服务器未下发的改装专用变体。
        var input = new RVP_RemoteAirDefenseClient(state(1, 0, 9, 9, false, 0), sent::add);
        input.cycle(true);
        input.select(1);
        assertTrue(sent.isEmpty());
        // 换弹与开火在同一帧时，不能用旧弹种抢先发射。
        input.update(state(2, 0, 9, 9, false, 0));
        input.cycle(false);
        input.fire();
        assertEquals(List.of(new C2SRemoteAirDefense(2, 8, Action.SWITCH, 1, NONE, 1)), sent);
        input.update(state(2, 1, 9, 9, false, 1));
        input.fire();
        assertEquals(new C2SRemoteAirDefense(2, 8, Action.FIRE, 1, 9, 2), sent.get(1));
    }

    @Test void spaceImmediatelyAfterSelectionUsesTheSameTargetOnlyOnce() {
        // 单击后首个回执尚未返回时，空格仍可提交同一目标，不能误发旧目标或重复待发。
        var input = new RVP_RemoteAirDefenseClient(state(1, 0, 9, 9, false, 0), sent::add);
        input.lock(12, false);
        input.lock(9, true);
        input.lock(12, true);
        input.lock(12, true);
        assertEquals(List.of(new C2SRemoteAirDefense(2, 8, Action.LOCK, 0, 12, 1),
                new C2SRemoteAirDefense(2, 8, Action.QUICK_FIRE, 0, 12, 2)), sent);
    }

    @Test void quickFireWaitsOnServerAndClosingOnlyCancelsPending() {
        // 双击只提交一次快捷射击，关图不清除持续照射。
        var input = new RVP_RemoteAirDefenseClient(state(1, 0, NONE, NONE, false, 0), sent::add);
        input.lock(12, true);
        input.update(state(1, 0, 12, 12, true, 1));
        input.fire();
        input.lock(12, true);
        input.close();
        assertEquals(List.of(new C2SRemoteAirDefense(2, 8, Action.QUICK_FIRE, 0, 12, 1),
                new C2SRemoteAirDefense(2, 8, Action.CANCEL, 0, NONE, 2)), sent);
    }

    private static S2CRemoteAirDefense state(int count, int selected, int requested, int locked, boolean pending, long revision) {
        // 构建母车提供的战斗槽位快照。
        return new S2CRemoteAirDefense(2, 8, java.util.Collections.nCopies(count, Component.literal("SAM")),
                selected, 4, 0, requested, locked, pending, revision);
    }
}
