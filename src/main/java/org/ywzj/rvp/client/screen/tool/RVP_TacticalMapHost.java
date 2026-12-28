package org.ywzj.rvp.client.screen.tool;

import net.minecraft.client.gui.Font;
import org.ywzj.rvp.client.map.api.RVP_TacticalMapApi;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** 战术地图向可插拔工具暴露的最小画布能力，避免工具复制坐标变换与地图布局。 */
public interface RVP_TacticalMapHost extends RVP_TacticalMapApi.View {
    /** @return 工具侧栏左边界，单位 GUI 像素。 */ int sideLeft();
    /** @return 工具侧栏右边界，单位 GUI 像素。 */ int sideRight();
    /** @return 当前鼠标位置对应的地表坐标；世界未就绪时返回 null。 */ @Nullable Vec3 pickMapPoint(double mouseX, double mouseY);
    /** @return 当前客户端字体。 */ Font font();
}
