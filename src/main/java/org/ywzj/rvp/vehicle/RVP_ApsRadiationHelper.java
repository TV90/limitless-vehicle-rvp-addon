package org.ywzj.rvp.vehicle;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.countermeasure.RVP_JammingRuntime;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * APS 作为反辐射导弹弱辐射源的共享判定（服务端导弹/炮手与客户端 ARM HUD 共用）。
 *
 * <p>规则（全部硬编码，不新增数据参数）：</p>
 * <ul>
 *   <li>APS 必须开启且至少有一个完好探测器（相关骨块 APS 模块未失效），关闭则不对外辐射；</li>
 *   <li>反辐射导引头锁定 APS 的距离 = 20 × APS 探测半径，且辐射源须位于导引头视场内；</li>
 *   <li>反辐射导弹运载机（发射平台/载机）必须位于某个完好 APS 探测器的探测锥角与探测距离内，
 *       受损探测器对应扇区不再覆盖，除非相邻完好探测器的探测范围交叉覆盖该方向；</li>
 *   <li>APS 辐射较弱：同目标有开机完好雷达时只保留雷达辐射源；视场内出现常规雷达源时导引头优先攻击常规雷达。</li>
 * </ul>
 */
public final class RVP_ApsRadiationHelper {

    /** APS 伪辐射源使用的导引头索引：区别于真实雷达索引（>=0）与主动 ECM 伪脉冲（-1）。 */
    public static final int EMITTER_INDEX = -2;

    /** 反辐射导引头锁定 APS 的距离倍率：20 倍 APS 探测半径。 */
    public static final double LOCK_DISTANCE_MULTIPLIER = 20.0;

    /** 反辐射导引头显示的 APS 辐射源名称。 */
    public static final String DISPLAY_NAME = "APS";

    private RVP_ApsRadiationHelper() {
    }

    /** 是否为 APS 伪辐射源索引。 */
    public static boolean isEmitterIndex(int radarIndex) {
        return radarIndex == EMITTER_INDEX;
    }

