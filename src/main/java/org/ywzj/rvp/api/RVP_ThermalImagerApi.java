package org.ywzj.rvp.api;

import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.config.RVP_ThermalImagerType;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/**
 * 热成像配置公共 API（双端通用）。
 * <p>读取武器站或载具的清晰度与有效颜色表，供 BFMC 等外部模组校验和展示；
 * 客户端当前选中颜色与按载具型号记忆见 {@code RVP_ThermalImagerSelection}。
 */
public final class RVP_ThermalImagerApi {
    private RVP_ThermalImagerApi() {}

    /** 读取武器站的热像配置；非 RVP 武器站或数据缺失时回退 [high, white_hot]。 */
    public static RVP_ThermalImagerType config(@Nullable WeaponUnit unit) {
        if (unit == null || !(unit.getData() instanceof WeaponUnitDataExt data)) return RVP_ThermalImagerType.DEFAULT;
        return data.ywzj_rvp$getThermalImagerType();
    }

    /** 读取载具首台热像武器站的配置；没有热像设备时回退 [high, white_hot]。 */
    public static RVP_ThermalImagerType config(@Nullable AbstractVehicle vehicle) {
        if (vehicle != null) {
            for (var part : vehicle.getPartUnits()) {
                if (part instanceof WeaponUnit unit && unit.withThermalImager()) return config(unit);
            }
        }
        return RVP_ThermalImagerType.DEFAULT;
    }
}
