package org.ywzj.rvp.targeting;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;
import org.jetbrains.annotations.Nullable;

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

    /** 为本次扫描的实体追加标记，同一共享范围重复标记时更新有效期。 */
    public static void markEntity(ServerPlayer owner, Entity target, long expireTick, int iffType, boolean teamShare) {
        Audience audience = Audience.from(owner, teamShare);
        LevelMarks marks = LEVEL_MARKS.computeIfAbsent(owner.serverLevel(), level -> new LevelMarks());
        marks.entities.put(new EntityMarkKey(audience.scope(), target.getUUID()),
                new MarkedEntity(audience, expireTick, iffType));
    }

    /** 每个共享范围保留最新的方块标记，其他阵营的标记各自独立。 */
    public static void markBlock(ServerPlayer owner, Vec3 pos, long expireTick, boolean teamShare) {
        Audience audience = Audience.from(owner, teamShare);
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
        marks.entities.values().removeIf(mark -> mark.expireTick() <= gameTime);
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
        for (var entry : marks.entities.entrySet()) {
            MarkedEntity mark = entry.getValue();
            if (mark.expireTick() <= gameTime || !mark.audience().includes(viewer)) {
                continue;
            }
            Entity target = level.getEntity(entry.getKey().targetId());
            if (target != null && target.isAlive()) {
                // 提交头顶标记的世界坐标，客户端失去实体对象时也能渲染。
                Vec3 markerPos = new Vec3(target.getX(), target.getBoundingBox().maxY + 0.8, target.getZ());
                entries.put(target.getUUID(), new MarkedEntityEntry(target.getId(), mark.iffType(), markerPos));
            }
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
        for (MarkedBlock mark : marks.blocks.values()) {
            if (mark.expireTick() > gameTime && mark.audience().includes(viewer)) {
                latest = mark;
            }
        }
        return latest == null ? null : new MarkedBlockEntry(latest.pos(), latest.audience().ownerName());
    }

    public static void clearLevel(ServerLevel level) {
        LEVEL_MARKS.remove(level);
    }

    public static void clearAll() {
        LEVEL_MARKS.clear();
    }

    private static final class LevelMarks {
        /** 实体标记按共享范围与目标 UUID 记录。 */
        private final Map<EntityMarkKey, MarkedEntity> entities = new LinkedHashMap<>();
        /** 方块标记按共享范围保存，迭代顺序保持从旧到新。 */
        private final Map<AudienceScope, MarkedBlock> blocks = new LinkedHashMap<>();
    }

    /** 有队时按队伍分组，个人标记按玩家 UUID 分组。 */
    private record AudienceScope(@Nullable String teamName, @Nullable UUID privateOwner) {}

    /** 标记者及标记创建时的共享范围。 */
    private record Audience(UUID ownerId, String ownerName, AudienceScope scope) {
        static Audience from(ServerPlayer owner, boolean teamShare) {
            Team team = teamShare ? owner.getTeam() : null;
            AudienceScope scope = team == null
                    ? new AudienceScope(null, owner.getUUID())
                    : new AudienceScope(team.getName(), null);
            return new Audience(owner.getUUID(), owner.getGameProfile().getName(), scope);
        }

        boolean includes(ServerPlayer viewer) {
            if (ownerId.equals(viewer.getUUID())) {
                return true;
            }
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

    /** 实体标记的共享范围、维度内到期刻和敌我颜色类别。 */
    private record MarkedEntity(Audience audience, long expireTick, int iffType) {}

    /** 方块标记的共享范围、坐标和维度内到期刻。 */
    private record MarkedBlock(Audience audience, Vec3 pos, long expireTick) {}

    /** 实体标记同步条目，坐标为目标头顶的标记位置。 */
    public record MarkedEntityEntry(int entityId, int iffType, Vec3 pos) {}

    /** 方块标记同步条目。 */
    public record MarkedBlockEntry(Vec3 pos, String markerName) {}
}
