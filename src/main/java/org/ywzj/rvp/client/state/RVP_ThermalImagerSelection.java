package org.ywzj.rvp.client.state;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.api.RVP_ThermalImagerApi;
import org.ywzj.rvp.config.RVP_ThermalColor;
import org.ywzj.rvp.config.RVP_ThermalImagerType;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 本地观瞄站的热像颜色选择。颜色只在改装界面切换，并共用同一份按武器站及载具型号记忆的选中色；
 * 未在改装界面改过时使用配置第一色（默认色）。本体热成像键只负责开关热像，不再循环切换颜色。
 */
public final class RVP_ThermalImagerSelection {
    /** 按武器站实例记忆玩家选中的颜色；未选中的站点使用载具型号记忆或配置第一色。 */
    private static final Map<WeaponUnit, RVP_ThermalColor> selections = new WeakHashMap<>();
    /** 按载具型号记忆选中的颜色；脱离实体的改装预览与部署后的实车共用。 */
    private static final Map<ResourceLocation, RVP_ThermalColor> vehicleDefaults = new HashMap<>();

    private RVP_ThermalImagerSelection() {}

    /** 读取武器站的热像配置；非RVP武器站或数据缺失时回退默认 [high, white_hot]。 */
    public static RVP_ThermalImagerType config(@Nullable WeaponUnit unit) {
        return RVP_ThermalImagerApi.config(unit);
    }

    /** 读取载具首台热像武器站的配置；没有热像设备时回退 [high, white_hot]。 */
    public static RVP_ThermalImagerType config(@Nullable AbstractVehicle vehicle) {
        return RVP_ThermalImagerApi.config(vehicle);
    }

    /** 当前武器站使用的热像颜色；优先本站选择，其次载具型号记忆，最后配置第一色。 */
    public static RVP_ThermalColor selected(@Nullable WeaponUnit unit) {
        RVP_ThermalImagerType config = config(unit);
        RVP_ThermalColor color = unit == null ? null : selections.get(unit);
        if (config.allows(color)) return color;
        if (unit != null && unit.getVehicle() != null) {
            RVP_ThermalColor preferred = vehicleDefaults.get(unit.getVehicle().getVehicleId());
            if (config.allows(preferred)) return preferred;
        }
        return config.defaultColor();
    }

    /** 按载具首台热像武器站读取当前颜色；没有热像设备时返回白热。 */
    public static RVP_ThermalColor selected(@Nullable AbstractVehicle vehicle) {
        if (vehicle != null) {
            for (var part : vehicle.getPartUnits()) {
                if (part instanceof WeaponUnit unit && unit.withThermalImager()) return selected(unit);
            }
        }
        return RVP_ThermalColor.WHITE_HOT;
    }

    /** 按载具型号与热像配置读取当前颜色，供只有型号 ID 的改装界面查询。 */
    public static RVP_ThermalColor selected(@Nullable ResourceLocation vehicleId, @Nullable RVP_ThermalImagerType config) {
        RVP_ThermalImagerType resolved = config == null ? RVP_ThermalImagerType.DEFAULT : config;
        RVP_ThermalColor color = vehicleId == null ? null : vehicleDefaults.get(vehicleId);
        return resolved.allows(color) ? color : resolved.defaultColor();
    }

    /** 读取载具型号记忆的默认热像颜色；未记录时返回 null。 */
    public static @Nullable RVP_ThermalColor vehicleDefault(@Nullable ResourceLocation vehicleId) {
        return vehicleId == null ? null : vehicleDefaults.get(vehicleId);
    }

    /** 为单个武器站选择有效值内的热像颜色；选择默认色时清掉站点覆盖项。 */
    public static void select(@Nullable WeaponUnit unit, @Nullable RVP_ThermalColor color) {
        if (unit == null || color == null) return;
        RVP_ThermalImagerType config = config(unit);
        if (!config.allows(color)) return;
        if (color == config.defaultColor()) selections.remove(unit);
        else selections.put(unit, color);
    }

    /** 按载具型号记录热像颜色；传 null 清除记忆。脱离实体的改装预览选择后供同型号实车沿用。 */
    public static void selectVehicleType(@Nullable ResourceLocation vehicleId, @Nullable RVP_ThermalColor color) {
        if (vehicleId == null) return;
        if (color == null) vehicleDefaults.remove(vehicleId);
        else vehicleDefaults.put(vehicleId, color);
    }

    /**
     * 改装界面按载具切换热像颜色：对所有允许该颜色的热像武器站同时生效，并记录载具型号默认色。
     *
     * @return 至少一个热像武器站允许并应用了该颜色
     */
    public static boolean selectVehicle(@Nullable AbstractVehicle vehicle, @Nullable RVP_ThermalColor color) {
        if (vehicle == null || color == null) return false;
        boolean applied = false;
        for (var part : vehicle.getPartUnits()) {
            if (part instanceof WeaponUnit unit && unit.withThermalImager() && config(unit).allows(color)) {
                select(unit, color);
                applied = true;
            }
        }
        if (applied) selectVehicleType(vehicle.getVehicleId(), color);
        return applied;
    }
}
