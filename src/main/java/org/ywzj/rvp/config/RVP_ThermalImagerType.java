package org.ywzj.rvp.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * 武器站 thermal_imager_type 的配置：一行清晰度加一组可用颜色。
 * 数组首项为清晰度，后续为颜色；{@code all} 展开该清晰度下的全部颜色，<p>
 * 默认选中数组声明的第一种颜色。[清晰度, all] 默认白热；未配置或格式无效时回退 [high, white_hot]。
 */
public record RVP_ThermalImagerType(RVP_ThermalResolution resolution, List<RVP_ThermalColor> colors) {
    /** 未配置 thermal_imager_type 时的默认热像：[high, white_hot]。 */
    public static final RVP_ThermalImagerType DEFAULT = new RVP_ThermalImagerType(
            RVP_ThermalResolution.HIGH, List.of(RVP_ThermalColor.WHITE_HOT));

    public RVP_ThermalImagerType {
        resolution = resolution == null ? RVP_ThermalResolution.HIGH : resolution;
        colors = colors == null || colors.isEmpty() ? List.of(RVP_ThermalColor.WHITE_HOT) : List.copyOf(colors);
    }

    /** 默认选中的颜色，即数组声明的第一种可用颜色。 */
    public RVP_ThermalColor defaultColor() {
        return colors.get(0);
    }

    /** 指定颜色是否在本武器站的有效值内。 */
    public boolean allows(RVP_ThermalColor color) {
        return color != null && colors.contains(color);
    }

    /**
     * 解析 [清晰度, 颜色a, 颜色b...] 数组写法。
     * 清晰度合法但没有任何合法颜色时保留该清晰度并回退白热；清晰度缺失或非法回退完整默认值。
     */
    public static RVP_ThermalImagerType parse(JsonElement json) {
        if (json == null || !json.isJsonArray()) return DEFAULT;
        JsonArray array = json.getAsJsonArray();
        if (array.isEmpty()) return DEFAULT;
        JsonElement resolutionElement = array.get(0);
        if (!resolutionElement.isJsonPrimitive() || !resolutionElement.getAsJsonPrimitive().isString()) return DEFAULT;
        RVP_ThermalResolution resolution = RVP_ThermalResolution.byId(resolutionElement.getAsString());
        if (resolution == null) return DEFAULT;
        List<RVP_ThermalColor> colors = new ArrayList<>();
        for (int i = 1; i < array.size(); i++) {
            JsonElement entry = array.get(i);
            if (!entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isString()) continue;
            String value = entry.getAsString().trim();
            if (value.equalsIgnoreCase("all")) {
                // all 把尚未列出的颜色按固定顺序追加在显式颜色之后，默认色仍是数组最先声明的颜色。
                for (RVP_ThermalColor color : RVP_ThermalColor.values()) {
                    if (!colors.contains(color)) colors.add(color);
                }
                continue;
            }
            RVP_ThermalColor color = RVP_ThermalColor.byId(value);
            if (color != null && !colors.contains(color)) colors.add(color);
        }
        if (colors.isEmpty()) return new RVP_ThermalImagerType(resolution, List.of(RVP_ThermalColor.WHITE_HOT));
        return new RVP_ThermalImagerType(resolution, colors);
    }

    /** Gson 适配器：只接受当前数组 schema，忽略未知颜色和重复颜色。 */
    public static final class Adapter implements JsonDeserializer<RVP_ThermalImagerType> {
        @Override
        public RVP_ThermalImagerType deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
            return parse(json);
        }
    }
}