    /**
     * 载具是否拥有开机且完好的常规雷达。
     *
     * @param radarModuleActive 雷达骨模块存活判定（服务端/客户端分别传入各自侧表）
     */
    public static boolean hasWorkingRadarOn(AbstractVehicle vehicle, Predicate<String> radarModuleActive) {
        if (vehicle == null) {
            return false;
        }
        for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
            if (partUnit instanceof RadarUnit radar && radar.isOn() && radarModuleActive.test(radar.getId())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 搜索指定 APS 探测器中当前可对外辐射的完好扇区。
     *
     * @param devices         该载具全部启用的 APS 探测器配置（骨块名 → 配置）
     * @param apsModuleActive 骨块 APS 模块存活判定（服务端/客户端分别传入各自侧表）
     * @param originProvider  骨块探测原点解析
     * @param facingProvider  骨块探测扇区前向解析
     * @param carrierCenter   反辐射导弹运载机中心位置
     * @return 命中的骨块名；无任何完好探测器同时满足条件时返回 null
     */
    public static @Nullable String findVisibleModule(
            @Nullable Map<String, BoneApsConfig> devices,
            Predicate<String> apsModuleActive,
            Function<String, Vec3> originProvider,
            BiFunction<String, BoneApsConfig, Vec3> facingProvider,
            @Nullable Vec3 carrierCenter,
            @Nullable Vec3 seekerPos,
            @Nullable Vec3 seekerLook,
            float seekerFov,
            float seekRange) {
        if (devices == null || devices.isEmpty() || carrierCenter == null || seekerPos == null || seekerLook == null) {
            return null;
        }
        // 按骨块名排序保证重叠扇区场景下命中结果稳定，不随 HashMap 遍历顺序抖动。
        List<String> bones = new ArrayList<>(devices.keySet());
        Collections.sort(bones);
        for (String bone : bones) {
            BoneApsConfig cfg = devices.get(bone);
            if (cfg == null || !cfg.isEnabled() || !apsModuleActive.test(bone)) {
                continue;
            }
            Vec3 origin = originProvider.apply(bone);
            Vec3 facing = facingProvider.apply(bone, cfg);
            // 运载机方向须落在该完好探测器的扇区角度内；距离由下方 20× 探测半径锁定包线约束。
            if (!sectorCoversCarrier(cfg, facing, origin, carrierCenter)) {
                continue;
            }
            if (!withinLockEnvelope(origin, seekerPos, seekerLook, seekerFov, seekRange, cfg.detectRadius())) {
                continue;
            }
            return bone;
        }
        return null;
    }

    /**
     * 解析某目标载具当前对指定反辐射载具可见的 APS 辐射源。
     *
     * @param target          携带 APS 的目标载具
     * @param devices         目标载具 APS 探测器配置
     * @param apsModuleActive 目标载具骨块 APS 模块存活判定
     * @param carrier         反辐射导弹运载机（发射载具）
     * @return 辐射源（骨块名 + 世界位置）；不可见返回 null
     */
    public static @Nullable ApsRadiationSource resolveVisibleEmitter(
            @Nullable AbstractVehicle target,
            @Nullable Map<String, BoneApsConfig> devices,
            Predicate<String> apsModuleActive,
            @Nullable AbstractVehicle carrier,
            Vec3 seekerPos,
            Vec3 seekerLook,
            float seekerFov,
            float seekRange) {
        if (target == null || target.isRemoved() || target.isDestroyed()
                || carrier == null || carrier.isRemoved()
                || devices == null || devices.isEmpty()) {
            return null;
        }
        Vec3 carrierCenter = carrier.getBoundingBox().getCenter();
        String bone = findVisibleModule(devices, apsModuleActive,
                // 调用 APS 运行时原点解析：与 APS 拦截探测使用同一传感器原点。
                b -> RVP_ApsRuntimeManager.moduleOrigin(target, b),
                // 调用干扰机扇区几何：与 APS 拦截扇区同源解析 facing_part + facing_yaw 水平前向。
                (b, cfg) -> RVP_JammingRuntime.resolveHorizontalFacing(
                        target, cfg.facingPart(), cfg.facingYawDeg()),
                carrierCenter, seekerPos, seekerLook, seekerFov, seekRange);
        if (bone == null) {
            return null;
        }
        return new ApsRadiationSource(bone, RVP_ApsRuntimeManager.moduleOrigin(target, bone));
    }

    /**
     * 判定 APS 探测扇区方向是否覆盖反辐射导弹运载机：仅检查锥角/角度覆盖，
     * 不再用 APS 自身探测半径（detectRadius）截断，否则 20× 锁定距离会被压缩到探测半径内。
     * 距离约束统一由 {@link #withinLockEnvelope} 的 20 × detectRadius 包线负责。
     */
    public static boolean sectorCoversCarrier(BoneApsConfig cfg, @Nullable Vec3 facing,
                                              @Nullable Vec3 moduleOrigin, @Nullable Vec3 carrierCenter) {
        if (cfg == null || facing == null || moduleOrigin == null || carrierCenter == null) {
            return false;
        }
        if (facing.lengthSqr() <= 1.0E-8) {
            return false;
        }
        return cfg.coversDirection(facing, carrierCenter.subtract(moduleOrigin));
    }

    /**
     * 判定 APS 辐射源是否位于反辐射导引头锁定包线内：
     * 距离不超过 20 × APS 探测半径（同时受导引头扫描半径限制），且在导引头视场内。
     */
    public static boolean withinLockEnvelope(Vec3 emitterPos, Vec3 seekerPos, Vec3 seekerLook,
                                             float seekerFov, float seekRange, double detectRadius) {
        if (emitterPos == null || seekerPos == null || seekerLook == null
                || !(detectRadius > 0.0) || !Double.isFinite(detectRadius)) {
            return false;
        }
        Vec3 offset = emitterPos.subtract(seekerPos);
        double distanceSqr = offset.lengthSqr();
        double lockDistance = detectRadius * LOCK_DISTANCE_MULTIPLIER;
        if (seekRange > 0f) {
            lockDistance = Math.min(lockDistance, seekRange);
        }
        if (distanceSqr > lockDistance * lockDistance) {
            return false;
        }
        if (distanceSqr <= 1.0E-8) {
            return true;
        }
        if (seekerLook.lengthSqr() <= 1.0E-8) {
            return false;
        }
        // 调用本体角度工具：与 ARM 雷达辐射源视场判定使用同一夹角算法。
        double angle = Math.toDegrees(VectorUtil.angleBetween(seekerLook, offset));
        return angle <= seekerFov;
    }

    /** 命中的 APS 辐射源：骨块名 + 世界坐标位置。 */
    public record ApsRadiationSource(String boneName, Vec3 position) {
    }
}
