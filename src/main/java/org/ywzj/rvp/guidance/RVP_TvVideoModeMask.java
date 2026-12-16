package org.ywzj.rvp.guidance;

import org.ywzj.rvp.config.RVP_ThermalColor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * TV 制导画面模式位掩码，供 HITL 数据模型与弹体共用。
 */
public final class RVP_TvVideoModeMask {

    public static final int COLOR = 1;
    public static final int BW = 1 << 1;
    public static final int THERMAL = 1 << 2;
    public static final int ALL = COLOR | BW | THERMAL;

    /** 允许通用热像档的弹头可循环全部热像颜色（高清）。 */
    public static final List<RVP_ThermalColor> THERMAL_COLORS = List.of(RVP_ThermalColor.values());

    private RVP_TvVideoModeMask() {}

    public static int parse(String mode) {
        if (mode == null) {
            return 0;
        }
        return switch (mode.trim().toUpperCase(Locale.ROOT)) {
            case "COLOR" -> COLOR;
            case "BW", "BLACK_WHITE", "BLACKWHITE", "MONO", "MONOCHROME" -> BW;
            case "THERMAL", "IR" -> THERMAL;
            default -> thermalColor(mode) != null ? THERMAL : 0;
        };
    }

    /** 读取按数据顺序指定的热像颜色。通用 THERMAL/IR 在没有指定具体颜色时使用完整颜色表。 */
    public static List<RVP_ThermalColor> thermalColors(List<String> modes) {
        List<RVP_ThermalColor> result = new ArrayList<>();
        for (String name : modes) {
            RVP_ThermalColor color = thermalColor(name);
            if (color != null && !result.contains(color)) result.add(color);
        }
        return result.isEmpty() ? THERMAL_COLORS : List.copyOf(result);
    }

    private static RVP_ThermalColor thermalColor(String name) {
        return RVP_ThermalColor.byId(name);
    }
}
