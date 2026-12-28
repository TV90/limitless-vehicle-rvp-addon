package org.ywzj.rvp.entity.projectile;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.api.RVP_ProjectileAreaApi;

/** 只裁剪区块预取窗口，绝不因远端预测点越界而提前销毁当前弹体。 */
final class RVP_ProjectileAreaPath {
    private RVP_ProjectileAreaPath() {}

    /** 从最远端向内找整段获准的最大刻数，远离边界时只需一次查询。 */
    static int allowedTicks(ServerLevel level, Vec3 start, Vec3 motion, int horizon) {
        for (int ticks = horizon; ticks > 0; ticks--) {
            // 交给区域提供器判定完整线段，支持非凸区域和多个不相连的空域。
            if (RVP_ProjectileAreaApi.allows(level, start, start.add(motion.scale(ticks)))) return ticks;
        }
        return 0;
    }
}
