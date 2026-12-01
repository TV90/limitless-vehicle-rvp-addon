package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/**
 * 目标指示吊舱数据模型。JSON键 {@code targeting_pod_data}。
 * 适用于 {@code type: "rvp:targetingpod"} 武器。
 */
public class RVP_TargetingPodData {

    /** 标记模式，无单位，默认 entity，null 同样回退 entity；entity 仅实体、block 仅方块、both 两者均执行，大小写不敏感，其他值不执行标记。 */
    @SerializedName("mode")
    private String mode = "entity";

    /** 实体标记扫描距离，单位格，默认 200，读取时最小为 1；仅 entity 或 both 模式生效。 */
    @SerializedName("spot_range")
    private float spotRange = 200f;

    /** 实体标记扫描锥的半角，单位度，默认 15，读取时最小为 1；仅 entity 或 both 模式生效。 */
    @SerializedName("spot_angle")
    private float spotAngle = 15f;

    /** 标记有效时长，单位 Tick，默认 600，读取时最小为 1；用于实体和方块标记的到期时间。 */
    @SerializedName("mark_duration")
    private int markDuration = 600;

    /** 实体目标类别列表，无单位，默认 [vehicle]，null 回退同一默认列表；仅实体标记生效，接受 vehicle/player/living，空列表不选中任何类别。 */
    @SerializedName("target_filter")
    private List<String> targetFilter = new ArrayList<>(List.of("vehicle"));

    /** 方块标记射线距离，单位格，默认 null；仅 block 或 both 模式生效，null 时使用 laser_data.range。 */
    @SerializedName("block_range")
    private Float blockRange = null;

    /** 方块标记同时写入 GPS 目标点的开关，无单位，默认 true；仅方块标记成功后生效。 */
    @SerializedName("write_gps_target")
    private boolean writeGPSTarget = true;

    /** 标记共享给同队玩家的配置开关，无单位，默认 true；当前 getter 未见生产调用，共享范围须按待核对的实现偏差确认。 */
    @SerializedName("team_share")
    private boolean teamShare = true;

    /** 吊舱内联火力支援条目列表，无单位，默认空列表；非空且方块标记成功时尝试呼叫，null 也按空列表处理，无效条目不注册。 */
    @SerializedName("rvp_fire_support")
    private List<RVP_PodFireSupportEntryData> fireSupport = new ArrayList<>();

    public String getMode() {
        return mode == null ? "entity" : mode;
    }

    public boolean isEntityMode() {
        String m = getMode();
        return "entity".equalsIgnoreCase(m) || "both".equalsIgnoreCase(m);
    }

    public boolean isBlockMode() {
        String m = getMode();
        return "block".equalsIgnoreCase(m) || "both".equalsIgnoreCase(m);
    }

    public float getSpotRange() {
        return Math.max(spotRange, 1f);
    }

    public float getSpotAngle() {
        return Math.max(spotAngle, 1f);
    }

    public int getMarkDuration() {
        return Math.max(markDuration, 1);
    }

    public List<String> getTargetFilter() {
        return targetFilter == null ? List.of("vehicle") : targetFilter;
    }

    public boolean isFilterVehicle() {
        return getTargetFilter().stream().anyMatch(s -> "vehicle".equalsIgnoreCase(s));
    }

    public boolean isFilterPlayer() {
        return getTargetFilter().stream().anyMatch(s -> "player".equalsIgnoreCase(s));
    }

    public boolean isFilterLiving() {
        return getTargetFilter().stream().anyMatch(s -> "living".equalsIgnoreCase(s));
    }

    public Float getBlockRange() {
        return blockRange;
    }

    public boolean isWriteGPSTarget() {
        return writeGPSTarget;
    }

    public boolean isTeamShare() {
        return teamShare;
    }

    /** 内联火力支援条目（只读快照；空列表 = 无打击能力）。 */
    public List<RVP_PodFireSupportEntryData> getFireSupportEntries() {
        if (fireSupport == null || fireSupport.isEmpty()) {
            return List.of();
        }
        return List.copyOf(fireSupport);
    }

    /** 按 id 查内联条目；未配置或 id 不存在返回 null。 */
    public RVP_PodFireSupportEntryData findFireSupportEntry(String entryId) {
        if (entryId == null || entryId.isBlank()) {
            return null;
        }
        for (RVP_PodFireSupportEntryData entry : getFireSupportEntries()) {
            if (entry.getId().equals(entryId)) {
                return entry;
            }
        }
        return null;
    }
}
