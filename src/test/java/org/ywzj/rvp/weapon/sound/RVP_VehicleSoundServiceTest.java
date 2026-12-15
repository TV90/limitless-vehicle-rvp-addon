package org.ywzj.rvp.weapon.sound;

import org.junit.jupiter.api.Test;
import org.ywzj.rvp.client.bridge.RVP_IClientActions;
import org.ywzj.rvp.network.S2CVehicleSound;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

/** 旧消息仅保留协议位置，服务端不再注册远距通知器，客户端也没有对应的播放入口。 */
class RVP_VehicleSoundServiceTest {
    @Test void noRemoteFireEventSubscriber() {
        assertNull(getClass().getResource("/org/ywzj/rvp/weapon/sound/RVP_VehicleSoundService.class"));
    }

    @Test void oldPacketHasNoPlaybackBridge() {
        assertFalse(Arrays.stream(RVP_IClientActions.class.getMethods())
                .anyMatch(method -> Arrays.asList(method.getParameterTypes()).contains(S2CVehicleSound.class)));
    }
}
