package org.ywzj.rvp.countermeasure;

import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.List;

/**
 * 单套干扰物子系统配置（RVP_CountermeasureSystemData）。
 *
 * <p>由 {@link RVP_CountermeasureData} 中的 flare、chaff 或 smoke 字段引用。</p>
 */
public final class RVP_CountermeasureSystemData {

    /** 子系统类型，无单位，默认空串；解析接受 FLARE/CHAFF/SMOKE，空串或非法值回退所属 flare/chaff/smoke 键提供的类型。 */
    @SerializedName("type")
    private String type = "";

    /** 发射器 WeaponUnit 部件 ID 列表，无单位，默认空列表；仅作为发射位置与动画锚点，列表为空时系统禁用，null 按空列表处理。 */
    @SerializedName("launcher_parts")
    private List<String> launcherParts = new ArrayList<>();

    /** 子系统弹药容量，单位枚，默认 0，读取时最小为 0；只有正容量且配置发射器部件时启用。 */
    @SerializedName("total")
    private int total = 0;

    /** 每轮发射数量，单位枚，默认 4，读取时最小为 1；子系统启用并执行发射轮次时生效。 */
    @SerializedName("per_round")
    private int perRound = 4;

    /** 一次触发最多执行的发射轮数，无单位，默认 8，读取时最小为 1；可用弹药不足时提前结束。 */
    @SerializedName("burst_rounds")
    private int burstRounds = 8;

    /** 相邻发射轮的间隔，单位 Tick，默认 4，读取时最小为 1；连续发射多轮时生效。 */
    @SerializedName("launch_interval_tick")
    private int launchIntervalTick = 4;

    /** 装填到满容量所需时间，单位 Tick，默认 200，读取时最小为 1；子系统装填阶段生效。 */
    @SerializedName("reload_tick")
    private int reloadTick = 200;

    /** 热焰弹或箔条实体参数对象，无单位，默认使用完整默认对象；仅 FLARE/CHAFF 发射生效，null 回退默认对象。 */
    @SerializedName("decoy")
    private RVP_CountermeasureDecoyData decoy = new RVP_CountermeasureDecoyData();

    /** 烟雾弹实体参数对象，无单位，默认使用完整默认对象；仅 SMOKE 发射生效，null 回退默认对象。 */
    @SerializedName("smoke")
    private RVP_CountermeasureSmokeData smoke = new RVP_CountermeasureSmokeData();

    /** 目标周围统计箔条的半径，单位格，默认 8；仅 CHAFF 雷达干扰判定生效，负值按 0，非有限值回退默认值。 */
    @SerializedName("radar_jam_radius")
    private float radarJamRadius = 8F;

    /** 触发雷达脱锁所需的周围箔条数量，单位枚，默认 3，读取时最小为 1；仅 CHAFF 生效。 */
    @SerializedName("radar_jam_count")
    private int radarJamCount = 3;

    /** 雷达脱锁后禁止重新选中或锁定该目标的时间，单位 Tick，默认 60，读取时最小为 1；仅 CHAFF 生效，仍可被扫描。 */
    @SerializedName("radar_jam_cooldown_tick")
    private int radarJamCooldownTick = 60;

    /** 关联的 COUNTERMEASURE 模块骨名列表，无单位，默认空列表（不联动）；非空时相关模块全部损坏后禁用抛洒，null 按空列表处理。 */
    @SerializedName("bone_modules")
    private List<String> boneModules = new ArrayList<>();

    /** 允许使用此系统的座位索引列表，无单位，默认空列表（仅座位 0）；非空时只允许列出的座位，0 为驾驶位，客户端显示与服务端操作均按此限制。 */
    @SerializedName("allowed_seat_indexes")
    private List<Integer> allowedSeatIndexes = new ArrayList<>();

    public String getRawType() {
        return type;
    }

    /** 解析类型；非法时回退到调用方提供的默认类型。 */
    public RVP_EnumCountermeasureType resolveType(RVP_EnumCountermeasureType fallback) {
        RVP_EnumCountermeasureType parsed = RVP_EnumCountermeasureType.byName(type);
        return parsed != null ? parsed : fallback;
    }

    public List<String> getLauncherParts() {
        return launcherParts == null ? List.of() : List.copyOf(launcherParts);
    }

    public int getTotal() {
        return Math.max(0, total);
    }

    public int getPerRound() {
        return Math.max(1, perRound);
    }

    public int getBurstRounds() {
        return Math.max(1, burstRounds);
    }

    public int getLaunchIntervalTick() {
        return Math.max(1, launchIntervalTick);
    }

    public int getReloadTick() {
        return Math.max(1, reloadTick);
    }

    public RVP_CountermeasureDecoyData getDecoy() {
        return decoy == null ? new RVP_CountermeasureDecoyData() : decoy;
    }

    public RVP_CountermeasureSmokeData getSmokeData() {
        return smoke == null ? new RVP_CountermeasureSmokeData() : smoke;
    }

    public float getRadarJamRadius() {
        return Float.isFinite(radarJamRadius) ? Math.max(0.0F, radarJamRadius) : 8F;
    }

    public int getRadarJamCount() {
        return Math.max(1, radarJamCount);
    }

    public int getRadarJamCooldownTick() {
        return Math.max(1, radarJamCooldownTick);
    }

    public List<String> getBoneModules() {
        return boneModules == null ? List.of() : List.copyOf(boneModules);
    }

    public List<Integer> getAllowedSeatIndexes() {
        return allowedSeatIndexes == null ? List.of() : List.copyOf(allowedSeatIndexes);
    }

    /** 当前座位是否允许使用本系统：未配置 {@code allowed_seat_indexes} 时仅一号位（0）可用。 */
    public boolean isSeatAllowed(int seatIndex) {
        return org.ywzj.rvp.util.RVP_SeatAccessHelper.isSeatAllowed(getAllowedSeatIndexes(), seatIndex);
    }

    /** 系统是否启用：总数为正且至少有一个发射装置部件。 */
    public boolean isEnabled() {
        return total > 0 && !getLauncherParts().isEmpty();
    }
}
