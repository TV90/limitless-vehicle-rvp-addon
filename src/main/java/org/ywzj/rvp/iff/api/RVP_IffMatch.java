package org.ywzj.rvp.iff.api;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.UUID;

/** 当前世界的一次只读对局视图。只在服务器主线程内使用，不跨刻保存。 */
public interface RVP_IffMatch {
    UUID matchId();

    /** 无归属时也返回当前对局的未知身份。 */
    RVP_IffIdentity identityOf(Entity entity);

    default boolean canShareMarks(ServerPlayer viewer) {
        // 每次发包前核对当前部署状态。
        return identityOf(viewer).canShareMarks();
    }

    /** 跨局残留对象即使仍有旧标记也不得发给新局；本局未知对象仍可按有效情报授权。 */
    default boolean allowsContact(Entity target) {
        return true;
    }

    /** 派生对象能否沿用该玩家已获得的时限内情报。 */
    default boolean inheritedVisibility(ServerPlayer viewer, Entity target) {
        return false;
    }
}
