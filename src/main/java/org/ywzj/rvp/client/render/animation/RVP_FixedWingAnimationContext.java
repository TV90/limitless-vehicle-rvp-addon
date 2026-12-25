package org.ywzj.rvp.client.render.animation;

import org.ywzj.vehicle.client.render.animation.context.ClientFixedWingVehicleContext;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;

/** 固定翼动画的客户端查询，供载具包脚本按本机观瞄视角驱动活动部件。 */
public final class RVP_FixedWingAnimationContext extends ClientFixedWingVehicleContext {

    public RVP_FixedWingAnimationContext(FixedWingVehicle vehicle) {
        // 保留本体的舵面输入、油门、动画时钟及各机独立的脚本参数。
        super(vehicle);
    }

    /** 仅当前玩家所在的飞机响应观瞄切换。右键变倍不会改变此状态。 */
    public boolean rvp_isScopeView() {
        LocalVehiclePlayer player = LocalVehiclePlayer.instance;
        // 用动画实例持有的实体核对玩家所在载具，防止同屏其他飞机联动。
        return player != null && player.vehicle == getEntity()
                && player.viewType == LocalVehiclePlayer.ViewType.SCOPE;
    }
}
