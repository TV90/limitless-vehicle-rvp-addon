package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

public class RVP_GuidanceDataSACLOS extends RVP_GuidanceData {

    /** SACLOS 半自动偏移修正开关，无单位，默认 false；开启后在指令线基准上加入弹簧、阻尼与随机扰动，关闭时使用基础 SACLOS 路径。 */
    @SerializedName("semi_correction_enabled")
    private boolean semiCorrectionEnabled = false;

    /** SACLOS 偏移的弹簧恢复系数，无单位，默认 0.05，负值按 0；仅 semi_correction_enabled 为 true 时用于每 Tick 的偏移恢复计算。 */
    @SerializedName("semi_correction_stiffness")
    private float semiCorrectionStiffness = 0.05f;

    /** SACLOS 偏移速度的阻尼系数，无单位，默认 0.05，负值按 0；仅半自动偏移修正开启时使用，0 不增加阻尼。 */
    @SerializedName("semi_correction_damping")
    private float semiCorrectionDamping = 0.05f;

    /** SACLOS 随机扰动输入幅度，单位格/Tick²，默认 0.5，负值按 0；仅半自动偏移修正开启时参与横向偏移加速，0 不增加随机扰动。 */
    @SerializedName("semi_correction_wobble")
    private float semiCorrectionWobble = 0.5f;

    public boolean isSemiCorrectionEnabled() {
        return semiCorrectionEnabled;
    }

    public float getSemiCorrectionStiffness() {
        return Math.max(semiCorrectionStiffness, 0f);
    }

    public float getSemiCorrectionDamping() {
        return Math.max(semiCorrectionDamping, 0f);
    }

    public float getSemiCorrectionWobble() {
        return Math.max(semiCorrectionWobble, 0f);
    }
}
