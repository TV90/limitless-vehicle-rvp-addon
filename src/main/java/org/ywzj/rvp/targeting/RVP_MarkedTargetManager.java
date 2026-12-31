package org.ywzj.rvp.targeting;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.iff.api.RVP_IffIdentity;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.entity.gunner.ai.profile.RVP_EnumGunnerFaction;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 服务端标记管理器。管理实体标记和方块标记的生命周期。
 * 实体标记通过 S2CTacticalRevealSnapshot 同步；方块标记通过 S2CMarkedBlockSync 同步。
 */
public final class RVP_MarkedTargetManager {

    /** IFF 类型常量 */
    public static final int IFF_FRIENDLY = 0;
    public static final int IFF_HOSTILE = 1;
    public static final int IFF_NEUTRAL = 2;

    /** 按实际服务端维度隔离标记，创建和过期都使用该维度的游戏时间。 */
    private static final Map<ServerLevel, LevelMarks> LEVEL_MARKS = new IdentityHashMap<>();

    private RVP_MarkedTargetManager() {}

    /** 有座位层级时沿乘坐关系找到乘员所在的车体。 */
    public static Entity markerTarget(Entity entity) {
        if (entity instanceof AbstractVehicle) {
            return entity;
        }
        for (Entity mount = entity.getVehicle(); mount != null; mount = mount.getVehicle()) {
            if (mount instanceof AbstractVehicle) {
                return mount;
            }
        }
        return entity;
    }

    /** 局内只认权威身份。局外按驾驶员、乘员及原版队伍辨认。 */
    public static int classifyIff(Player viewer, Entity target) {
        // 已接管但未知的实体不能再从驾驶员和记分板取得正面判定。
        var relation = RVP_IffApi.managedRelation(viewer, target);
        if (relation != null) return switch (relation) {
            case OWN, FRIENDLY -> IFF_FRIENDLY;
            case HOSTILE -> IFF_HOSTILE;
            case UNKNOWN -> IFF_NEUTRAL;
        };
        if (target instanceof AbstractVehicle vehicle) {
            var driver = vehicle.getDriver();
            if (driver != null) {
                return classifyIff(viewer, driver);
            }
            for (Entity passenger : vehicle.getIndirectPassengers()) {
                if (passenger instanceof Player || passenger instanceof GunnerEntity) {
                    return classifyIff(viewer, passenger);
                }
            }
            return IFF_NEUTRAL;
        }
        if (target instanceof GunnerEntity gunner) {
            if (gunner.getProfileFaction() == RVP_EnumGunnerFaction.ENEMY) {
                return IFF_HOSTILE;
            }
            if (gunner.getProfileFaction() == RVP_EnumGunnerFaction.FRIENDLY || gunner.isOwnedBy(viewer)) {
                return IFF_FRIENDLY;
            }
        }
        Team team = target.getTeam();
        if (target == viewer || RVP_EcmIff.areTeamsAllied(viewer.getTeam(), team)) {
            return IFF_FRIENDLY;
        }
        return target instanceof Player || target instanceof Enemy || team != null ? IFF_HOSTILE : IFF_NEUTRAL;
    }

    /** 为本次扫描的实体追加标记，同一共享范围重复标记时更新有效期。 */
    public static void markEntity(ServerPlayer owner, Entity entity, long expireTick, boolean teamShare) {
        markOrRefresh(owner, entity, expireTick, teamShare);
    }

    /** 仅新发现返回本轮标记。局内共享刷新延长时间，保留首位发现者。 */
    public static @Nullable SharedMark markOrRefresh(ServerPlayer owner, Entity entity, long expireTick, boolean teamShare) {
        Entity target = markerTarget(entity);
        // 跨局来源不可借助新的共享标记恢复可见。
        if (target.level() != owner.level() || !RVP_IffApi.allowsContact(RVP_IffApi.findMatch(owner.serverLevel()), target)) return null;
        Audience audience = Audience.from(owner, teamShare);
        if (audience == null) return null;
        LevelMarks marks = LEVEL_MARKS.computeIfAbsent(owner.serverLevel(), level -> new LevelMarks());
        var key = new EntityMarkKey(audience.scope(), target.getUUID());
        var existing = marks.entities.get(key);
        if (teamShare && audience.scope().matchId() != null && existing != null
                && existing.expireTick > owner.serverLevel().getGameTime()) {
            existing.expireTick = Math.max(existing.expireTick, expireTick);
            return null;
        }
        var mark = new SharedMark(audience, expireTick);
        marks.entities.put(key, mark);
        return mark;
    }

