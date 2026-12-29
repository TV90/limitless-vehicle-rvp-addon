package org.ywzj.rvp.config;

public record RVP_VehicleWeaponHeatConfig(
        int heatCount,
        int maxHeatCount,
        int overheatExtraHeat,
        String heatLabel,
        String heatLabelCn,
        double heatDecayAccel,
        /** 同一挂载槽的快速弹架，独立于热量开关，null 时沿用武器配置。 */
        RVP_ReadyRackConfig readyRack
) {
    public RVP_VehicleWeaponHeatConfig(int heat, int max, int extra, String label, String cn, double decay) {
        this(heat, max, extra, label, cn, decay, null);
    }
    public static final RVP_VehicleWeaponHeatConfig DISABLED =
            new RVP_VehicleWeaponHeatConfig(0, 0, 30, "", "", 0.0);

    public boolean enabled() {
        return maxHeatCount > 0;
    }
}
