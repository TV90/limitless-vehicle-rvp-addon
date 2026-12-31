package org.ywzj.rvp.ecm;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.ywzj.vehicle.api.event.VehicleFireEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.uav.RVP_LinkedUavStateTable;
import org.ywzj.rvp.vehicle.BoneEcmActiveConfig;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 主动 ECM 对部署式车载无人机的干扰状态管理（默认 5 秒、20 格球）。
 *
 * <p><b>时间基准</b>：服务端只按服务端 Tick 递减整数剩余刻，客户端只按客户端 Tick 递减本地镜像，
 * 不跨世界比较 {@code level.getGameTime()} 或毫秒时间戳，避免不同维度/不同世界刻导致干扰时间
 * 永久驻留或延迟结束。客户端本地计数到 0 自动清除，即使收包丢失也不会一直残留。</p>
 *
 * <p>干扰期间由服务端权威阻断运动输入（{@code ControlUnitMixin}/Gunner 移动动作/盘旋飞控）
 * 与武器开火（{@code VehicleFireEvent.Pre} 及 RVP 武器入口），客户端接收状态后给乘坐该
 * 无人载具的画面叠加轻微雪花滤镜。</p>
 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_UavJamManager {

    /** 单次干扰默认时长（tick）：5 秒。 */
    public static final int DEFAULT_JAM_DURATION_TICKS = 100;
    /** 单次干扰默认球半径（格/米）。 */
    public static final double DEFAULT_JAM_RADIUS = 20.0;
    /** 服务端向追踪客户端刷新剩余时长的间隔（tick）。 */
    private static final int SYNC_INTERVAL_TICKS = 10;

    /** 服务端权威干扰条目。 */
    private static final class ServerJam {
        /** 目标子车 UUID，供实体重载后重新解析。 */
        final UUID vehicleUuid;
        /** 最近一次解析到的实体 ID，供客户端状态下标使用。 */
        int entityId;
        /** 最近一次所在维度，实体跨维后会在解析时更新。 */
        ResourceKey<Level> dimension;
        /** 剩余干扰 Tick，按服务端 Tick 递减。 */
        int remainingTicks;
        /** 距下一次向追踪客户端刷新剩余时长的计数。 */
        int syncCounter;

        ServerJam(UUID vehicleUuid, int entityId, ResourceKey<Level> dimension, int remainingTicks) {
            this.vehicleUuid = vehicleUuid;
            this.entityId = entityId;
            this.dimension = dimension;
            this.remainingTicks = remainingTicks;
        }
    }

    /** 服务端权威干扰表：载具 UUID → 状态。 */
    private static final Map<UUID, ServerJam> SERVER_JAMS = new ConcurrentHashMap<>();
    /** 客户端镜像表：载具实体 ID → 剩余 Tick（客户端本地递减，不依赖世界刻）。 */
    private static final Map<Integer, Integer> CLIENT_JAMS = new ConcurrentHashMap<>();

    private RVP_UavJamManager() {
    }

    /* ==================== 查询 ==================== */

    /** 该载具当前是否处于主动 ECM 干扰状态；客户端查本地镜像，服务端查权威表。 */
    public static boolean isJammed(@Nullable AbstractVehicle vehicle) {
        if (vehicle == null) {
            return false;
        }
        if (vehicle.level().isClientSide()) {
            return isClientJammed(vehicle.getId());
        }
        return isServerJammed(vehicle.getUUID());
    }

    /** 服务端权威查询（按载具 UUID）。 */
    public static boolean isServerJammed(@Nullable UUID vehicleUuid) {
        if (vehicleUuid == null) {
            return false;
        }
        ServerJam jam = SERVER_JAMS.get(vehicleUuid);
        return jam != null && jam.remainingTicks > 0;
    }

    /** 服务端权威查询（按实体）。 */
    public static boolean isServerJammed(@Nullable AbstractVehicle vehicle) {
        return vehicle != null && isServerJammed(vehicle.getUUID());
    }

    /** 客户端镜像查询。 */
    public static boolean isClientJammed(int entityId) {
        Integer remaining = CLIENT_JAMS.get(entityId);
        return remaining != null && remaining > 0;
    }

    /** 当前剩余干扰 Tick（客户端读镜像，服务端读权威剩余；无干扰返回 0）。 */
    public static int getRemainingTicks(@Nullable AbstractVehicle vehicle) {
        if (vehicle == null) {
            return 0;
        }
        if (vehicle.level().isClientSide()) {
            return Math.max(0, CLIENT_JAMS.getOrDefault(vehicle.getId(), 0));
        }
        ServerJam jam = SERVER_JAMS.get(vehicle.getUUID());
        return jam == null ? 0 : Math.max(0, jam.remainingTicks);
    }

    /* ==================== 服务端施加 ==================== */

    /**
     * 对 ECM 载具周围 {@code config.uavJamRadius()} 球内的敌对部署式子车施加干扰。
     * 已处于干扰中的子车不刷新时长，避免干扰源持续激活把 5 秒无限续期。
     *
     * @return 本次新进入干扰的无人机数量
     */
    public static int jamNearbyUavs(AbstractVehicle ecmVehicle, @Nullable Entity operator,
                                    @Nullable BoneEcmActiveConfig config) {
        if (ecmVehicle == null || config == null || ecmVehicle.level().isClientSide()) {
            return 0;
        }
        int duration = config.uavJamDurationTicks();
        double radius = config.uavJamRadius();
        if (duration <= 0 || radius <= 0.0) {
            return 0;
        }
        double radiusSqr = radius * radius;
        var center = ecmVehicle.position();
        var box = ecmVehicle.getBoundingBox().inflate(radius);
        var candidates = ecmVehicle.level().getEntitiesOfClass(AbstractVehicle.class, box,
                candidate -> candidate != ecmVehicle && candidate.isAlive() && !candidate.isDestroyed()
                        && candidate.position().distanceToSqr(center) <= radiusSqr
                        && RVP_LinkedUavStateTable.isDeployableUavInstance(candidate));
        int started = 0;
        for (AbstractVehicle uav : candidates) {
            // 子弹车位于 ECM 自身 20 米球内且敌我判定允许时施加干扰。
            if (!RVP_UavJamIff.canJam(ecmVehicle, operator, uav)) {
                continue;
            }
            if (applyJam(uav, duration)) {
                started++;
            }
        }
        return started;
    }

    /** 对单个部署式子车施加干扰；已干扰中不重置剩余时长。 */
    private static boolean applyJam(AbstractVehicle uav, int durationTicks) {
        if (uav == null || uav.level().isClientSide() || durationTicks <= 0) {
            return false;
        }
        UUID uuid = uav.getUUID();
        ServerJam existing = SERVER_JAMS.get(uuid);
        if (existing != null && existing.remainingTicks > 0) {
            return false;
        }
        ServerJam jam = new ServerJam(uuid, uav.getId(), uav.level().dimension(), durationTicks);
        SERVER_JAMS.put(uuid, jam);
        // 立即清空已锁存的运动/功能输入，配合输入入口与开火门阻断干扰期响应。
        uav.getDriverControlUnit().reset();
        syncToTracking(uav, durationTicks);
        return true;
    }

    /* ==================== 服务端/客户端 Tick ==================== */

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START) {
            return;
        }
        MinecraftServer server = event.getServer();
        if (server == null || SERVER_JAMS.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, ServerJam>> iterator = SERVER_JAMS.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, ServerJam> entry = iterator.next();
            ServerJam jam = entry.getValue();
            if (jam.remainingTicks > 0) {
                jam.remainingTicks--;
            }
            AbstractVehicle uav = resolve(server, jam);
            if (uav != null && (uav.isRemoved() || uav.isDestroyed())) {
                iterator.remove();
                broadcastClear(server, jam.entityId);
                continue;
            }
            if (jam.remainingTicks <= 0) {
                iterator.remove();
                if (uav != null) {
                    syncToTracking(uav, 0);
                } else {
                    broadcastClear(server, jam.entityId);
                }
                continue;
            }
            if (uav != null) {
                // 每刻开始前清零控制输入，防止其它来源在干扰期写入运动字段。
                uav.getDriverControlUnit().reset();
                jam.entityId = uav.getId();
                jam.dimension = uav.level().dimension();
                jam.syncCounter++;
                if (jam.syncCounter >= SYNC_INTERVAL_TICKS) {
                    jam.syncCounter = 0;
                    syncToTracking(uav, jam.remainingTicks);
                }
            }
        }
    }

    /** 客户端 Tick：本地递减镜像剩余刻，归零即移除；不读取世界 gameTime。 */
    public static void tickClient() {
        if (CLIENT_JAMS.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<Integer, Integer>> iterator = CLIENT_JAMS.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Integer, Integer> entry = iterator.next();
            int remaining = entry.getValue() - 1;
            if (remaining <= 0) {
                iterator.remove();
            } else {
                entry.setValue(remaining);
            }
        }
    }

    /** 客户端收包写入镜像：<=0 立即清除，避免残余状态常驻。 */
    public static void applyClientSync(int entityId, int remainingTicks) {
        if (remainingTicks <= 0) {
            CLIENT_JAMS.remove(entityId);
        } else {
            CLIENT_JAMS.put(entityId, remainingTicks);
        }
    }

    /** 玩家开始追踪载具时补发当前干扰剩余，避免漏收开始包。 */
    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (!(event.getTarget() instanceof AbstractVehicle uav)
                || !(event.getEntity() instanceof ServerPlayer player)
                || uav.level().isClientSide()) {
            return;
        }
        ServerJam jam = SERVER_JAMS.get(uav.getUUID());
        if (jam != null && jam.remainingTicks > 0) {
            RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new org.ywzj.rvp.network.S2CUavJamSync(uav.getId(), jam.remainingTicks));
        }
    }

    /** 换世界/断线清理客户端镜像。 */
    public static void clearClientState() {
        CLIENT_JAMS.clear();
    }

    /** 服务端停止/清理时释放全部运行期干扰状态。 */
    public static void clearServerState() {
        SERVER_JAMS.clear();
    }

    /* ==================== 同步辅助 ==================== */

    @Nullable
    private static AbstractVehicle resolve(MinecraftServer server, ServerJam jam) {
        ServerLevel level = server.getLevel(jam.dimension);
        if (level != null) {
            Entity entity = level.getEntity(jam.vehicleUuid);
            if (entity instanceof AbstractVehicle uav) {
                return uav;
            }
        }
        // 跨维度或维度记录过期时按 UUID 在所有维度回退查找一次（仅受干扰中的少量子车）。
        for (ServerLevel candidate : server.getAllLevels()) {
            if (candidate == level) {
                continue;
            }
            Entity entity = candidate.getEntity(jam.vehicleUuid);
            if (entity instanceof AbstractVehicle uav) {
                return uav;
            }
        }
        return null;
    }

    private static void syncToTracking(AbstractVehicle uav, int remainingTicks) {
        var msg = new org.ywzj.rvp.network.S2CUavJamSync(uav.getId(), remainingTicks);
        RVP_Network.CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> uav), msg);
        // 明确补发给车上乘员（骑乘中的客户端一定应收到状态）。
        for (Entity passenger : uav.getPassengers()) {
            if (passenger instanceof ServerPlayer player) {
                RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
            }
        }
    }

    private static void broadcastClear(MinecraftServer server, int entityId) {
        var msg = new org.ywzj.rvp.network.S2CUavJamSync(entityId, 0);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
        }
    }

    /** 统一开火门：干扰期间禁止该无人载具的所有武器（含本体武器）成功发射。 */
    @SubscribeEvent
    public static void onVehicleFirePre(VehicleFireEvent.Pre event) {
        if (isJammed(event.getVehicle())) {
            event.setCanceled(true);
        }
    }
}
