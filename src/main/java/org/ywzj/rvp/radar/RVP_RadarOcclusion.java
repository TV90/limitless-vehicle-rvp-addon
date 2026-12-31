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
import org.ywzj.rvp.util.RVP_AimPointResolver;
import org.ywzj.rvp.util.RVP_NamedVehicleObbs;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * 雷达方块遮挡：服务端取雷达结构骨 OBB 中心与目标最大 OBB 中心连线，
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
        Vec3 anchorCenter = Vec3.ZERO;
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
            if (cache.anchorTick != tick) {
                cache.anchorTick = tick;
                cache.anchorCenter = radarCenter(radar, owner);
            }
            boolean occluded = isBlockedBetweenCenters(serverLevel, cache.anchorCenter,
                    RVP_AimPointResolver.resolveLargestObbCenter(target), target);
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

    /** 雷达结构骨最大 OBB 的中心；无结构模型时回退原雷达世界坐标。 */
    private static Vec3 radarCenter(RadarUnit radar, AbstractVehicle owner) {
        RadarUnitData data = radar.getData();
        String bone = data == null ? null : data.getStructureBone();
        if (bone != null) {
            List<RVP_NamedVehicleObbs.Box> boxes = RVP_NamedVehicleObbs.resolveBone(owner, bone);
            RVP_NamedVehicleObbs.Box best = null;
            double bestVolume = -1.0;
            for (RVP_NamedVehicleObbs.Box box : boxes) {
                double volume = box.volume();
                if (volume > bestVolume) {
                    bestVolume = volume;
                    best = box;
                }
            }
            if (best != null) {
                return best.center();
            }
        }
        return radar.worldRadarPosition();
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

    /** 向本车载具的操作者下发各雷达当前被遮挡目标名单；只读缓存，不触发新射线。 */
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
