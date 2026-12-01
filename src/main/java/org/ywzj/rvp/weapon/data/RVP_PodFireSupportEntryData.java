package org.ywzj.rvp.weapon.data;

import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import net.minecraft.resources.ResourceLocation;

/**
 * 坐标指示吊舱内联火力支援条目（{@code targeting_pod_data.rvp_fire_support[]}，2026-10-13）。
 *
 * <p>每条目在数据加载期被 {@code RVP_PodFireSupportRegistry} 转换为一份运行时火力支援
 * profile（id 形如 {@code rvp:pod/<武器path>/<条目id>}），从而完整复用任务生态
 * （呼叫引导/排程/投送/冷却/幂等）。语义为精简单点打击：单武器/单投送/单点落区，
 * 不含终端 profile 的 patterns/fire_modes/multi-munition。</p>
 */
public class RVP_PodFireSupportEntryData {

    /** 条目标识，无单位，默认 null（读取为空串）；同一吊舱内唯一且须匹配小写字母、数字、下划线、点或连字符，否则不注册运行 profile。 */
    @SerializedName("id")
    private String id;

    /** 条目的中文显示名，无单位，默认 null；吊舱选择和呼叫提示使用，空值回退条目 id。 */
    @SerializedName("display_CN")
    private String displayCn;

    /** 呼叫引导时间，单位 Tick，默认 200，读取时最小为 20；条目注册为 CALLING 阶段后生效，期间允许死亡或断线取消。 */
    @SerializedName("call_duration_ticks")
    private int callDurationTicks = 200;

    /** 目标相对玩家的最大水平距离，单位格（米），默认 2048，读取时最小为 0；内联火力支援请求校验生效。 */
    @SerializedName("max_target_distance_m")
    private double maxTargetDistanceM = 2048.0;

    /** 单次呼叫弹数上限，无单位，默认 8，读取时最小为 1；运行 profile 取本值与 rounds_per_call 较大者，实际弹数由后者决定。 */
    @SerializedName("max_rounds")
    private int maxRounds = 8;

    /** 投送使用的武器资源 ID，无单位，默认 null；必须为可解析的资源 ID，缺省或非法时本条目无效。 */
    @SerializedName("weapon")
    private String weapon;

    /** 每次呼叫实际投送弹数，无单位，默认 1，读取时最小为 1；用于内联 profile 的固定弹数规则。 */
    @SerializedName("rounds_per_call")
    private int roundsPerCall = 1;

    /** 相邻投送弹的间隔，单位 Tick，默认 40，null 回退 40，读取时最小为 1；单次多发投送时生效。 */
    @SerializedName("interval_ticks")
    private Integer intervalTicks = 40;

    /** 命中点散布半径，单位格（米），默认 8，读取时最小为 0；作为 point 几何 radius_m 的默认值。 */
    @SerializedName("scatter_radius_m")
    private double scatterRadiusM = 8.0;

    /** 弹体入场航向，单位度，默认 0（北），null 回退 0；呼叫请求将其交给投送实现，空射方向使用该值。 */
    @SerializedName("inbound_heading_degrees")
    private Double inboundHeadingDegrees = 0.0;

    /** 投送定义对象，无单位，默认 null；必须包含可用的 type，data 按对应投送工厂解析，无效条目不注册。 */
    @SerializedName("delivery")
    private JsonObject delivery;

    public String getId() {
        return id == null ? "" : id.trim();
    }

    public String getDisplayCn() {
        return displayCn == null || displayCn.isBlank() ? getId() : displayCn.trim();
    }

    public int getCallDurationTicks() {
        return Math.max(callDurationTicks, 20);
    }

    public double getMaxTargetDistanceM() {
        return Math.max(maxTargetDistanceM, 0.0);
    }

    public int getMaxRounds() {
        return Math.max(maxRounds, 1);
    }

    /** 解析武器 ID；格式非法返回 null（Registry 加载期记录问题并跳过）。 */
    public ResourceLocation getWeaponId() {
        if (weapon == null || weapon.isBlank()) {
            return null;
        }
        try {
            return new ResourceLocation(weapon.trim());
        } catch (Exception exception) {
            return null;
        }
    }

    public int getRoundsPerCall() {
        return Math.max(roundsPerCall, 1);
    }

    public int getIntervalTicks() {
        return intervalTicks == null ? 40 : Math.max(intervalTicks, 1);
    }

    public double getScatterRadiusM() {
        return Math.max(scatterRadiusM, 0.0);
    }

    public double getInboundHeadingDegrees() {
        return inboundHeadingDegrees == null ? 0.0 : inboundHeadingDegrees;
    }

    /** 投送定义原始 JSON（含 type/data）；null 或缺 type 时条目无效。 */
    public JsonObject getDelivery() {
        return delivery;
    }

    /** @return 条目是否具备触发所需的最小字段。 */
    public boolean isValid() {
        return !getId().isEmpty() && getWeaponId() != null && delivery != null
                && delivery.has("type") && delivery.get("type").isJsonPrimitive();
    }
}
