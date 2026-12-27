package org.ywzj.rvp.client.particle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

import java.lang.ref.WeakReference;

import static org.ywzj.rvp.client.particle.RVP_ParticleLoad.Kind;

/** 只在客户端粒子创建处计费，独立于弹体绘制和超视距目标选择。 */
public final class RVP_ClientParticleBudget {
    /** 原始采样对照开关，需重启客户端。 */
    private static final boolean DISABLED = Boolean.getBoolean("ywzj_rvp.disableParticleBudget");
    /** 避免跨世界保留计数，同时不持有已退出世界的强引用。 */
    private static WeakReference<ClientLevel> world = new WeakReference<>(null);
    /** 每次更换世界清掉短期负载。 */
    private static RVP_ParticleLoad load = new RVP_ParticleLoad();

    private RVP_ClientParticleBudget() {}

    private static double distanceSq(ClientLevel level, double x, double y, double z) {
        if (world.get() != level) {
            world = new WeakReference<>(level);
            load = new RVP_ParticleLoad();
        }
        Minecraft mc = Minecraft.getInstance();
        // 以相机衡量投影大小，兼容吊舱、制导画面和第三人称。
        load.advance(level.getGameTime(), mc.getFps());
        return mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(x, y, z);
    }

    /** 在插值循环之前确定采样数，避免先生成位置、随机数或粒子再丢弃。 */
    public static int trail(int id, Vec3 position, ParticleOptions type, boolean custom, int count) {
        ClientLevel level = Minecraft.getInstance().level;
        if (DISABLED || level == null) return count;
        double distance = distanceSq(level, position.x, position.y, position.z);
        Kind kind = custom ? Kind.ENGINE : type == ParticleTypes.FLAME ? Kind.FLAME : Kind.SMOKE;
        return load.take(kind, count, distance, id);
    }

    /** 贴地烟浪寿命较长，单独分配，避免发射阶段占满空中尾迹。 */
    public static boolean wash(ClientLevel level, double x, double y, double z) {
        if (DISABLED) return true;
        double distance = distanceSq(level, x, y, z);
        return load.point(Kind.WASH, distance);
    }

    /** 保留独立的载具受击火花额度，避免弹道和残骸占满。 */
    public static int vehicleHit(ClientLevel level, Vec3 pos, int count) {
        if (DISABLED) return count;
        double distance = distanceSq(level, pos.x, pos.y, pos.z);
        return load.take(Kind.IMPACT, count, distance, pos.hashCode());
    }

    /** 原版粒子包通过 Provider 逐颗进入，在构造散射向量前筛选。 */
    static boolean impact(ClientLevel level, double x, double y, double z) {
        if (DISABLED) return true;
        double distance = distanceSq(level, x, y, z);
        return load.point(Kind.HIT, distance);
    }

    /** 车顶火柱分层与火星独立计数，保留单辆车的全部喷口和高度。 */
    static boolean roof(ClientLevel level, Vec3 origin) {
        if (DISABLED) return true;
        double distance = distanceSq(level, origin.x, origin.y, origin.z);
        return load.point(Kind.ROOF, distance);
    }

    /** 殉爆散射火星的独立额度，不占用火柱、炮口烟和声音。 */
    static boolean cookoff(ClientLevel level, Vec3 origin) {
        if (DISABLED) return true;
        double distance = distanceSq(level, origin.x, origin.y, origin.z);
        return load.point(Kind.COOKOFF, distance);
    }
}
