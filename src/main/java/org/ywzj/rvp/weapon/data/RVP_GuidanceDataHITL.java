package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

import java.util.List;
import java.util.Locale;

public class RVP_GuidanceDataHITL extends RVP_GuidanceData {

    /** 人在回路转向角速率上限，单位度/Tick，默认 2；仅显式 HITL 制导使用，字段读取负值按 0，弹体接入时至少为 0.05。 */
    @SerializedName("hitl_max_turn_deg_per_tick")
    private int hitlMaxTurnDegPerTick = 2;

    /** 人在回路通信介质，无单位，默认 RADIO，null 或空串同样回退 RADIO；FIBER 使用光纤，其余值在弹体接入时按无线电处理。 */
    @SerializedName("signal_source")
    private String signalSource = "RADIO";

    /** 人在回路最大控制距离，单位格，默认 600；字段读取负值按 0，实际弹体控制范围至少为 1，仅 HITL 链路使用。 */
    @SerializedName("hitl_max_control_dist")
    private int hitlMaxControlDist = 600;

    /** 人在回路控制会话的最大时长，单位 Tick，默认 200；字段读取负值按 0，实际弹体超时时长至少为 1，仅 HITL 会话使用。 */
    @SerializedName("hitl_max_control_tick")
    private int hitlMaxControlTick = 200;

    /** 人在回路视角的最大偏转角，单位度，默认 30；字段读取负值按 0，弹体接入时至少为 1，仅 HITL 视角操作使用。 */
    @SerializedName("hitl_max_look_offset")
    private int hitlMaxLookOffset = 30;

    /** 人在回路画面模式列表，无单位，默认 MONO；null 或空列表同样回退 MONO，仅 HITL 使用，显式 missile_view_video_modes 优先。 */
    @SerializedName("hitl_video_modes")
    private List<String> hitlVideoModes = List.of("MONO");

    /** 人在回路右键提前引爆开关，无单位，默认 false；true 时该视角的右键执行引爆，false 时保持退出视角行为。 */
    @SerializedName("hitl_right_click_detonate")
    private boolean hitlRightClickDetonate;

    /** HITL 远程观察附加窗口对象，无单位，默认 null（关闭）；仅显式 HITL_TV/HITL_CLOS_TV 且对象 enabled=true 时开启。 */
    @SerializedName("hitl_remote_view")
    private RVP_HitlRemoteViewData hitlRemoteView;

    public RVP_HitlRemoteViewData getHitlRemoteView() { return hitlRemoteView; }

    /** 显式配置并属于两类人在回路制导才可开启；普通 TV 不会被隐式升级。 */
    public boolean isRemoteViewEnabled() {
        return hitlRemoteView != null && hitlRemoteView.isEnabled()
                && (getGuidanceType() == org.ywzj.rvp.guidance.RVP_EnumGuidanceType.HITL_TV
                || getGuidanceType() == org.ywzj.rvp.guidance.RVP_EnumGuidanceType.HITL_CLOS_TV);
    }

    public boolean isHitlRightClickDetonate() {
        return hitlRightClickDetonate;
    }

    public int getHitlMaxTurnDegPerTick() {
        return Math.max(hitlMaxTurnDegPerTick, 0);
    }

    public String getSignalSource() {
        return signalSource == null || signalSource.isBlank()
                ? "RADIO"
                : signalSource.trim().toUpperCase(Locale.ROOT);
    }

    /** 允许没有武器站的步兵发射端申请本人视角，默认关闭。 */
    @SerializedName("hitl_handheld")
    private boolean handheld;

    public boolean isHandheld() {
        return handheld;
    }

    public int getHitlMaxControlDist() {
        return Math.max(hitlMaxControlDist, 0);
    }

    public int getHitlMaxControlTick() {
        return Math.max(hitlMaxControlTick, 0);
    }

    public int getHitlMaxLookOffset() {
        return Math.max(hitlMaxLookOffset, 0);
    }

    public List<String> getHitlVideoModes() {
        return hitlVideoModes == null || hitlVideoModes.isEmpty()
                ? List.of("MONO")
                : List.copyOf(hitlVideoModes);
    }
}
