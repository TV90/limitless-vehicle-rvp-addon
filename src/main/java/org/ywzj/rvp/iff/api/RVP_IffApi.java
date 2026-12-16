package org.ywzj.rvp.iff.api;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.iff.RVP_DefaultIff;
import org.ywzj.rvp.iff.RVP_IffService;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.Objects;
import java.util.UUID;

/** 服务端唯一的对局接入点。未安装提供器时直接保留独立存档语义。 */
public final class RVP_IffApi {
    /** 启动阶段一次性发布的无状态提供器。 */
    private static volatile RVP_IIffProvider provider;
    /** 查询异常的下次允许日志时间，单位纳秒。 */
    private static long nextWarning;
    /** 权威来源出错时仍处于受管状态，禁止落回原版队伍。 */
    private static final RVP_IffMatch FAILED = new RVP_IffMatch() {
        public UUID matchId() { return new UUID(0, 0); }
        public RVP_IffIdentity identityOf(Entity entity) {
            return new RVP_IffIdentity(matchId(), "", null, false);
        }
    };

    private RVP_IffApi() {}

    /** 客户端首包前仅能获知是否有提供器，不读取服务端世界。 */
    public static boolean hasProvider() {
        return provider != null;
    }

    public static synchronized void registerProvider(RVP_IIffProvider value) {
        if (provider != null) throw new IllegalStateException("对局阵营提供器已注册");
        provider = Objects.requireNonNull(value);
    }

    public static @Nullable RVP_IffMatch findMatch(ServerLevel level) {
        if (provider == null) return null;
        try {
            // 只有明确返回无对局才能使用原版关系。
            return provider.findMatch(level);
        } catch (RuntimeException | LinkageError ex) {
            warn(ex);
            return FAILED;
        }
    }

    /** 局外为 null，未知、过期或跨局一律返回当前局的空身份。 */
    public static @Nullable RVP_IffIdentity identityOf(Entity entity) {
        if (entity == null || !(entity.level() instanceof ServerLevel level)) return null;
        // 按实体真实所在世界选择对局。
        return identityOf(findMatch(level), entity);
    }

    public static @Nullable RVP_IffIdentity identityOf(@Nullable RVP_IffMatch match, Entity entity) {
        if (match == null) return null;
        try {
            // 拒绝提供器返回的其它对局身份。
            RVP_IffIdentity id = match.identityOf(entity);
            if (id != null && match.matchId().equals(id.matchId())) return id;
            return new RVP_IffIdentity(match.matchId(), "", null, false);
        } catch (RuntimeException | LinkageError ex) {
            warn(ex);
            return FAILED.identityOf(entity);
        }
    }

    /** 仅独立环境返回 null，让各功能保留已有的独立玩法。 */
    public static @Nullable RVP_EnumIffRelation managedRelation(@Nullable Entity observer, @Nullable Entity target) {
        // 统一处理服务端世界和对局边界。
        return RVP_IffService.managedRelation(observer, target);
    }

    /**
     * 主动 ECM 是否可将目标部署式车载无人机判定为可干扰目标。
     * 对局内优先使用已注册提供器的同局身份关系，局外走 RVP 独立队伍/炮手阵营规则，
     * 与主动 ECM 运行时使用完全相同的判定（供 BFMC 等接入方复用）。
     */
    public static boolean canActiveEcmJamUav(@Nullable AbstractVehicle ecmVehicle, @Nullable Entity operator,
                                             @Nullable AbstractVehicle uav) {
        return org.ywzj.rvp.ecm.RVP_UavJamIff.canJam(ecmVehicle, operator, uav);
    }

    /**
     * 反辐射导弹（ARM）是否可将该辐射源载具判定为可锁定/制导目标。
     * 与 ARM HUD 预选、发射校验和飞行制导使用完全相同的判定：对局内仅已确认敌方
     * {@link RVP_EnumIffRelation#HOSTILE} 可攻击；局外排除本人/本车/友方，保留未知与中立。
     * 供 BFMC 等接入方复用，不需要修改 RVP 内部实现。
     *
     * @param observer       观察者（弹体/发射载具/操作者）
     * @param emitterVehicle 辐射源所在载具
     */
    public static boolean canAntiRadiationTarget(@Nullable Entity observer, @Nullable AbstractVehicle emitterVehicle) {
        return org.ywzj.rvp.weapon.RVP_ArmIff.allowsTarget(observer, emitterVehicle);
    }

    /**
     * 反辐射导弹（ARM）目标判定重载，显式指定发射载具用于局外友方关系回退。
     *
     * @param observer       观察者（弹体/操作者；为空时使用发射载具）
     * @param shooterVehicle 发射平台载具
     * @param emitterVehicle 辐射源所在载具
     */
    public static boolean canAntiRadiationTarget(@Nullable Entity observer, @Nullable AbstractVehicle shooterVehicle,
                                                 @Nullable AbstractVehicle emitterVehicle) {
        return org.ywzj.rvp.weapon.RVP_ArmIff.allowsTarget(observer, shooterVehicle, emitterVehicle);
    }

    public static RVP_EnumIffRelation relation(Entity observer, Entity target) {
        if (observer == null || target == null || observer.level() != target.level()) return RVP_EnumIffRelation.UNKNOWN;
        // 先查询对局身份，局外才解释原版队伍。
        var result = managedRelation(observer, target);
        return result != null ? result : RVP_DefaultIff.relation(observer, target);
    }

    /** 独立世界保留旧范围，提供器异常或跨局身份不允许被标记和发现权限覆盖。 */
    public static boolean allowsContact(@Nullable RVP_IffMatch match, Entity target) {
        if (match == null) return true;
        try {
            // 同名阵营不能为失效的历史实体恢复权限。
            return match != FAILED && match.allowsContact(target);
        } catch (RuntimeException | LinkageError error) {
            warn(error);
            return false;
        }
    }

    public static boolean blocksModuleDamage(AbstractVehicle vehicle, @Nullable DamageSource source,
                                             @Nullable Entity direct, @Nullable Entity shooter) {
        if (provider == null || vehicle == null || !(vehicle.level() instanceof ServerLevel)) return false;
        try {
            // 交由事件原始归属方判断友伤、跨局与重新部署保护。
            return provider.blocksModuleDamage(vehicle, source, direct, shooter);
        } catch (RuntimeException | LinkageError ex) {
            warn(ex);
            return true;
        }
    }

    public static void warn(Throwable error) {
        long now = System.nanoTime();
        if (nextWarning == 0 || now - nextWarning >= 0) {
            nextWarning = now + 30_000_000_000L;
            LogUtils.getLogger().warn("对局阵营查询失败，已拒绝相关授权", error);
        }
    }
}
