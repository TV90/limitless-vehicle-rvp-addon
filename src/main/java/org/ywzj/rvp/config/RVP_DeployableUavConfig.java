package org.ywzj.rvp.config;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 母车可部署 UAV 的配置。盘旋参数已移至 {@link RVP_LoiterConfig}（通用），
 * 本类仅保留 {@code autoLoiterOnSwitchBack} 作为固定翼 UAV 切回母车时的触发开关。
 * 旋翼部署实例无人驾驶时直接使用本体悬停，不受盘旋开关影响。
 *
 * <p>{@code initialSpeed} 为释放时赋予子载具的初速度（blocks/tick），
 * 方向沿子载具生成朝向（spawnYaw）的水平前进方向。不填或 ≤0 时不赋予初速度。</p>
 *
 * <p>{@code allowedSeatIndexes} 为允许部署无人机的母车座位索引列表；
 * 留空（默认）表示仅驾驶位（座位 0）可部署。</p>
 *
 * @param enabled 是否启用该辅助载具候选
 * @param vehicleId 子载具数据 ID
 * @param role 联动角色标记
 * @param spawnOffset 相对母车的生成偏移（格）
 * @param spawnYawMode 生成朝向策略（parent/operator_look）
 * @param singleInstance 是否限制为单个活动子机（当前候选系统强制 true）
 * @param allowControlSwitch 是否允许切换控制到子机
 * @param autoLinkDatalink 是否自动连接母子数据链
 * @param radarShareDirection 雷达航迹传输方向，默认子车向母车提供探测信息，按每次实际部署保存
 * @param autoCiws 可选的子车自动近防设置，空值不启用
 * @param redeployCooldownTick 终结开始时启动的冷却长度（tick）
 * @param autoLoiterOnSwitchBack 固定翼切回母车时是否触发盘旋；旋翼/地面载具不使用
 * @param initialSpeed 释放初速度（blocks/tick，≤0不赋予）
 * @param signalRange 信号范围（格，≤0表示无限）
 * @param allowedSeatIndexes 允许部署的座位索引，空列表表示驾驶位
 * @param maxDeployments 每台母车跨候选共享的累计成功释放次数上限，非正数不限
 * @param destroyParentOnLastLoss 已用完次数且最后一台辅助载具确实被摧毁后，母车一并判毁
 */
