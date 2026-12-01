package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.weapon.submunition.RVP_SubmunitionRunner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 子母弹 / 空中布撒配置。JSON 键 {@code submunition_data}。
 *
 * <p>使用 {@link #releases} 描述「何时、放什么」。运行时由 {@link RVP_SubmunitionRunner} 驱动，
 * 见 {@link RVP_BaseBullet}。</p>
 */
public class RVP_SubmunitionData {

    /** 子弹药释放方案列表，无单位，默认空列表；仅包含有效载荷的方案生效，null 或空列表关闭释放，每条方案可独立设置触发器、时序和载荷。 */
    @SerializedName("releases")
    private List<RVP_SubmunitionReleaseData> releases = new ArrayList<>();

    /** 近地引信和子弹药布撒共用的 GPS 三维距离上限，单位格，默认 0；正值启用距离门，非有限或负值按 0，0 沿用原触发条件。 */
    @SerializedName("gps_release_max_distance")
    private float gpsReleaseMaxDistance;

    public float getGPSReleaseMaxDistance() {
        return Float.isFinite(gpsReleaseMaxDistance) ? Math.max(0f, gpsReleaseMaxDistance) : 0f;
    }

    public List<RVP_SubmunitionReleaseData> getReleases() {
        if (releases == null || releases.isEmpty()) {
            return Collections.emptyList();
        }
        return releases;
    }

    public boolean isEnabled() {
        return !getReleases().isEmpty();
    }
}