    /** 击毁结算时按原对局和目标查询，死亡清理由刻末完成。 */
    public static @Nullable SharedMark sharedMark(ServerLevel level, UUID matchId, String faction, UUID targetId) {
        var marks = LEVEL_MARKS.get(level);
        if (marks == null) return null;
        var mark = marks.entities.get(new EntityMarkKey(new AudienceScope(matchId, faction, null), targetId));
        return mark != null && mark.expireTick > level.getGameTime() ? mark : null;
    }

    /** 每个共享范围保留最新的方块标记，其他阵营的标记各自独立。 */
    public static void markBlock(ServerPlayer owner, Vec3 pos, long expireTick, boolean teamShare) {
        Audience audience = Audience.from(owner, teamShare);
        if (audience == null) return;
        LevelMarks marks = LEVEL_MARKS.computeIfAbsent(owner.serverLevel(), level -> new LevelMarks());
        marks.blocks.remove(audience.scope());
        marks.blocks.put(audience.scope(), new MarkedBlock(audience, pos, expireTick));
    }

    /** 清理当前维度的过期标记。 */
    public static void tick(ServerLevel level) {
        LevelMarks marks = LEVEL_MARKS.get(level);
        if (marks == null) {
            return;
        }
        long gameTime = level.getGameTime();
        marks.entities.entrySet().removeIf(entry -> {
            Entity target = level.getEntity(entry.getKey().targetId());
            return entry.getValue().expireTick <= gameTime || target != null && !target.isAlive();
        });
        marks.blocks.values().removeIf(mark -> mark.expireTick() <= gameTime);
        if (marks.entities.isEmpty() && marks.blocks.isEmpty()) {
            LEVEL_MARKS.remove(level);
        }
    }

    /** 提供同维度可见标记的当前位置，让未追踪实体也能显示标记。 */
    public static List<MarkedEntityEntry> getMarkedEntityEntries(ServerPlayer viewer) {
        ServerLevel level = viewer.serverLevel();
        LevelMarks marks = LEVEL_MARKS.get(level);
        if (marks == null) {
            return List.of();
        }
        long gameTime = level.getGameTime();
        Map<UUID, MarkedEntityEntry> entries = new LinkedHashMap<>();
        Entity ownTarget = markerTarget(viewer);
        // 本批所有标记复用同一接收资格。
        var match = RVP_IffApi.findMatch(level);
        var identity = RVP_IffApi.identityOf(match, viewer);
        for (var entry : marks.entities.entrySet()) {
            SharedMark mark = entry.getValue();
            if (mark.expireTick <= gameTime || !mark.audience.includes(viewer, identity)) {
                continue;
            }
            Entity markedEntity = level.getEntity(entry.getKey().targetId());
            if (markedEntity == null || !markedEntity.isAlive()) {
                continue;
            }
            Entity target = markerTarget(markedEntity);
            if (target == ownTarget || !target.isAlive() || entries.containsKey(target.getUUID())
                    || !RVP_IffApi.allowsContact(match, target)) {
                continue;
            }
            Vec3 markerPos = new Vec3(target.getX(), target.getBoundingBox().maxY + 0.8, target.getZ());
            // 缴获后的目标按当前控制方分类，原标记不能覆盖友方显示。
            int type = classifyIff(viewer, target);
            if (identity != null && type == IFF_FRIENDLY) continue;
            entries.put(target.getUUID(), new MarkedEntityEntry(target.getId(), type, markerPos));
        }
        return List.copyOf(entries.values());
    }

    /** 返回当前维度最近一条可分享给观察者的方块标记。 */
    @Nullable
    public static MarkedBlockEntry getMarkedBlock(ServerPlayer viewer) {
        LevelMarks marks = LEVEL_MARKS.get(viewer.serverLevel());
        if (marks == null) {
            return null;
        }
        long gameTime = viewer.serverLevel().getGameTime();
        MarkedBlock latest = null;
        // 个人标记与共享标记使用相同的对局校验。
        var identity = RVP_IffApi.identityOf(viewer);
        for (MarkedBlock mark : marks.blocks.values()) {
            if (mark.expireTick() > gameTime && mark.audience().includes(viewer, identity)) {
                latest = mark;
            }
        }
        return latest == null ? null : new MarkedBlockEntry(latest.pos(), latest.audience().ownerName());
    }

