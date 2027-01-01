package org.ywzj.rvp.radar;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileWorldAccess;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureState;
import org.ywzj.rvp.countermeasure.RVP_ChaffJamHelper;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CRadarOcclusion;
import org.ywzj.rvp.weapon.AntiRadiationSeekerHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponLockStateTable;
import org.ywzj.rvp.util.RVP_AimPointResolver;
import org.ywzj.rvp.util.RVP_NamedVehicleObbs;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.structure.OBB;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;
import org.joml.Vector3f;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * 雷达和反辐射方块遮挡：雷达骨与载具主体分别选最大 OBB，取水平中心、世界最高 Y 连线，
 * 两端各只检查最多 128 格已加载区块内的碰撞方块，判定结果按弹目对缓存。
 * 雷达显示使用服务端遮挡名单。反辐射预选还在本地已加载区块中即时过滤。
 */
public final class RVP_RadarOcclusion {
    /** 只在射频查询中忽略的方块。使用数据包标签，允许整合包补充自己的玻璃和栅格。 */
    private static final TagKey<Block> TRANSPARENT =
            BlockTags.create(new ResourceLocation("ywzj_rvp", "radar_transparent"));
    static final double LOCAL_CLIP_RANGE = 128.0;
    static final int RECHECK_INTERVAL_TICKS = 10;
    private static final int CACHE_EXPIRE_TICKS = 200;
    private static final int SNAPSHOT_STALE_TICKS = 100;
    private static final int PRUNE_INTERVAL_TICKS = 200;

    record Segment(Vec3 start, Vec3 end) {}

    private static final class Entry {
        boolean occluded;
        long nextCheckTick;
        long lastAccessTick;
        UUID targetUuid;
    }

    private static final class RadarCache {
        final Map<Integer, Entry> entries = new HashMap<>();
        long lastAccessTick;
        long anchorTick = Long.MIN_VALUE;
        /** 雷达与反辐射本刻共用的天线遮挡点。 */
        Vec3 anchorTop = Vec3.ZERO;
    }

    private static final Map<RadarUnit, RadarCache> CACHES = new WeakHashMap<>();

    private RVP_RadarOcclusion() {}

    /** 服务端雷达对目标是否被方块遮挡；客户端返回 false，显示层使用同步名单。 */
    public static boolean isOccluded(RadarUnit radar, Entity target) {
        if (radar == null || target == null) {
            return false;
        }
        AbstractVehicle owner = radar.getVehicle();
        if (owner == null || !(owner.level() instanceof ServerLevel serverLevel)) {
            return false;
        }
        long tick = serverLevel.getGameTime();
        RadarCache cache = CACHES.computeIfAbsent(radar, ignored -> new RadarCache());
        cache.lastAccessTick = tick;
        Entry entry = cache.entries.get(target.getId());
        UUID uuid = target.getUUID();
        if (entry == null || !java.util.Objects.equals(uuid, entry.targetUuid) || tick >= entry.nextCheckTick) {
            // 与反辐射预选反向使用同一对几何点。仅改变方块射线，不移动目标或改变瞄准点。
            boolean occluded = isBlockedBetweenCenters(serverLevel, radarProbe(radar), vehicleProbe(target), target);
            if (entry == null) {
                entry = new Entry();
                cache.entries.put(target.getId(), entry);
            }
            entry.occluded = occluded;
            entry.nextCheckTick = tick + RECHECK_INTERVAL_TICKS;
            entry.targetUuid = uuid;
        }
        entry.lastAccessTick = tick;
        return entry.occluded;
    }

    /** 从本轮目标列表移除被遮挡者（缓存命中为 O(1)）。 */
    public static void filterOccluded(RadarUnit radar, List<Entity> targets) {
        if (radar == null || targets == null || targets.isEmpty()) {
            return;
        }
        targets.removeIf(target -> isOccluded(radar, target));
    }

    /** 目标被遮挡时清除指向它的雷达/武器锁定与 pending/外置锁定。 */
    public static void breakLockForOccluded(RadarUnit radar, Entity target) {
        if (radar == null || target == null || radar.getVehicle() == null) {
            return;
        }
        RVP_ChaffJamHelper.breakLock(radar.getVehicle(), radar, target);
    }

