package org.ywzj.rvp.weapon.effects;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.visual.S2CNapalmArea;
import org.ywzj.rvp.network.visual.S2CNapalmArea.Surface;
import org.ywzj.rvp.weapon.data.RVP_DamageFactor;
import org.ywzj.rvp.weapon.data.RVP_IncendiaryData;
import org.ywzj.rvp.weapon.data.RVP_NapalmData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 服务端按地表单元检测接触，火星由客户端从同一份采样生成。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_NapalmAreas {
    /** 爆心以下可落到地面的最大高度，单位格。 */
    private static final double MAX_DROP = 16;
    /** 允许纳入火场的上坡高度，单位格。 */
    private static final double MAX_RISE = 1;
    /** 边长为一格的采样，按圆内的单元中心取舍。 */
    private static final double CELL_CENTER = 0.5;
    /** 近地接触检测和补发新观察者快照的间隔，单位 tick。 */
    private static final int CONTACT_INTERVAL = 4;
    private static final int VISIBILITY_INTERVAL = 20;
    /** 只在服务端世界线程访问，随维度卸载清理。 */
    private static final Map<ServerLevel, List<Area>> ACTIVE = new HashMap<>();

    private RVP_NapalmAreas() {}

    public static void spawn(ServerLevel level, Vec3 center, float explosionRadius, RVP_NapalmData config,
                             @Nullable RVP_DamageFactor factors, @Nullable Entity shooter, @Nullable Entity direct,
                             @Nullable String explosionSound) {
        // 调用配置解析，让点燃区和地表火焰共用独立的火场半径。
        float radius = config.resolveAreaRadius(explosionRadius);
        if (radius <= 0) return;
        // 水中的爆心只发出火星，不在水面建立火场。
        List<Surface> cells = level.getFluidState(BlockPos.containing(center)).is(FluidTags.WATER)
                ? List.of() : sample(level, center, radius);
        long start = level.getGameTime();
        S2CNapalmArea packet = new S2CNapalmArea(level.dimension().location(), UUID.randomUUID(), center,
                radius, start, start + config.getAreaDurationTicks(), cells);
        Area area = new Area(center, radius, List.of(packet), config.getBurn(), factors, shooter, direct);
        synchronize(level, area);
        // 粒子替换爆炸视觉后，沿用爆炸声音配置；缺省播放原版爆炸声。
        ResourceLocation soundId = explosionSound == null ? null : ResourceLocation.tryParse(explosionSound);
        var sound = soundId == null ? null : ForgeRegistries.SOUND_EVENTS.getValue(soundId);
        level.playSound(null, center.x, center.y, center.z, sound == null ? SoundEvents.GENERIC_EXPLODE : sound,
                SoundSource.PLAYERS, 3.0F, 1.0F);
        if (!cells.isEmpty()) ACTIVE.computeIfAbsent(level, key -> new ArrayList<>()).add(area);
    }

    /** 地形结算之后取已驻留区块的高度图，按碰撞顶面铺火，避免逐列从空爆高度向下扫描。 */
    public static void spawnNuclear(ServerLevel level, Vec3 center, float explosionRadius,
                                    @Nullable Entity shooter, @Nullable Entity direct) {
        float radius = nuclearRadius(explosionRadius);
        if (radius <= 0) return;
        var cells = new ArrayList<Surface>();
        var cursor = new BlockPos.MutableBlockPos();
        int minX = Mth.floor(center.x - radius), maxX = Mth.floor(center.x + radius);
        int minZ = Mth.floor(center.z - radius), maxZ = Mth.floor(center.z + radius);
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                var chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (int x = Math.max(minX, cx*16); x <= Math.min(maxX, cx*16+15); x++) {
                    for (int z = Math.max(minZ, cz*16); z <= Math.min(maxZ, cz*16+15); z++) {
                        if (!insideDisk(center.x, center.z, radius, x+.5, z+.5)) continue;
                        int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15);
                        if (y < level.getMinBuildHeight() || y > center.y + radius || y+2 < center.y-radius) continue;
                        cursor.set(x,y,z);
                        var state = chunk.getBlockState(cursor);
                        if (!state.getFluidState().isEmpty()) continue;
                        var shape = state.getCollisionShape(chunk, cursor);
                        double surface = shape == net.minecraft.world.phys.shapes.Shapes.block()
                                ? y + 1.0 : surfaceHeight(shape, y);
                        if (Math.abs(surface - center.y) <= radius) cells.add(new Surface(x,z,surface));
                    }
                }
            }
        }
        if (cells.isEmpty()) return;
        var packets = nuclearSnapshots(level.dimension().location(), center, radius, level.getGameTime(), cells);
        // 整个圆只使用一份接触记录，跨分片的载具不会重复点燃，也不播放燃烧弹的普通爆音。
        var area = new Area(center, radius, packets, RVP_IncendiaryData.nuclearGroundFire(),
                RVP_DamageFactor.nuclearGroundFire(), shooter, direct);
        ACTIVE.computeIfAbsent(level, key -> new ArrayList<>()).add(area);
        synchronize(level, area);
    }

    static float nuclearRadius(float radius) {
        return Float.isFinite(radius) && radius > 0 ? radius * .5f : 0;
    }

    /** 只分割网络快照，保留普通燃烧弹 64 格上限。88 格方片连角点也在半径 64 内。 */
    static List<S2CNapalmArea> nuclearSnapshots(ResourceLocation dimension, Vec3 center, float radius,
                                                long start, List<Surface> cells) {
        if (radius <= RVP_NapalmData.MAX_RADIUS) {
            return List.of(new S2CNapalmArea(dimension, UUID.randomUUID(), center, radius, start,
                    start + 200, List.copyOf(cells), true));
        }
        int x0 = Mth.floor(center.x), z0 = Mth.floor(center.z);
        record Tile(int x, int y, int z) {}
        var tiles = new HashMap<Tile, List<Surface>>();
        // 高度独立分片，保证坡地、深坑上的相对高度也不超过解码范围。
        for (Surface cell : cells) {
            var tile = new Tile(Math.floorDiv(cell.x()-x0,88), Mth.floor((cell.y()-center.y+56)/112),
                    Math.floorDiv(cell.z()-z0,88));
            tiles.computeIfAbsent(tile, k -> new ArrayList<>()).add(cell);
        }
        List<S2CNapalmArea> packets = new ArrayList<>(tiles.size());
        tiles.forEach((tile, samples) -> {
            var origin = new Vec3(x0 + tile.x()*88 + 44, center.y + tile.y()*112, z0 + tile.z()*88 + 44);
            packets.add(new S2CNapalmArea(dimension, UUID.randomUUID(), origin, RVP_NapalmData.MAX_RADIUS,
                    start, start + 200, List.copyOf(samples), true));
        });
        return List.copyOf(packets);
    }

    private static List<Surface> sample(ServerLevel level, Vec3 center, float radius) {
        List<Surface> cells = new ArrayList<>();
        int bottom = Math.max(level.getMinBuildHeight(), Mth.floor(center.y - MAX_DROP));
        // 从爆心所在高度向下采样，爆心上方的桥面或楼板不会接走下方的火场。
        int top = Math.min(level.getMaxBuildHeight() - 1, Mth.floor(center.y + 1e-4));
        var cursor = new BlockPos.MutableBlockPos();
        for (int x = Mth.floor(center.x - radius); x <= Mth.floor(center.x + radius); x++) {
            for (int z = Mth.floor(center.z - radius); z <= Mth.floor(center.z + radius); z++) {
                if (!insideDisk(center.x, center.z, radius, x + CELL_CENTER, z + CELL_CENTER)) continue;
                double y = findSurface(level, cursor, x, z, bottom, top, center.y + MAX_RISE);
                if (Double.isFinite(y)) cells.add(new Surface(x, z, y));
            }
        }
        return List.copyOf(cells);
    }

    static boolean insideDisk(double centerX, double centerZ, float radius, double x, double z) {
        double dx = x - centerX;
        double dz = z - centerZ;
        return dx * dx + dz * dz <= (double) radius * radius;
    }

    private static double findSurface(ServerLevel level, BlockPos.MutableBlockPos pos, int x, int z,
                                      int bottom, int top, double upperLimit) {
        // 只扫描已经驻留的区块，火场不触发区块加载。
        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) return Double.NaN;
        for (int y = top; y >= bottom; y--) {
            pos.set(x, y, z);
            var state = chunk.getBlockState(pos);
            if (!state.getFluidState().isEmpty()) return Double.NaN;
            var shape = state.getCollisionShape(level, pos);
            double surface = surfaceHeight(shape, y);
            if (surface != Double.NEGATIVE_INFINITY) return surface <= upperLimit ? surface : Double.NaN;
        }
        return Double.NaN;
    }

    static double surfaceHeight(net.minecraft.world.phys.shapes.VoxelShape shape, int y) {
        double surface = Double.NEGATIVE_INFINITY;
        for (AABB box : shape.toAabbs()) {
            if (box.minX <= CELL_CENTER && box.maxX >= CELL_CENTER
                    && box.minZ <= CELL_CENTER && box.maxZ >= CELL_CENTER) {
                surface = Math.max(surface, y + box.maxY);
            }
        }
        return surface;
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)) return;
        List<Area> areas = ACTIVE.get(level);
        if (areas == null) return;
        long now = level.getGameTime();
        areas.removeIf(area -> now >= area.packets.get(0).end());
        if (areas.isEmpty()) {
            ACTIVE.remove(level);
            return;
        }
        if (now % CONTACT_INTERVAL != 0) return;
        for (Area area : areas) {
            applyContact(level, area);
            if (now % VISIBILITY_INTERVAL == 0) synchronize(level, area);
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) ACTIVE.remove(level);
    }

    private static void applyContact(ServerLevel level, Area area) {
        Set<UUID> failedThisTick = new HashSet<>();
        for (Entity target : level.getEntitiesOfClass(Entity.class, area.bounds, RVP_NapalmAreas::eligible)) {
            if (!touchesFire(level, area, target)) continue;
            UUID id = target.getUUID();
            if (area.failedExposure.contains(id)
                    || !RVP_IncendiaryFire.tryIgniteFromGround(target, area.shooter, area.direct, area.burn, area.factors)) {
                failedThisTick.add(id);
            }
        }
        // 失败的概率只掷一次。离开后重新进入才开始一次新的接触。
        area.failedExposure = failedThisTick;
    }

    private static boolean eligible(Entity target) {
        if (target.isSpectator() || !target.isAlive() || target.isInWater()) return false;
        if (target instanceof AbstractVehicle vehicle) return !vehicle.isDestroyed();
        return target instanceof LivingEntity && !(target.getVehicle() instanceof AbstractVehicle);
    }

    private static boolean touchesFire(ServerLevel level, Area area, Entity target) {
        AABB box = target.getBoundingBox();
        double range = target instanceof AbstractVehicle ? 0.65 : 0.22;
        double foot = box.minY;
        Vec3 center = area.center;
        float radius = area.radius;
        var cursor = new BlockPos.MutableBlockPos();
        int minX = Math.max(Mth.floor(box.minX), Mth.floor(center.x - radius));
        int maxX = Math.min(Mth.floor(box.maxX - 1e-5), Mth.floor(center.x + radius));
        int minZ = Math.max(Mth.floor(box.minZ), Mth.floor(center.z - radius));
        int maxZ = Math.min(Mth.floor(box.maxZ - 1e-5), Mth.floor(center.z + radius));
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                Surface cell = area.byColumn.get(ChunkPos.asLong(x, z));
                if (cell == null || !contactHeight(foot, cell.y(), range)) continue;
                double contactX = Mth.clamp(center.x, Math.max(x, box.minX), Math.min(x + 1.0, box.maxX));
                double contactZ = Mth.clamp(center.z, Math.max(z, box.minZ), Math.min(z + 1.0, box.maxZ));
                if (!insideDisk(center.x, center.z, radius, contactX, contactZ)) continue;
                // 已被破坏或被水淹没的地表立即停止施加接触伤害。
                int support = Mth.floor(cell.y() - 1e-4);
                double current = findSurface(level, cursor, x, z, support - 1, support + 1, cell.y() + 1e-4);
                if (Math.abs(current - cell.y()) < 1e-3) return true;
            }
        }
        return false;
    }

    static boolean contactHeight(double foot, double surface, double tolerance) {
        return foot >= surface - 0.16 && foot <= surface + tolerance;
    }

    private static void synchronize(ServerLevel level, Area area) {
        double view = S2CNapalmArea.VIEW_DISTANCE + area.radius;
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(area.center) <= view * view && area.viewers.add(player)) {
                var recipient = PacketDistributor.PLAYER.with(() -> player);
                for (var packet : area.packets) RVP_Network.CHANNEL.send(recipient, packet);
            }
        }
    }

    private static final class Area {
        /** 用于本地显示、范围及存活时间的不可变快照。 */
        final Vec3 center;
        final float radius;
        final List<S2CNapalmArea> packets;
        final RVP_IncendiaryData burn;
        @Nullable final RVP_DamageFactor factors;
        @Nullable final Entity shooter;
        /** 原始事件只用于对局归属，独立存档不保存。 */
        @Nullable final Entity direct;
        /** 按列寻址避免每个目标遍历全火场。 */
        final Long2ObjectOpenHashMap<Surface> byColumn = new Long2ObjectOpenHashMap<>();
        /** 粗筛本火场周边实体。 */
        final AABB bounds;
        /** 记录连接实例，玩家重连可收到当前仍有效的火场。 */
        final Set<ServerPlayer> viewers = new HashSet<>();
        /** 本次停留中掷骰失败的目标。 */
        Set<UUID> failedExposure = Set.of();

        Area(Vec3 center, float radius, List<S2CNapalmArea> packets, RVP_IncendiaryData burn, @Nullable RVP_DamageFactor factors,
             @Nullable Entity shooter, @Nullable Entity direct) {
            this.center = center;
            this.radius = radius;
            this.packets = packets;
            this.burn = burn;
            this.factors = factors;
            this.shooter = shooter;
            // 沿用创建时的对局身份。
            this.direct = org.ywzj.rvp.iff.api.RVP_IffApi.identityOf(direct) == null ? null : direct;
            double low = center.y, high = center.y;
            for (var packet : packets) for (Surface cell : packet.surfaces()) {
                byColumn.put(ChunkPos.asLong(cell.x(), cell.z()), cell);
                low = Math.min(low, cell.y());
                high = Math.max(high, cell.y());
            }
            bounds = new AABB(center.x - radius, low - 1, center.z - radius,
                    center.x + radius, high + 1, center.z + radius);
        }
    }
}
