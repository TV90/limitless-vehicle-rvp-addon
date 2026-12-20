package org.ywzj.rvp.network;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.iff.RVP_IffService;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.iff.api.RVP_IffIdentity;
import org.ywzj.rvp.iff.api.RVP_IffMatch;
import org.ywzj.rvp.targeting.RVP_MarkedTargetManager;
import org.ywzj.vehicle.api.event.VehicleFireEvent;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_TacticalRevealSyncService {

    private static final int SYNC_INTERVAL_TICKS = 5;
    private static final int FIRE_REVEAL_DURATION_TICKS = 100;
    private static final double FIRE_REVEAL_RANGE = 1000.0;
    private static final double FIRE_REVEAL_RANGE_SQR = FIRE_REVEAL_RANGE * FIRE_REVEAL_RANGE;
    /** 开火揭示只对原维度和原对局有效。 */
    private static final Map<UUID, Reveal> FIRED_GROUND_VEHICLES = new LinkedHashMap<>();
    /** @param dimension 事件所在维度 @param matchId 事件所属对局 @param until 过期世界刻 */
    private record Reveal(ResourceLocation dimension, UUID matchId, long until) {}
    private static final Map<UUID, BlockSnapshot> SENT_BLOCK_SNAPSHOTS = new LinkedHashMap<>();

    /** 每位观察者上次查询到的对局、接收资格和实际玩家实体。 */
    private static final Map<UUID, Viewer> VIEWERS = new HashMap<>();
    /** 最后已发布的关系版本。其它战术包先查询版本时也不能吞掉清空包。 */
    private static final Map<UUID, Long> SENT_VERSIONS = new HashMap<>();
    /** Forge 实际建立的追踪集合，只记编号，不持有世界和实体。 */
    private static final Map<UUID, Set<Integer>> TRACKED = new HashMap<>();
    /** 本次服务器生命周期内递增，换世界或同局重连不复用旧值。 */
    private static long version;

    /** @param dimension 世界标识 @param playerId 玩家实体编号 @param identity 对局身份 @param spectator 旁观状态 @param scope 网络版本 */
    private record Viewer(ResourceLocation dimension, int playerId, RVP_IffIdentity identity,
                          boolean spectator, RVP_IffScope scope) {}

    /** 按实际观察者取得多个战术包共用的身份版本。 */
    public static RVP_IffScope scope(ServerPlayer player) {
        // 读取当前对局，不能沿用服务端上次发包时的身份。
        return scope(player, RVP_IffApi.identityOf(player));
    }

    static RVP_IffScope scope(ServerPlayer player, RVP_IffIdentity identity) {
        var old = VIEWERS.get(player.getUUID());
        var dimension = player.level().dimension().location();
        if (old != null && old.playerId() == player.getId() && old.dimension().equals(dimension)
                && old.spectator() == player.isSpectator() && java.util.Objects.equals(identity, old.identity())) {
            return old.scope();
        }
        var scope = new RVP_IffScope(identity == null ? null : identity.matchId(), ++version);
        VIEWERS.put(player.getUUID(), new Viewer(dimension, player.getId(), identity, player.isSpectator(), scope));
        return scope;
    }

    /** 同刻进出房间时仍须刷新版本。 */
    public static void invalidate(ServerPlayer player) {
        VIEWERS.remove(player.getUUID());
    }

    @SubscribeEvent
    public static void startTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Entity target = event.getTarget();
            // 载具音效独立于阵营服务，其他实体只在战术同步启用时记录。
            if (!(target instanceof AbstractVehicle) && !RVP_IffApi.hasProvider()) return;
            if (target instanceof LivingEntity || target instanceof AbstractVehicle || target instanceof Projectile
                    || target instanceof org.ywzj.rvp.countermeasure.RVP_DecoyEntity
                    || target instanceof org.ywzj.rvp.entity.ecm.RVP_EcmDecoyEntity) {
                TRACKED.computeIfAbsent(player.getUUID(), id -> new HashSet<>()).add(target.getId());
            }
        }
    }

    @SubscribeEvent
    public static void stopTracking(PlayerEvent.StopTracking event) {
        Set<Integer> ids = TRACKED.get(event.getEntity().getUUID());
        if (ids != null) ids.remove(event.getTarget().getId());
    }

    /** 按 Forge 实际配对记录判断玩家是否已由本体载具广播覆盖。 */
    public static boolean isTrackingVehicle(ServerPlayer player, AbstractVehicle vehicle) {
        return TRACKED.getOrDefault(player.getUUID(), Set.of()).contains(vehicle.getId());
    }

    /** 仅枚举 Forge 已配对的本维度载具，不遍历世界或拉取新地形。 */
    public static java.util.stream.Stream<AbstractVehicle> trackedVehicles(ServerPlayer player) {
        return TRACKED.getOrDefault(player.getUUID(), Set.of()).stream()
                .map(id -> player.serverLevel().getEntity(id))
                .filter(AbstractVehicle.class::isInstance).map(AbstractVehicle.class::cast);
    }

    private RVP_TacticalRevealSyncService() {}

    @SubscribeEvent
    public static void onVehicleFirePost(VehicleFireEvent.Post event) {
        if (event.isClientSide()) {
            return;
        }
        AbstractVehicle vehicle = event.getVehicle();
        if (!isGroundVehicle(vehicle)) {
            return;
        }
        // 不能让复用维度或实体 UUID 的下一局获得上局揭示状态。
        var identity = RVP_IffApi.identityOf(vehicle);
        FIRED_GROUND_VEHICLES.put(vehicle.getUUID(), new Reveal(vehicle.level().dimension().location(),
                identity == null ? null : identity.matchId(), vehicle.level().getGameTime() + FIRE_REVEAL_DURATION_TICKS));
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        long gameTime = event.getServer().overworld().getGameTime();
        pruneExpired(gameTime);
        boolean regular = event.getServer().getTickCount() % SYNC_INTERVAL_TICKS == 0;
        for (ServerLevel level : event.getServer().getAllLevels()) {
            // 过期按维度时间推进，身份切换在常规五刻间隔内也必须发空包。
            RVP_MarkedTargetManager.tick(level);
            if (level.players().isEmpty()) continue;
            var match = RVP_IffApi.findMatch(level);
            List<ServerPlayer> recipients = new ArrayList<>();
            Map<Integer, RVP_IffIdentity> identities = new HashMap<>();
            for (ServerPlayer player : level.players()) {
                var identity = RVP_IffApi.identityOf(match, player);
                if (identity != null) identities.put(player.getId(), identity);
                long current = scope(player, identity).version();
                if (regular || SENT_VERSIONS.getOrDefault(player.getUUID(), -1L) != current) recipients.add(player);
            }
            if (recipients.isEmpty()) continue;
            // 一次收集本世界可用单位，按阵营分组；不额外逐人扫描世界。
            Batch batch = collect(level, match, identities);
            for (ServerPlayer player : recipients) {
                var msg = buildSnapshot(player, batch);
                syncMarkedBlock(player, msg.scope);
                RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
                SENT_VERSIONS.put(player.getUUID(), msg.scope.version());
            }
        }
    }

    /** @param match 当前对局 @param vehicles 存活车辆 @param units 各阵营可见单位 @param identities 本批身份缓存 */
    private record Batch(RVP_IffMatch match, List<AbstractVehicle> vehicles, Map<String, List<Entity>> units,
                         Map<Integer, RVP_IffIdentity> identities) {}

    private static Batch collect(ServerLevel level, RVP_IffMatch match, Map<Integer, RVP_IffIdentity> identities) {
        List<AbstractVehicle> vehicles = new ArrayList<>();
        Map<String, List<Entity>> units = new HashMap<>();
        for (Entity entity : level.getEntities().getAll()) {
            if (!entity.isAlive() || entity.isSpectator()) continue;
            if (entity instanceof AbstractVehicle car) {
                if (car.isDestroyed()) continue;
                vehicles.add(car);
            } else if (match == null || !(entity instanceof LivingEntity)) continue;
            if (match == null) continue;
            // 登记士兵和在岗 Gunner 由提供器识别，不按具体类型猜测阵营。
            var identity = identities.computeIfAbsent(entity.getId(), id -> RVP_IffApi.identityOf(match, entity));
            if (identity.known() && (!(entity instanceof ServerPlayer) || identity.canShareMarks())) {
                units.computeIfAbsent(identity.faction(), key -> new ArrayList<>()).add(entity);
            }
        }
        return new Batch(match, vehicles, units, identities);
    }

    /** 单观察者立即取样，供服务端检查实际下发数据。 */
    public static S2CTacticalRevealSnapshot buildSnapshot(ServerPlayer player) {
        // 与周期推送走相同的收集、分类和授权路径。
        var match = RVP_IffApi.findMatch(player.serverLevel());
        return buildSnapshot(player, collect(player.serverLevel(), match, new HashMap<>()));
    }

    private static S2CTacticalRevealSnapshot buildSnapshot(ServerPlayer player, Batch batch) {
        S2CTacticalRevealSnapshot msg = new S2CTacticalRevealSnapshot();
        msg.dimension = player.serverLevel().dimension().location();
        var match = batch.match();
        var viewer = match == null ? null : batch.identities().computeIfAbsent(player.getId(),
                id -> RVP_IffApi.identityOf(match, player));
        // 收到空内容也要切换版本，清除上一身份的情报。
        msg.scope = scope(player, viewer);
        if (player.isSpectator() || viewer != null && !viewer.canShareMarks()) return msg;
        msg.markedEntries = RVP_MarkedTargetManager.getMarkedEntityEntries(player).stream()
                .map(e -> new S2CTacticalRevealSnapshot.MarkedEntry(e.entityId(), e.iffType(), e.pos()))
                .toList();
        AbstractVehicle viewerVehicle = player.getVehicle() instanceof AbstractVehicle vehicle ? vehicle : null;
        Entity origin = viewerVehicle != null ? viewerVehicle : player;
        List<Integer> fireRevealIds = new ArrayList<>();
        Set<Integer> friends = new LinkedHashSet<>();
        if (viewer == null) {
            // 独立世界保留原版队伍规则。
            for (ServerPlayer teammate : player.serverLevel().players()) {
                if (teammate != player && !teammate.isSpectator()
                        && RVP_EcmIff.areTeamsAllied(player.getTeam(), teammate.getTeam())) friends.add(teammate.getId());
            }
        } else {
            for (Entity ally : batch.units().getOrDefault(viewer.faction(), List.of())) {
                if (ally != player && ally != viewerVehicle) friends.add(ally.getId());
            }
        }
        for (AbstractVehicle vehicle : batch.vehicles()) {
            if (vehicle == viewerVehicle) continue;
            if (viewer == null && RVP_EcmIff.isFriendlyVehicleFor(player, vehicle)) friends.add(vehicle.getId());
            if (viewerVehicle == null || !isGroundVehicle(vehicle) || origin.distanceToSqr(vehicle) > FIRE_REVEAL_RANGE_SQR) continue;
            var reveal = FIRED_GROUND_VEHICLES.get(vehicle.getUUID());
            if (reveal != null && reveal.until() > player.serverLevel().getGameTime()
                    && msg.dimension.equals(reveal.dimension()) && java.util.Objects.equals(msg.scope.matchId(), reveal.matchId())) {
                fireRevealIds.add(vehicle.getId());
            }
        }
        if (viewer != null) {
            // 敌方编号仅在观察者已有实体或有效情报时发布，禁止广播整局敌军名单。
            Set<Integer> allowed = new HashSet<>(TRACKED.getOrDefault(player.getUUID(), Set.of()));
            allowed.addAll(fireRevealIds);
            msg.markedEntries.forEach(entry -> allowed.add(entry.entityId()));
            if (viewerVehicle != null) allowed.add(viewerVehicle.getId());
            List<Integer> own = new ArrayList<>();
            own.add(player.getId());
            List<Integer> hostile = new ArrayList<>();
            for (int id : allowed) {
                Entity target = player.serverLevel().getEntity(id);
                if (target == null || target == player || !target.isAlive() || target.isSpectator()
                        || !RVP_IffApi.allowsContact(match, target)) continue;
                var subject = batch.identities().computeIfAbsent(id, key -> RVP_IffApi.identityOf(match, target));
                if (target instanceof ServerPlayer && !subject.canShareMarks()) continue;
                // 历史归属由提供器返回，不能按当前驾驶员或原版队伍补判。
                switch (RVP_IffService.relation(player, viewer, target, subject)) {
                    case OWN -> own.add(id);
                    case FRIENDLY -> friends.add(id);
                    case HOSTILE -> hostile.add(id);
                    case UNKNOWN -> { }
                }
            }
            msg.ownEntityIds = own;
            msg.hostileEntityIds = hostile;
        }
        msg.fireRevealIds = fireRevealIds;
        msg.friendlyEntityIds = List.copyOf(friends);
        return msg;
    }

    private static void pruneExpired(long gameTime) {
        FIRED_GROUND_VEHICLES.values().removeIf(reveal -> reveal.until() <= gameTime);
    }

    private static boolean isGroundVehicle(Entity entity) {
        return entity instanceof WheeledVehicle || entity instanceof TrackedVehicle;
    }

    /** 吊舱创建方块标记时立即更新同维度内有权限的玩家。 */
    public static void syncMarkedBlocks(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            syncMarkedBlock(player, scope(player));
        }
    }

    private static void syncMarkedBlock(ServerPlayer player, RVP_IffScope scope) {
        var mark = RVP_MarkedTargetManager.getMarkedBlock(player);
        List<S2CMarkedBlockSync.MarkedBlockEntry> entries = mark == null ? List.of()
                : List.of(new S2CMarkedBlockSync.MarkedBlockEntry(
                        (float) mark.pos().x, (float) mark.pos().y, (float) mark.pos().z, mark.markerName()));
        BlockSnapshot snapshot = new BlockSnapshot(player.serverLevel().dimension().location(), scope, entries);
        if (snapshot.equals(SENT_BLOCK_SNAPSHOTS.get(player.getUUID()))) {
            return;
        }
        S2CMarkedBlockSync msg = new S2CMarkedBlockSync();
        msg.dimension = snapshot.dimension();
        msg.scope = scope;
        msg.blocks = snapshot.blocks();
        RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
        SENT_BLOCK_SNAPSHOTS.put(player.getUUID(), snapshot);
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        UUID id = player.getUUID();
        // 重连后旧连接可能才退出，按 UUID 清理会误删新会话的标记、观察版本和追踪集合。
        ServerPlayer current = player.server.getPlayerList().getPlayer(id);
        if (current != null && current != player) return;
        // 当前连接断开时撤销其局内标记。
        RVP_MarkedTargetManager.removeOwner(player.serverLevel(), id);
        SENT_BLOCK_SNAPSHOTS.remove(id);
        VIEWERS.remove(id);
        SENT_VERSIONS.remove(id);
        TRACKED.remove(id);
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        UUID id = event.getEntity().getUUID();
        SENT_BLOCK_SNAPSHOTS.remove(id);
        VIEWERS.remove(id);
        SENT_VERSIONS.remove(id);
        // 跨维度传送可能已触发新世界的 StartTracking，保留新世界中仍有效的配对。
        Set<Integer> tracked = TRACKED.get(id);
        if (tracked != null) tracked.removeIf(entityId -> event.getEntity().level().getEntity(entityId) == null);
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            RVP_MarkedTargetManager.clearLevel(level);
            FIRED_GROUND_VEHICLES.values().removeIf(reveal -> reveal.dimension().equals(level.dimension().location()));
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        RVP_MarkedTargetManager.clearAll();
        SENT_BLOCK_SNAPSHOTS.clear();
        VIEWERS.clear();
        SENT_VERSIONS.clear();
        TRACKED.clear();
        FIRED_GROUND_VEHICLES.clear();
    }

    private record BlockSnapshot(ResourceLocation dimension, RVP_IffScope scope, List<S2CMarkedBlockSync.MarkedBlockEntry> blocks) {}
}
