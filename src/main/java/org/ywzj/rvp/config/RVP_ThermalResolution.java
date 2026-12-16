package org.ywzj.rvp.config;

import com.google.gson.annotations.SerializedName;

import java.util.Locale;

/** 热成像清晰度档位。编号传给热像调色着色器的 Clarity 开关，高清晰度保持原生采样。 */
public enum RVP_ThermalResolution {
    /** 低清，沿用原有低分辨率传感器的柔化采样。 */
    @SerializedName("low") LOW("low", 2),
    /** 中清，低清与常规清晰度之间的采样密度。 */
    @SerializedName("medium") MEDIUM("medium", 1),
    /** 高清，不使用低通采样并叠加锐利光晕。 */
    @SerializedName("high") HIGH("high", 0);

    /** 配置与界面使用的字符串标识。 */
    public final String id;
    /** 传给着色器 Clarity 的固定编号，枚举声明顺序不影响画面。 */
    public final int shaderClarity;

    RVP_ThermalResolution(String id, int shaderClarity) {
        this.id = id;
        this.shaderClarity = shaderClarity;
    }

    /** 读取配置标识，忽略大小写和首尾空白；未知值返回 null。 */
    public static RVP_ThermalResolution byId(String value) {
        if (value == null) return null;
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (RVP_ThermalResolution resolution : values()) {
            if (resolution.id.equals(normalized)) return resolution;
        }
        return null;
    }
}
