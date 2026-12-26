package org.ywzj.rvp.client.state;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.network.C2SRemoteArtillery;
import org.ywzj.rvp.network.C2SRemoteArtillery.Action;
import org.ywzj.rvp.network.S2CRemoteArtillery;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RVP_RemoteArtilleryClientTest {
    /** 只采集地图交给网络通道的命令，无需真实客户端。 */
    private final List<C2SRemoteArtillery> sent = new ArrayList<>();
    /** 初始状态绑定子机 2 与母车 8，默认高弹道。 */
    private final S2CRemoteArtillery initial = snapshot(8, 0, false, 0);

    @Test
    void hoverCoalescesAndSpaceFreezesLastTargetUntilFireCompletes() {
        // 同一刻内光标多次移动只提交最后一次坐标，不随悬停触发射击。
        var map = new RVP_RemoteArtilleryClient(initial, sent::add);
        var point = new Vec3(123, 70, 456);
        map.designate(Vec3.ZERO);
        map.designate(point);
        map.toggleTrajectory();
        map.tick(initial);
        assertEquals(Action.OPEN, sent.get(0).action());
        assertEquals(Action.AIM, sent.get(1).action());
        assertFalse(sent.get(1).high());
        assertEquals(point, sent.get(1).target());
        // 空格使用最后坐标，回包前和服务端待发中都不允许移动目标或重复发射。
        map.fire(null);
        var fire = sent.get(2);
        assertEquals(Action.FIRE, fire.action());
        assertEquals(point, fire.target());
        map.designate(Vec3.ZERO);
        map.tick(initial);
        map.tick(snapshot(8, 0, true, fire.revision()));
        map.designate(Vec3.ZERO);
        map.fire(Vec3.ZERO);
        map.tick(snapshot(8, 0, false, fire.revision()));
        assertEquals(3, sent.size());
        // 结束后同一位置不重复发送，改变选点才恢复调炮。
        map.designate(point);
        map.tick(snapshot(8, 0, false, fire.revision()));
        assertEquals(3, sent.size());
        map.designate(Vec3.ZERO);
        map.tick(snapshot(8, 0, false, fire.revision()));
        assertEquals(Action.AIM, sent.get(3).action());
    }

    @Test
    void clickOverridesHoverAndSwitchCancelsPreviousTarget() {
        // 左键以点击位置为准。换弹期间旧回包不能解除新槽位的输入等待。
        var map = new RVP_RemoteArtilleryClient(initial, sent::add);
        map.designate(new Vec3(123, 70, 456));
        map.fire(Vec3.ZERO);
        assertEquals(Vec3.ZERO, sent.get(1).target());
        map.select(1);
        var change = sent.get(2);
        assertEquals(Action.SWITCH, change.action());
        assertNull(change.target());
        map.tick(snapshot(8, 0, false, sent.get(1).revision()));
        map.fire(Vec3.ZERO);
        map.tick(snapshot(8, 1, false, change.revision()));
        map.fire(null);
        assertEquals(3, sent.size());
        // 换车即关闭，旧页面不能重新绑定，关闭请求仍只针对原先母车。
        map.designate(Vec3.ZERO);
        assertFalse(map.tick(snapshot(9, 1, false, change.revision())));
        map.close();
        assertEquals(4, sent.size());
        assertEquals(Action.CLOSE, sent.get(3).action());
        assertEquals(8, sent.get(3).parentId());
        assertEquals(1, sent.get(3).selected());
    }

    private static S2CRemoteArtillery snapshot(int parent, int selected, boolean pending, long revision) {
        // 模拟地图有资格但尚无落点的服务端快照。
        return new S2CRemoteArtillery(2, parent, Vec3.ZERO, List.of(), selected, 3, 0,
                null, null, Double.NaN, false, pending, true, revision);
    }
}
