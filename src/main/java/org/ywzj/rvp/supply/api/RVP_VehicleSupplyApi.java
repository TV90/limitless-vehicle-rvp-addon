package org.ywzj.rvp.supply.api;

import com.mojang.logging.LogUtils;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.Objects;

/** 服务端载具补给许可。外部玩法只判断本刻资格，库存和计时始终由 RVP 管理。 */
public final class RVP_VehicleSupplyApi {
    /** 已接入补给许可的资源类别。 */
    public enum Type {
        /** 整车共享的 APS 余量。 */
        APS
    }

    /** 本次查询对原有补给逻辑的约束。 */
    public enum Result {
        /** 当前资源不受外部规则管理。 */
        PASS,
        /** 具备本刻补给资格。 */
        ALLOW,
        /** 本刻暂停，保留已有进度。 */
        DENY
    }

    /** 可同步给 HUD 的公开状态，不携带阵营、据点或人员信息。 */
    public enum Reason {
        /** 正常补充或无需补充。 */
        NONE,
        /** 未处于己方有效补给区域内。 */
        OUTSIDE,
        /** 所在己方据点正受争夺。 */
        CONTESTED,
        /** 暂时无法确认资格或不公开具体原因。 */
        UNAVAILABLE
    }

    /**
     * @param result 本刻补给许可
     * @param reason 拒绝时的公开原因，放行时必须为 NONE
     */
    public record Decision(Result result, Reason reason) {
        public Decision {
            Objects.requireNonNull(result);
            Objects.requireNonNull(reason);
            if ((result == Result.DENY) == (reason == Reason.NONE)) {
                throw new IllegalArgumentException("补给许可与暂停原因不一致");
            }
        }
    }

    /** 不接管该资源。 */
    public static final Decision PASS = new Decision(Result.PASS, Reason.NONE);
    /** 允许本刻补给。 */
    public static final Decision ALLOW = new Decision(Result.ALLOW, Reason.NONE);
    /** 暂停且不披露原因。 */
    public static final Decision DENY = new Decision(Result.DENY, Reason.UNAVAILABLE);
    /** 缺少合格区域。 */
    public static final Decision OUTSIDE = new Decision(Result.DENY, Reason.OUTSIDE);
    /** 己方据点受争夺。 */
    public static final Decision CONTESTED = new Decision(Result.DENY, Reason.CONTESTED);

    @FunctionalInterface
    public interface Provider {
        /** 在服务端主线程按实际载具和当前对局查询，不跨刻复用授权。 */
        Decision query(AbstractVehicle vehicle, Type type);
    }

    /** 由玩法模组在初始化时注册，独立运行时为空。 */
    private static volatile Provider provider;
    /** 查询异常限频日志的下一次输出时间，单位纳秒。 */
    private static long nextWarning;

    private RVP_VehicleSupplyApi() {}

    public static synchronized void register(Provider value) {
        if (provider != null) throw new IllegalStateException("载具补给提供器已注册");
        provider = Objects.requireNonNull(value);
    }

    /** 只允许原注册者撤销，避免其他生命周期的清理误删当前提供器。 */
    public static synchronized void unregister(Provider value) {
        if (provider == value) provider = null;
    }

    public static Decision query(AbstractVehicle vehicle, Type type) {
        Provider current = provider;
        if (current == null) return PASS;
        try {
            // 只有提供器明确返回 PASS 才能放弃管理，缺失结果同查询异常处理。
            return Objects.requireNonNull(current.query(vehicle, type));
        } catch (RuntimeException | LinkageError error) {
            long now = System.nanoTime();
            if (nextWarning == 0 || now - nextWarning >= 0) {
                nextWarning = now + 30_000_000_000L;
                LogUtils.getLogger().warn("载具补给资格查询失败，已暂停本刻补给", error);
            }
            return DENY;
        }
    }
}
