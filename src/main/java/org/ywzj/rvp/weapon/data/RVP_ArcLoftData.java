package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

/** ARM 主制导的弧形路线，仅配置 arc_loft 时使用。 */
public final class RVP_ArcLoftData {
    /** 弧顶高出发射点与初始目标较高者的格数，默认 30；非正值不抬升，改用直接制导。 */
    @SerializedName("height")
    private double height = 30;

    /** 弧顶所在初始水平航程的比例，无单位，默认 0.5；不在开区间 (0,1) 时使用默认值。 */
    @SerializedName("apex_ratio")
    private double apexRatio = 0.5;

    /** 启用弧线的最短初始水平距离，单位格，默认 300，负值视为 0；等于门槛时启用。 */
    @SerializedName("min_launch_distance")
    private double minLaunchDistance = 300;

    public double getHeight() {
        return height;
    }

    public double getApexRatio() {
        return apexRatio > 0 && apexRatio < 1 ? apexRatio : 0.5;
    }

    public double getMinLaunchDistance() {
        return Math.max(0, minLaunchDistance);
    }
}
