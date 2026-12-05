package org.ywzj.rvp.network.remotevisibility;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BombEntity;
import org.ywzj.rvp.entity.projectile.RVP_BulletEntity;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.entity.projectile.RVP_RocketEntity;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.radar.RVP_ExternalRadarLinkHelper;
import org.ywzj.rvp.radar.RVP_RadarScanHelper;
import org.ywzj.rvp.server.remotevisibility.RVP_EntityTrackingRange;
import org.ywzj.vehicle.api.entity.RemoteTickEntity;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.weapon.MissileEntity;
import org.ywzj.vehicle.entity.weapon.RocketEntity;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.weapon.seeker.Radar;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 负责弹药超视距视觉授权、燃烧状态同步和 RVP 远程弹药实体克隆补充。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_RemoteAmmoVisualBroadcastService {
    /** 弹药视觉完整集合的同步周期，单位 tick。 */
    private static final int SYNC_INTERVAL_TICK = 5;
    /** 无条件弹药可视边界，单位格。 */
    private static final double UNCONDITIONAL_RANGE = 64.0D * 16.0D;
    /** 弹药超视距视觉最远边界，单位格。 */
    private static final double EXTENDED_RANGE = 256.0D * 16.0D;
    /** 无条件弹药可视边界平方。 */
    private static final double UNCONDITIONAL_RANGE_SQ = UNCONDITIONAL_RANGE * UNCONDITIONAL_RANGE;
    /** 弹药超视距视觉最远边界平方。 */
    private static final double EXTENDED_RANGE_SQ = EXTENDED_RANGE * EXTENDED_RANGE;
    /** 弹药进入超视距视觉所需的最低离地高度，单位格。 */
    private static final double MIN_AGL = 10.0D;  // 2026-10-04 用户定版：100 → 10（掠海弹可见）

    private record AmmoSnapshots(
            /** 可在客户端远距渲染的弹药。 */ List<Entity> visible,
            /** 客户端渲染或雷达需要的远距实体。 */ List<Entity> clones) {}

    private RVP_RemoteAmmoVisualBroadcastService() {
    }

    /** 在服务端 Tick 末尾向乘载具玩家发送弹药视觉完整集合。 */
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END
                || event.getServer().getTickCount() % SYNC_INTERVAL_TICK != 0) {
            return;
        }
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            if (!(player.getVehicle() instanceof AbstractVehicle)) {
                continue;
            }
            AmmoSnapshots snapshots = collectEligible(player);
            // 调用 RVP 网络通道，向当前玩家发送服务端权威的弹药视觉完整集合。
            RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new S2CRemoteAmmoVisualSnapshot(player.serverLevel().dimension().location(),
                            snapshots.visible().stream().map(Entity::getId).collect(java.util.stream.Collectors.toSet()),
                            collectMotorBurnRemainingTicks(snapshots.visible())));
            S2CRemoteAmmoEntitySnapshot packet = buildPacket(player.serverLevel(), snapshots.clones());
            if (!packet.entries().isEmpty()) {
                // 调用 RVP 网络通道，补充创建客户端尚未追踪的远程弹药克隆，不触碰本体载具渲染快照。
                RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
            }
        }
    }

    /** 从已加载弹药收集远距视觉授权和雷达使用的实体快照。 */
    private static AmmoSnapshots collectEligible(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        AbstractVehicle playerVehicle = (AbstractVehicle) player.getVehicle();
        Set<Integer> radarDetectedIds = new HashSet<>();
        List<RadarUnit> missileRadars = new ArrayList<>();
        collectRadarContacts(playerVehicle, radarDetectedIds, missileRadars);
        // 调用 RVP 外部雷达链路，将授权中继的探测记录和导弹扫描包络并入当前观察者。
        RVP_ExternalRadarLinkHelper.getLinkedRelayVehicle(playerVehicle)
                .ifPresent(relay -> collectRadarContacts(relay, radarDetectedIds, missileRadars));

        List<Entity> visible = new ArrayList<>();
        List<Entity> clones = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (!entity.isAlive() || !isSupportedType(entity)) {
                continue;
            }
            double dx = entity.getX() - player.getX();
            double dz = entity.getZ() - player.getZ();
            double distanceSq = dx * dx + dz * dz;
            // 调用每玩家实际跟踪范围与重叠区计算，只在接近近远交接时准备远距对象。
            double handoverDistance = RVP_EntityTrackingRange.resolve(player, entity);
            if (distanceSq < RVP_EntityTrackingRange.preparationDistanceSquared(handoverDistance)
                    || distanceSq > EXTENDED_RANGE_SQ
                    || entity instanceof RVP_BulletEntity && distanceSq > UNCONDITIONAL_RANGE_SQ) {
                continue;
            }
            boolean canRender = isVisuallyEligible(player, level, entity, distanceSq, radarDetectedIds);
            if (canRender) {
                visible.add(entity);
            }
            // 调用雷达照射包络准备导弹快照，客户端收到后再按实际扫描扇区决定是否生成航迹。
            if (canRender || RVP_RadarScanHelper.isMissileTarget(entity) && missileRadars.stream()
                    .anyMatch(radar -> RVP_RadarScanHelper.isWithinIlluminationEnvelope(radar, entity))) {
                clones.add(entity);
            }
        }
        return new AmmoSnapshots(visible, clones);
    }

    /** 收集指定载具已开启雷达的发现记录和可探测导弹的雷达。 */
    private static void collectRadarContacts(AbstractVehicle radarVehicle, Set<Integer> detectedIds,
                                             List<RadarUnit> missileRadars) {
        boolean radarOperational = !radarVehicle.isDestroyed() && radarVehicle.hasPower();
        for (PartUnit<?> partUnit : radarVehicle.getPartUnits()) {
            if (!(partUnit instanceof RadarUnit radarUnit) || !radarUnit.isOn()) {
                continue;
            }
            // 调用雷达的载具专用配置，避免仅扫描载具的雷达额外授权导弹快照。
            if (radarOperational && !RVP_RadarScanHelper.isVehicleOnly(radarUnit)) {
                missileRadars.add(radarUnit);
            }
            detectedIds.addAll(radarUnit.getDetectedEntities().keySet());
            // 调用本体雷达扫描，补齐雷达当前扇区内尚未写入缓存的弹药目标。
            Radar.scanTargets(radarVehicle, radarUnit.worldRadarPosition(), radarUnit.getMaxScanDistance(), pos -> {
                net.minecraft.world.phys.Vec2 aimRot = radarUnit.aimRot(pos);
                return aimRot.y >= radarUnit.getYRotMin() && aimRot.y <= radarUnit.getYRotMax();
            }).forEach(entity -> detectedIds.add(entity.getId()));
        }
    }

    /** 构造全部已授权弹药的克隆数据，使远程弹体在实际卸载边界前准备好显示对象。 */
    private static S2CRemoteAmmoEntitySnapshot buildPacket(ServerLevel level, List<Entity> eligible) {
        List<S2CRemoteAmmoEntitySnapshot.Entry> entries = new ArrayList<>();
        for (Entity entity : eligible) {
            CompoundTag data = new CompoundTag();
            // 调用本体实体保存接口，复制远程克隆创建所需的基础状态。
            entity.saveWithoutId(data);
            if (entity instanceof RemoteTickEntity remoteTickEntity) {
                // 调用本体远程 Tick 数据接口，保留弹药客户端外推所需的扩展状态。
                remoteTickEntity.writeData(data);
            }
            // 弹药不是远程载具，只发送弹体状态，不附带本体载具渲染数据。
            entries.add(new S2CRemoteAmmoEntitySnapshot.Entry(
                    entity.getId(), EntityType.getKey(entity.getType()), entity.position(),
                    entity.getDeltaMovement(), data));
        }
        return new S2CRemoteAmmoEntitySnapshot(level.dimension().location(), entries);
    }

    /** 判断实体是否属于弹药超视距视觉支持类型。 */
    private static boolean isSupportedType(Entity entity) {
        return entity instanceof MissileEntity
                || entity instanceof RocketEntity
                || entity instanceof RVP_BulletEntity
                || entity instanceof RVP_MissileEntity
                || entity instanceof RVP_RocketEntity
                || entity instanceof RVP_BombEntity;
    }

    /** 判断导弹或火箭发动机在当前服务端 tick 是否仍在燃烧。 */
    private static boolean isMotorBurning(Entity entity) {
        if (entity instanceof RVP_BaseBullet bullet) {
            return bullet.isMotorBurningNow();
        }
        if (entity instanceof MissileEntity missile) {
            int motorTick = missile.tickCount - missile.coldLaunchTimeTick;
            return motorTick >= 0 && motorTick <= missile.motorBurnTime;
        }
        if (entity instanceof RocketEntity rocket) {
            return rocket.tickCount <= rocket.motorBurnTime;
        }
        return false;
    }

    /**
     * 收集燃烧中弹药的剩余燃烧时间，供超视距客户端让固体发动机凝结云保持期绑定真实燃尽时刻。
     * 映射存在即代表仍在燃烧；值为 0 表示当前正处于燃尽边界 Tick。
     */
    private static Map<Integer, Integer> collectMotorBurnRemainingTicks(List<Entity> eligible) {
        Map<Integer, Integer> result = new LinkedHashMap<>();
        for (Entity entity : eligible) {
            if (!isMotorBurning(entity)) {
                continue;
            }
            result.put(entity.getId(), remainingMotorBurnTicks(entity));
        }
        return result;
    }

    /** 解析一枚受支持弹药距最后燃尽的剩余 Tick，并钳制到快照协议允许范围。 */
    private static int remainingMotorBurnTicks(Entity entity) {
        int remainingTicks;
        if (entity instanceof RVP_BaseBullet bullet) {
            // 调用 RVP 弹体燃烧窗口出口，使远程凝结云与一级/二脉冲的最晚燃尽时刻一致。
            remainingTicks = bullet.ticksUntilMotorStopsBurning();
        } else if (entity instanceof MissileEntity missile) {
            int motorTick = missile.tickCount - missile.coldLaunchTimeTick;
            remainingTicks = (int) Math.ceil(missile.motorBurnTime - motorTick);
        } else if (entity instanceof RocketEntity rocket) {
            remainingTicks = (int) Math.ceil(rocket.motorBurnTime - rocket.tickCount);
        } else {
            remainingTicks = 0;
        }
        return Math.max(0, Math.min(remainingTicks,
                S2CRemoteAmmoVisualSnapshot.MAX_MOTOR_BURN_REMAINING_TICKS));
    }

    /** 视觉授权按距离、归属、已有雷达发现和实际地表高度判定。 */
    private static boolean isVisuallyEligible(ServerPlayer player, ServerLevel level, Entity entity,
                                              double distanceSq, Set<Integer> radarDetectedIds) {
        if (distanceSq > UNCONDITIONAL_RANGE_SQ
                && !isOwnAmmo(player, entity) && !radarDetectedIds.contains(entity.getId())) {
            return false;
        }
        int groundY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                entity.getBlockX(), entity.getBlockZ());
        return entity.getY() - groundY >= MIN_AGL;
    }

    /** 判断弹药是否由当前玩家或其所乘载具发射。 */
    private static boolean isOwnAmmo(ServerPlayer player, Entity entity) {
        if (!(entity instanceof net.minecraft.world.entity.projectile.Projectile projectile)) {
            return false;
        }
        if (projectile.getOwner() == player) {
            return true;
        }
        return entity instanceof RVP_BaseBullet bullet
                && player.getVehicle() instanceof AbstractVehicle playerVehicle
                && bullet.getShooterVehicle() == playerVehicle;
    }
}
