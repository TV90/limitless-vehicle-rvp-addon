package org.ywzj.rvp.mixin.accessor;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.ywzj.vehicle.vehicle.part.SwitchableUnit;

@Mixin(value = SwitchableUnit.class, remap = false)
public interface SwitchableUnitAccessor {

    /** 写入已有开关动画进度并同步插值起点；仅用于无世界 tick 的显示代理。 */
    @Invoker("setSwitchTicks")
    void ywzj_rvp$setSwitchTicks(float ticks);

    @Accessor("on")
    void setOnField(boolean on);

    @Accessor("on")
    boolean isOnField();
}
