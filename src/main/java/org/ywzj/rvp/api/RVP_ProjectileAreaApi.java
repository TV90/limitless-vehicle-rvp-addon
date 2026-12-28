package org.ywzj.rvp.api;

import com.mojang.logging.LogUtils;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * 外部模组的服务端航空区域接口。RVP 负责弹体生命周期，区域形状、维度及对局状态由接入方决定。
 * 未注册时保留原有飞行行为。火力支援吊舱的投送弹及其后代不参与区域判定。
 */
public final class RVP_ProjectileAreaApi {
    /** 同一进程只允许一个区域判定提供器，跨存档时由提供器按传入世界取得当前对局。 */
    private static volatile Provider provider;
    /** 回调出错时限频打印，避免机炮齐射刷满日志。 */
    private static long lastFailureNanos;

    private RVP_ProjectileAreaApi() {}

    @FunctionalInterface
    public interface Provider {
        /**
         * 整个闭线段都允许飞行时返回 true。坐标单位为格，起终点相同表示单点检查。
         * 服务端主线程也会试探未来几刻的预加载路径，必须无副作用，禁止读取或加载区块。
         * 不受管理的维度、未开始的对局应返回 true。
         */
        boolean allows(ServerLevel level, Vec3 from, Vec3 to);
    }

    /** 在模组初始化时注册一次。重复注册报错，防止别的模组意外覆盖当前规则。 */
    public static synchronized void registerProvider(Provider value) {
        Objects.requireNonNull(value, "provider");
        if (provider != null) throw new IllegalStateException("RVP 弹药航空区域提供器已注册");
        provider = value;
    }

    /** 按对象身份解绑，过期的调用者不能撤销新规则。 */
    public static synchronized boolean unregisterProvider(Provider value) {
        if (value == null || provider != value) return false;
        provider = null;
        return true;
    }

    /** 供飞行热路径跳过未接入时的坐标计算。 */
    public static boolean hasProvider() {
        return provider != null;
    }

    /** 单次规则查询。提供器异常时放行并限频告警，避免集成故障导致全服弹药误爆。 */
    public static boolean allows(ServerLevel level, Vec3 from, Vec3 to) {
        Provider active = provider;
        if (active == null) return true;
        try {
            return active.allows(level, from, to);
        } catch (RuntimeException | LinkageError ex) {
            long now = System.nanoTime();
            if (lastFailureNanos == 0 || now - lastFailureNanos >= TimeUnit.SECONDS.toNanos(30)) {
                lastFailureNanos = now;
                LogUtils.getLogger().warn("RVP 弹药航空区域判定失败，本次放行", ex);
            }
            return true;
        }
    }

    /**
     * 接入方也可在服务端主线程直接销毁指定弹体。仅首次实际移除返回 true。
     * 只发送自爆声光，不结算战斗部、触发子母弹或生成区块。调用者无需持有 RVP 内部类型。
     */
    public static boolean selfDestruct(Entity entity) {
        if (!(entity instanceof RVP_BaseBullet bullet) || !(bullet.level() instanceof ServerLevel level)
                || !level.getServer().isSameThread() || !bullet.isAlive() || bullet.isPodFireSupport()) {
            return false;
        }
        Vec3 pos = bullet.position();
        // 复用弹体 remove 链注销数据链、路径请求及虚拟记录；避免走正常引信导致二次布撒。
        bullet.discard();
        if (level.players().isEmpty()) return true;
        // 只向附近玩家发送表现包，虚拟巡航也无需恢复实体或查询落点区块。
        level.sendParticles(ParticleTypes.EXPLOSION, pos.x, pos.y, pos.z, 1, 0, 0, 0, 0);
        level.playSound(null, pos.x, pos.y, pos.z, SoundEvents.GENERIC_EXPLODE, SoundSource.NEUTRAL, 0.8F, 1.15F);
        return true;
    }
}