    /** 水平取中心，世界高度取八个顶点中的最高 Y。将世界竖直轴转入盒的局部坐标，
     * 对三个半轴的投影取绝对值求和，避免为每条射线分配八个顶点。 */
    static Vec3 topCenter(OBB box) {
        Vector3f up = box.rotation().transformInverse(new Vector3f(0, 1, 0));
        Vector3f half = box.extents();
        double height = Math.abs(up.x * half.x) + Math.abs(up.y * half.y) + Math.abs(up.z * half.z);
        Vector3f center = box.center();
        return new Vec3(center.x, center.y + height, center.z);
    }

    /** 雷达的载具目标与反辐射发射平台使用同一块主体盒。没有结构时才取实体包围盒顶部。 */
    public static Vec3 vehicleProbe(Entity entity) {
        if (!(entity instanceof AbstractVehicle)) return entity.getBoundingBox().getCenter();
        VehicleCubeOBB largest = RVP_AimPointResolver.resolveLargestCube(entity);
        if (largest != null) return topCenter(largest.obb());
        var bounds = entity.getBoundingBox();
        Vec3 center = bounds.getCenter();
        return new Vec3(center.x, bounds.maxY, center.z);
    }

    /** 雷达扫描起点也用作反辐射接收终点。客户端与服务端分开，避免跨线程读写服务端缓存。 */
    public static Vec3 radarProbe(RadarUnit radar) {
        AbstractVehicle owner = radar.getVehicle();
        if (!(owner.level() instanceof ServerLevel level)) return resolveRadarProbe(radar, owner);
        long tick = level.getGameTime();
        RadarCache cache = CACHES.computeIfAbsent(radar, ignored -> new RadarCache());
        cache.lastAccessTick = tick;
        if (cache.anchorTick != tick) {
            cache.anchorTop = resolveRadarProbe(radar, owner);
            cache.anchorTick = tick;
        }
        return cache.anchorTop;
    }

    private static Vec3 resolveRadarProbe(RadarUnit radar, AbstractVehicle owner) {
        // 使用结构骨名而非部件 ID，缺少雷达盒的旧载具才沿用本体天线位置。
        RadarUnitData data = radar.getData();
        String bone = data == null ? null : data.getStructureBone();
        return bone == null ? radar.worldRadarPosition() : boneProbe(owner, bone, radar.worldRadarPosition());
    }

    /** 雷达、APS 探测器均只选对应骨的最大盒，避免无关天线抬高遮挡点。 */
    public static Vec3 boneProbe(AbstractVehicle owner, String bone, Vec3 fallback) {
        RVP_NamedVehicleObbs.Box best = null;
        for (RVP_NamedVehicleObbs.Box box : RVP_NamedVehicleObbs.resolveBone(owner, bone)) {
            if (best == null || box.volume() > best.volume()) best = box;
        }
        return best == null ? fallback : topCenter(best.obb());
    }

    /** 两端各最多 128 格；总距离不超过 128 格时一条连线覆盖全程。 */
    static List<Segment> probeSegments(Vec3 radarCenter, Vec3 targetCenter) {
        Vec3 delta = targetCenter.subtract(radarCenter);
        double distance = delta.length();
        if (distance <= 1.0E-4) {
            return List.of();
        }
        Vec3 direction = delta.scale(1.0 / distance);
        double probe = Math.min(distance, LOCAL_CLIP_RANGE);
        Vec3 radarEnd = radarCenter.add(direction.scale(probe));
        if (probe >= distance) {
            return List.of(new Segment(radarCenter, radarEnd));
        }
        Vec3 targetEnd = targetCenter.subtract(direction.scale(probe));
        return List.of(new Segment(radarCenter, radarEnd), new Segment(targetCenter, targetEnd));
    }

