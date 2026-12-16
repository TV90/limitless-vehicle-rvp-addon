package org.ywzj.rvp.config;

import com.google.gson.annotations.SerializedName;

import java.util.Locale;

/** 热成像颜色方案。编号传给热像调色着色器的 Palette 开关，十六进制色值用于改装界面缩略图。 */
public enum RVP_ThermalColor {
    /** 白热，热源越亮越白。 */
    @SerializedName("white_hot") WHITE_HOT("white_hot", 0, "#1A1C1F", "#F2F4F5"),
    /** 黑热，热源越热越黑。 */
    @SerializedName("black_hot") BLACK_HOT("black_hot", 1, "#E8EAEB", "#121416"),
    /** 绿色微光，深绿背景配黄色热源。 */
    @SerializedName("green_low_light") GREEN_LOW_LIGHT("green_low_light", 2, "#0B2413", "#E6D84A"),
    /** 青蓝微光，暗青蓝背景配浅青蓝热源。 */
    @SerializedName("blue_low_light") BLUE_LOW_LIGHT("blue_low_light", 3, "#0A2633", "#C7F1FF"),
    /** 紫黄铁红，深紫至金黄连续色带。 */
    @SerializedName("yellow_purple") YELLOW_PURPLE("yellow_purple", 4, "#1D1038", "#FFC233"),
    /** 酒红，暗酒红背景配珊瑚红热源。 */
    @SerializedName("red_hot") RED_HOT("red_hot", 5, "#3A171D", "#F58A82");

    /** 配置与语言键使用的字符串标识。 */
    public final String id;
    /** 传给着色器 Palette 的固定编号，枚举声明顺序不影响画面。 */
    public final int palette;
    /** 改装界面缩略图的大长方形背景色。 */
    public final String backgroundHex;
    /** 改装界面缩略图的小长方形热色。 */
    public final String hotHex;

    RVP_ThermalColor(String id, int palette, String backgroundHex, String hotHex) {
        this.id = id;
        this.palette = palette;
        this.backgroundHex = backgroundHex;
        this.hotHex = hotHex;
    }

    /** 读取配置标识，忽略大小写和首尾空白；未知值返回 null。 */
    public static RVP_ThermalColor byId(String value) {
        if (value == null) return null;
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (RVP_ThermalColor color : values()) {
            if (color.id.equals(normalized)) return color;
        }
        return null;
    }
}