    /** 换边、离局和断线时清除归属于此人的局内记录。阵亡不执行此操作。 */
    public static void removeOwner(ServerLevel level, UUID owner) {
        LevelMarks marks = LEVEL_MARKS.get(level);
        if (marks == null) return;
        marks.entities.values().removeIf(mark -> mark.audience.createdInMatchBy(owner));
        marks.blocks.values().removeIf(mark -> mark.audience().createdInMatchBy(owner));
    }

    public static void clearLevel(ServerLevel level) {
        LEVEL_MARKS.remove(level);
    }

    public static void clearAll() {
        LEVEL_MARKS.clear();
    }

    private static final class LevelMarks {
        /** 实体标记按共享范围与目标 UUID 记录。 */
        private final Map<EntityMarkKey, SharedMark> entities = new LinkedHashMap<>();
        /** 方块标记按共享范围保存，迭代顺序保持从旧到新。 */
        private final Map<AudienceScope, MarkedBlock> blocks = new LinkedHashMap<>();
    }

    /**
     * @param matchId 局内唯一标识，局外为空
     * @param teamName 创建时的阵营或原版队名
     * @param privateOwner 私人标记所属玩家，共享标记为空
     */
    private record AudienceScope(@Nullable UUID matchId, @Nullable String teamName, @Nullable UUID privateOwner) {}

    /** 标记者及标记创建时的共享范围。 */
    private record Audience(UUID ownerId, String ownerName, AudienceScope scope) {
        static @Nullable Audience from(ServerPlayer owner, boolean teamShare) {
            // 把创建时的阵营冻结在标记上，玩家死亡不会撤掉队友已有的标记。
            var identity = RVP_IffApi.identityOf(owner);
            AudienceScope scope;
            if (identity != null) {
                if (!identity.canShareMarks()) return null;
                scope = new AudienceScope(identity.matchId(), identity.faction(), teamShare ? null : owner.getUUID());
            } else {
                Team team = teamShare ? owner.getTeam() : null;
                scope = team == null ? new AudienceScope(null, null, owner.getUUID())
                        : new AudienceScope(null, team.getName(), null);
            }
            return new Audience(owner.getUUID(), owner.getGameProfile().getName(), scope);
        }

        boolean createdInMatchBy(UUID id) {
            return scope.matchId() != null && ownerId.equals(id);
        }

        boolean includes(ServerPlayer viewer, @Nullable RVP_IffIdentity identity) {
            if (identity != null) {
                // 本人也先检查部署状态，待部署和跨局均不得通过。
                return identity.canShareMarks() && identity.matchId().equals(scope.matchId())
                        && identity.faction().equals(scope.teamName())
                        && (scope.privateOwner() == null || scope.privateOwner().equals(viewer.getUUID()));
            }
            if (scope.matchId() != null) return false;
            if (ownerId.equals(viewer.getUUID())) return true;
            Team viewerTeam = viewer.getTeam();
            if (scope.teamName() == null || viewerTeam == null) {
                return false;
            }
            // 标记者必须仍在创建标记时的队伍，换阵营后旧坐标不对新队伍开放。
            Team ownerTeam = viewer.getScoreboard().getPlayersTeam(ownerName);
            return ownerTeam != null && scope.teamName().equals(ownerTeam.getName()) && ownerTeam.isAlliedTo(viewerTeam);
        }
    }

    /** 同一共享范围中目标的键。 */
    private record EntityMarkKey(AudienceScope scope, UUID targetId) {}

    /** 实体标记的共享范围和维度内到期刻。 */
    public static final class SharedMark {
        /** 本次连续标记的首位发现者与可见范围。 */
        private final Audience audience;
        /** 刷新只延长当前周期，实例身份用于区分再次发现。 */
        private long expireTick;

        private SharedMark(Audience audience, long expireTick) {
            this.audience = audience;
            this.expireTick = expireTick;
        }

        public UUID owner() { return audience.ownerId(); }
    }

    /** 方块标记的共享范围、坐标和维度内到期刻。 */
    private record MarkedBlock(Audience audience, Vec3 pos, long expireTick) {}

    /** 实体标记同步条目，坐标为目标头顶的标记位置。 */
    public record MarkedEntityEntry(int entityId, int iffType, Vec3 pos) {}

    /** 方块标记同步条目。 */
    public record MarkedBlockEntry(Vec3 pos, String markerName) {}
}