public record RVP_DeployableUavConfig(
        boolean enabled,
        ResourceLocation vehicleId,
        String role,
        Vec3 spawnOffset,
        String spawnYawMode,
        boolean singleInstance,
        boolean allowControlSwitch,
        boolean autoLinkDatalink,
        int redeployCooldownTick,
        boolean autoLoiterOnSwitchBack,
        float initialSpeed,
        double signalRange,
        List<Integer> allowedSeatIndexes,
        int maxDeployments,
        boolean destroyParentOnLastLoss,
        RadarShareDirection radarShareDirection,
        RVP_DeployableCiwsConfig autoCiws
) {
    /** 兼容只指定雷达方向的候选。 */
    public RVP_DeployableUavConfig(boolean enabled, ResourceLocation vehicleId, String role, Vec3 spawnOffset,
                                   String spawnYawMode, boolean singleInstance, boolean allowControlSwitch,
                                   boolean autoLinkDatalink, int redeployCooldownTick, boolean autoLoiterOnSwitchBack,
                                   float initialSpeed, double signalRange, List<Integer> allowedSeatIndexes,
                                   int maxDeployments, boolean destroyParentOnLastLoss,
                                   RadarShareDirection radarShareDirection) {
        this(enabled, vehicleId, role, spawnOffset, spawnYawMode, singleInstance, allowControlSwitch,
                autoLinkDatalink, redeployCooldownTick, autoLoiterOnSwitchBack, initialSpeed, signalRange,
                allowedSeatIndexes, maxDeployments, destroyParentOnLastLoss, radarShareDirection, null);
    }

    /** 箭头含义为雷达来源到接收者。只控制本对母子车的雷达，不改变座位与火控归属。 */
    public enum RadarShareDirection {
        CHILD_TO_PARENT, PARENT_TO_CHILD, BIDIRECTIONAL;

        /** 旧配置、旧存档和未知值都不能隐式开放母车航迹。 */
        public static RadarShareDirection parse(String id) {
            return switch (id.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "parent_to_child" -> PARENT_TO_CHILD;
                case "bidirectional" -> BIDIRECTIONAL;
                default -> CHILD_TO_PARENT;
            };
        }

        /** 序列化使用与载具 JSON 相同的稳定名称。 */
        public String id() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    /** 旧调用方沿用雷达车给发射车提供航迹的方向。 */
    public RVP_DeployableUavConfig(boolean enabled, ResourceLocation vehicleId, String role, Vec3 spawnOffset,
                                   String spawnYawMode, boolean singleInstance, boolean allowControlSwitch,
                                   boolean autoLinkDatalink, int redeployCooldownTick, boolean autoLoiterOnSwitchBack,
                                   float initialSpeed, double signalRange, List<Integer> allowedSeatIndexes,
                                   int maxDeployments, boolean destroyParentOnLastLoss) {
        this(enabled, vehicleId, role, spawnOffset, spawnYawMode, singleInstance, allowControlSwitch,
                autoLinkDatalink, redeployCooldownTick, autoLoiterOnSwitchBack, initialSpeed, signalRange,
                allowedSeatIndexes, maxDeployments, destroyParentOnLastLoss, RadarShareDirection.CHILD_TO_PARENT);
    }

    /** 只有数据链开启且方向允许时才提供本车雷达航迹。 */
    public boolean sharesRadarToParent() {
        return autoLinkDatalink && radarShareDirection != RadarShareDirection.PARENT_TO_CHILD;
    }

    /** 母车的雷达数据需要显式授权，旧配置不自动提供。 */
    public boolean sharesRadarToChild() {
        return autoLinkDatalink && (radarShareDirection == RadarShareDirection.PARENT_TO_CHILD
                || radarShareDirection == RadarShareDirection.BIDIRECTIONAL);
    }

    /** 未指定库存策略的调用方沿用无限次、无连带判毁的语义。 */
    public RVP_DeployableUavConfig(boolean enabled, ResourceLocation vehicleId, String role, Vec3 spawnOffset,
                                   String spawnYawMode, boolean singleInstance, boolean allowControlSwitch,
                                   boolean autoLinkDatalink, int redeployCooldownTick, boolean autoLoiterOnSwitchBack,
                                   float initialSpeed, double signalRange, List<Integer> allowedSeatIndexes) {
        this(enabled, vehicleId, role, spawnOffset, spawnYawMode, singleInstance, allowControlSwitch,
                autoLinkDatalink, redeployCooldownTick, autoLoiterOnSwitchBack, initialSpeed, signalRange,
                allowedSeatIndexes, 0, false);
    }

    /** 信号范围默认值（格）：母车与无人机的最大可控距离，超出即失联（2026-10-06 用户定版 2048）。 */
    public static final double DEFAULT_SIGNAL_RANGE = 2048.0;

    public static final RVP_DeployableUavConfig DISABLED = new RVP_DeployableUavConfig(
            false,
            null,
            "none",
            Vec3.ZERO,
            "parent",
            true,
            true,
            true,
            0,
            true,
            0f,
            DEFAULT_SIGNAL_RANGE,
            List.of()
    );

    public boolean isConfigured() {
        return enabled && vehicleId != null;
    }

    /** 信号范围（格）：≤0 视为无限（不检查距离）。 */
    public double effectiveSignalRange() {
        return signalRange <= 0 ? Double.MAX_VALUE : signalRange;
    }

    /** 是否允许在指定座位索引部署无人机：空列表表示仅驾驶位（0）。 */
    public boolean isSeatAllowed(int seatIndex) {
        if (allowedSeatIndexes == null || allowedSeatIndexes.isEmpty()) {
            return seatIndex == 0;
        }
        return allowedSeatIndexes.contains(seatIndex);
    }
}
