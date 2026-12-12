package org.ywzj.rvp.iff.api;

import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * 一次查询取得的身份，只在服务端使用。
 * @param matchId 对局标识，跨对局的同名阵营不能互认
 * @param faction 本局阵营标识，空串表示未知
 * @param ownerId 历史来源已确认的本人，可空
 * @param canShareMarks 是否具有当前部署的标记读写资格
 */
public record RVP_IffIdentity(UUID matchId, String faction, @Nullable UUID ownerId, boolean canShareMarks) {
    public RVP_IffIdentity {
        Objects.requireNonNull(matchId);
        if (faction == null || faction.isBlank()) {
            faction = "";
            ownerId = null;
            canShareMarks = false;
        }
    }

    public boolean known() {
        return !faction.isEmpty();
    }

    /** 未知和跨局优先于所有权，防止换边后继承旧方权限。 */
    public RVP_EnumIffRelation relationTo(RVP_IffIdentity target, UUID viewer, boolean self) {
        if (!known() || !target.known() || !matchId.equals(target.matchId)) return RVP_EnumIffRelation.UNKNOWN;
        if (!faction.equals(target.faction)) return RVP_EnumIffRelation.HOSTILE;
        return self || viewer != null && viewer.equals(target.ownerId)
                ? RVP_EnumIffRelation.OWN : RVP_EnumIffRelation.FRIENDLY;
    }
}
