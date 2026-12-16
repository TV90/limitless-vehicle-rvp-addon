package org.ywzj.rvp.client.screen;

import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.config.RVP_ThermalColor;

/**
 * 改装界面候选项的只读描述，供 BFMC 等外部改装界面读取当前面板及选项映射。
 * <p>slot/id 沿用既有改装界面选项键约定：热成像项为 {"thermal", 颜色 id}。
 */
public record RVP_WorkshopOption(Kind kind, String slot, String id, @Nullable RVP_ThermalColor thermalColor) {
    /** 候选项所属的面板类型。 */
    public enum Kind {
        /** 可切换武器站武器。 */
        WEAPON,
        /** 固定装备（单项武器站）。 */
        FIXED,
        /** 载具涂装。 */
        PAINT,
        /** 辅助载具。 */
        AUXILIARY,
        /** 热成像颜色。 */
        THERMAL
    }

    /** 返回 {slot, id} 选项键的新数组，顺序与既有 RVP/BFMC 映射一致。 */
    public String[] key() {
        return new String[]{slot, id};
    }
}