    /** 雷达与反辐射信号共用同一条射线规则。遇到透明方块仍继续，不能漏掉它背后的墙。 */
    public static boolean isBlockedBetweenCenters(Level level, Vec3 radarCenter, Vec3 targetCenter, Entity context) {
        // 服务端仅用 getChunkNow 视图，客户端预选也只读本地已加载部分。
        BlockGetter terrain = level instanceof ServerLevel server
                ? RVP_VirtualMissileWorldAccess.loadedTerrain(server) : level;
        for (Segment segment : probeSegments(radarCenter, targetCenter)) {
            // 沿用首个未加载区块处截断的行为，不为探测创建新区块。
            Vec3 end = RVP_CountermeasureState.clampRayToLoadedChunks(level, segment.start(), segment.end());
            if (end == null) continue;
            ClipContext query = new ClipContext(segment.start(), end, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, context) {
                @Override
                public VoxelShape getBlockShape(BlockState state, BlockGetter world, BlockPos pos) {
                    // 不改变炮弹、光学或其他射线的碰撞形状。
                    return state.isAir() || state.is(TRANSPARENT) ? Shapes.empty() : super.getBlockShape(state, world, pos);
                }
            };
            if (terrain.clip(query).getType() != HitResult.Type.MISS) {
                return true;
            }
        }
        return false;
    }

    /** 常规雷达只读缓存，反辐射接收机每次同步最多复核一个已选辐射源。 */
    public static void syncToClients(ServerLevel level) {
        long tick = level.getGameTime();
        for (ServerPlayer player : level.players()) {
            if (!(player.getVehicle() instanceof AbstractVehicle vehicle) || !vehicle.isAlive()
                    || vehicle.isDestroyed() || !vehicle.hasPower()) {
                continue;
            }
            if (!(vehicle.getOwnOperatorUnit(player) instanceof WeaponUnit station) || station.getOwner() != player) {
                continue;
            }
            Map<String, Set<Integer>> occluded = snapshot(level, vehicle, tick);
            // 远端区块可能只在服务端加载。告知当前乘员预选暂不可用，不改变其选择。
            WeaponUnit root = station.getRootParentWeaponUnit();
            int targetId = root == null ? -1 : RVP_WeaponLockStateTable.getArmPreselectedVehicleId(root);
            if (targetId >= 0 && occluded.size() < S2CRadarOcclusion.MAX_RADARS
                    && AntiRadiationSeekerHelper.visiblePreselection(root, player) == null) {
                int index = RVP_WeaponLockStateTable.getArmPreselectedRadarIndex(root);
                occluded.put(S2CRadarOcclusion.armReceiverKey(index), Set.of(targetId));
            }
            RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new S2CRadarOcclusion(level.dimension().location(), vehicle.getId(), occluded));
        }
    }

    private static Map<String, Set<Integer>> snapshot(ServerLevel level, AbstractVehicle vehicle, long tick) {
        Map<String, Set<Integer>> result = new HashMap<>();
        for (PartUnit<?> part : vehicle.getPartUnits()) {
            if (!(part instanceof RadarUnit radar) || !radar.isOn()) {
                continue;
            }
            RadarCache cache = CACHES.get(radar);
            if (cache == null || cache.entries.isEmpty()) {
                continue;
            }
            Set<Integer> ids = null;
            for (Map.Entry<Integer, Entry> pair : cache.entries.entrySet()) {
                Entry entry = pair.getValue();
                if (!entry.occluded || tick - entry.lastAccessTick > SNAPSHOT_STALE_TICKS) {
                    continue;
                }
                if (!targetMatches(level, pair.getKey(), entry.targetUuid)) {
                    continue;
                }
                if (ids == null) {
                    ids = new HashSet<>();
                }
                ids.add(pair.getKey());
            }
            if (ids != null && !ids.isEmpty()) {
                result.put(radar.getId(), Set.copyOf(ids));
            }
        }
        return result;
    }

    private static boolean targetMatches(ServerLevel level, int entityId, UUID uuid) {
        Entity target = level.getEntity(entityId);
        if (target == null) {
            target = RVP_VirtualMissileTargets.resolve(level, entityId);
        }
        return target != null && target.isAlive() && uuid != null && uuid.equals(target.getUUID());
    }

    /** 定期清理长时间未再访问的雷达/目标缓存，避免载具卸载或目标消失后残留。 */
    public static void prune(long serverTick) {
        var iterator = CACHES.entrySet().iterator();
        while (iterator.hasNext()) {
            RadarCache cache = iterator.next().getValue();
            if (serverTick - cache.lastAccessTick > CACHE_EXPIRE_TICKS) {
                iterator.remove();
                continue;
            }
            cache.entries.entrySet().removeIf(entry ->
                    serverTick - entry.getValue().lastAccessTick > CACHE_EXPIRE_TICKS);
        }
    }

    public static int pruneIntervalTicks() {
        return PRUNE_INTERVAL_TICKS;
    }
}
