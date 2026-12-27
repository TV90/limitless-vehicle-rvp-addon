package org.ywzj.rvp.gametest;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.iff.api.RVP_IffIdentity;
import org.ywzj.rvp.iff.api.RVP_IffMatch;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

/** 仅在 GameTest 主线程的同步 try 范围内提供身份，不跨刻接管其它场景。 */
final class RVP_TestIff implements RVP_IffMatch, AutoCloseable {
    /** 只在测试用例同步执行期间有值。 */
    private static RVP_TestIff active;
    /** 每次测试使用独立对局号。 */
    private final UUID match = UUID.randomUUID();
    /** 按实体实例存储，避免复用旧编号。 */
    private final Map<Entity, RVP_IffIdentity> identities = new IdentityHashMap<>();
    /** 模拟保留了旧局身份的对象。 */
    private Entity expired;
    /** 测试归属的真实服务端世界。 */
    private ServerLevel level;

    static {
        // 测试服务器只注册一次，离开测试作用域后恢复独立世界语义。
        RVP_IffApi.registerProvider(world -> active != null && active.level == world ? active : null);
    }

    RVP_TestIff() {
        if (active != null) throw new IllegalStateException("同一线程不能同时模拟两局");
        active = this;
    }

    void assign(Entity entity, String faction) {
        // 模拟存活已部署玩家。
        assign(entity, faction, entity instanceof ServerPlayer);
    }

    void assign(Entity entity, String faction, boolean deployed) {
        if (level == null) level = (ServerLevel) entity.level();
        if (level != entity.level()) throw new IllegalArgumentException("测试实体不在同一世界");
        identities.put(entity, new RVP_IffIdentity(match, faction, null, deployed));
    }

    /** 模拟对局保存的弹药历史归属，只有射手本人可查看制导点。 */
    void assignShot(Entity shot, ServerPlayer shooter) {
        identities.put(shot, new RVP_IffIdentity(match, identityOf(shooter).faction(), shooter.getUUID(), false));
    }

    void expire(Entity entity) {
        // 保留同一编号和已有标记，只改变来源有效性。
        assign(entity, "");
        expired = entity;
    }

    public boolean allowsContact(Entity target) {
        return target != expired;
    }

    public UUID matchId() { return match; }

    public RVP_IffIdentity identityOf(Entity entity) {
        return identities.getOrDefault(entity, new RVP_IffIdentity(match, "", null, false));
    }

    public void close() {
        active = null;
        identities.clear();
        level = null;
    }
}
