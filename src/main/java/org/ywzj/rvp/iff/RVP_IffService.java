package org.ywzj.rvp.iff;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.iff.api.RVP_IffIdentity;
import org.ywzj.rvp.targeting.RVP_MarkedTargetManager;

/** 保持观察者个人身份与整车控制方独立，普通乘客不能替车辆改变阵营。 */
public final class RVP_IffService {
    private RVP_IffService() {}

    public static @Nullable RVP_EnumIffRelation managedRelation(@Nullable Entity observer, @Nullable Entity target) {
        if (!RVP_IffApi.hasProvider()) return null;
        Entity anchor = observer != null ? observer : target;
        if (anchor == null || anchor.level() == null) return null;
        if (anchor.level().isClientSide()) {
            // 客户端只读本地快照，不能回查集成服务器的世界。
            return RVP_ClientActionsAccess.managedRelation(observer, target);
        }
        if (!(anchor.level() instanceof ServerLevel level)) return null;
        // 只对服务端活动对局接管。
        var match = RVP_IffApi.findMatch(level);
        if (match == null) return null;
        if (observer == null || target == null || target.level() != level) return RVP_EnumIffRelation.UNKNOWN;
        // 用同一视图防止同名阵营跨局互认。
        return relation(observer, RVP_IffApi.identityOf(match, observer), target, RVP_IffApi.identityOf(match, target));
    }

    public static RVP_EnumIffRelation relation(Entity observer, RVP_IffIdentity viewer, Entity target, RVP_IffIdentity subject) {
        // 只在归属一致时把本人所在车辆作为 OWN，乘客个人资格始终单独判断。
        return viewer.relationTo(subject, observer.getUUID(),
                observer == target || RVP_MarkedTargetManager.markerTarget(observer) == target);
    }
}
