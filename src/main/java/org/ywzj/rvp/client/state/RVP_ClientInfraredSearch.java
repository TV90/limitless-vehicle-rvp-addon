package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.render.remotevisibility.RVP_RemoteAmmoVisualRenderer;
import org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteViewDistance;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.guidance.RVP_InfraredSearchConfidence;
import org.ywzj.rvp.guidance.RVP_OpticalTargeting;
import org.ywzj.rvp.vehicle.BoneInfraredSearchConfig;
import org.ywzj.rvp.vehicle.BoneModuleType;
import org.ywzj.rvp.weapon.damage.RVP_VehicleHitboxFactorManager;
import org.ywzj.vehicle.entity.misc.VehiclePart;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.weapon.MissileEntity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 本地被动红外搜索，世界标记与战术地图共用一份接触缓存。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_ClientInfraredSearch {
    /** 每个目标每五刻检查一次，按实体 ID 分摊长射线。 */
    private static final int SCAN_PERIOD = 5;
    /** 本地载具当前探测到的真实实体，以 ID 去重。 */
    private static final Map<Integer, Contact> CONTACTS = new HashMap<>();
    /** 更换观测载具时清空上一架飞机的接触。 */
    private static AbstractVehicle observer;
    /** 上次完成搜索的世界刻，暂停时保持接触画面。 */
    private static long lastScanTick = Long.MIN_VALUE;

    private RVP_ClientInfraredSearch() {}

    public enum Kind {
        FRIENDLY_VEHICLE, OTHER_VEHICLE, MISSILE
    }

    public record Contact(Entity entity, Kind kind) {}

    public static boolean hasEodas(AbstractVehicle vehicle) {
        for (var mount : devices(vehicle)) {
            if (mount.type() == BoneModuleType.EODAS) return true;
        }
        return false;
    }

    public static boolean hasActiveEodas(AbstractVehicle vehicle) {
        for (var mount : devices(vehicle)) {
            if (mount.type() == BoneModuleType.EODAS && isActive(vehicle, mount)) return true;
        }
        return false;
    }

    public static Iterable<Contact> contacts() {
        if (CONTACTS.isEmpty() || observer == null || observer != currentVehicle()
                || !hasActiveSearchDevice(observer)) return List.of();
        return CONTACTS.values();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var vehicle = currentVehicle();
        if (vehicle != observer) {
            CONTACTS.clear();
            observer = vehicle;
            lastScanTick = Long.MIN_VALUE;
        }
        if (vehicle == null || !(vehicle.level() instanceof ClientLevel level)) return;

        // 使用本项目的损伤同步侧表，损坏的设备立即离开扫描。
        var active = devices(vehicle).stream().filter(mount -> isActive(vehicle, mount)).toList();
        if (active.isEmpty()) {
            CONTACTS.clear();
            return;
        }

        long gameTime = level.getGameTime();
        if (lastScanTick == gameTime) return;
        lastScanTick = gameTime;
        int phase = Math.floorMod(gameTime, SCAN_PERIOD);
        CONTACTS.entrySet().removeIf(entry -> shouldSample(entry.getKey(), phase)
                || !entry.getValue().entity().isAlive() || level.getEntity(entry.getKey()) != entry.getValue().entity());
        var inverseRotation = vehicle.rotYXZ().invert();
        var mounts = active.stream().map(mount -> new ScanOrigin(mount.config(), mount.origin(vehicle))).toList();
        List<AbstractVehicle> foreground = new ArrayList<>();
        List<Entity> targets = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == vehicle || !entity.isAlive() || level.getEntity(entity.getId()) != entity) continue;
            if (entity instanceof AbstractVehicle other) {
                if (other.remote) continue;
                foreground.add(other);
                if (other.isDestroyed() || other instanceof VehiclePart) continue;
            } else if (!isMissile(entity)) continue;
            if (shouldSample(entity.getId(), phase)) targets.add(entity);
        }

        for (Entity target : targets) {
            Vec3 center = target.getBoundingBox().getCenter();
            // 用本项目原生视距边界，独立于镜头 FOV 和超视距替身显示。
            if (RVP_ClientRemoteViewDistance.isBeyondClientRange(center)
                    || !level.getChunkSource().hasChunk(target.getBlockX() >> 4, target.getBlockZ() >> 4)) continue;
            for (ScanOrigin mount : mounts) {
                Vec3 offset = center.subtract(mount.origin());
                if (!mount.config().contains(offset, inverseRotation)) continue;
                var view = new RVP_OpticalTargeting.View(mount.origin(), offset.normalize());
                double base = baseScore(target, view, offset.length());
                // 即使五点全清也不能识别时，省去地形和遮蔽物射线。
                if (!RVP_InfraredSearchConfidence.detects(base, 1.0)) continue;
                var sight = RVP_OpticalTargeting.sampleVisibility(vehicle, view, target, foreground,
                        point -> hasLoadedPath(level, view.origin(), point));
                if (RVP_InfraredSearchConfidence.detects(base, sight.confidence())) {
                    CONTACTS.put(target.getId(), new Contact(target, kind(vehicle, target)));
                    break;
                }
            }
        }
    }

    private static boolean shouldSample(int entityId, int phase) {
        return Math.floorMod(entityId, SCAN_PERIOD) == phase;
    }

    /** 一个可用设备的扫描原点和边界，每轮只解析一次。 */
    private record ScanOrigin(BoneInfraredSearchConfig config, Vec3 origin) {}

    private static @Nullable AbstractVehicle currentVehicle() {
        var player = Minecraft.getInstance().player;
        return player != null && player.getVehicle() instanceof AbstractVehicle vehicle && !vehicle.isDestroyed()
                ? vehicle : null;
    }

    private static List<BoneInfraredSearchConfig.Mount> devices(AbstractVehicle vehicle) {
        // 与服务端受击和调试共用同一份车包配置。
        return RVP_VehicleHitboxFactorManager.INSTANCE.resolveInfraredSearchDevices(vehicle);
    }

    private static boolean hasActiveSearchDevice(AbstractVehicle vehicle) {
        for (var mount : devices(vehicle)) {
            if (isActive(vehicle, mount)) return true;
        }
        return false;
    }

    private static boolean isActive(AbstractVehicle vehicle, BoneInfraredSearchConfig.Mount mount) {
        // 复用模块失效广播和维修后的空状态快照。
        return RVP_ClientBoneModuleState.isModuleActive(vehicle.getId(), mount.bone(), mount.type());
    }

    private static boolean isMissile(Entity entity) {
        return entity instanceof MissileEntity
                || entity instanceof RVP_BaseBullet bullet && bullet.isMissile()
                && !RVP_RemoteAmmoVisualRenderer.isVisualOnlyRvpAmmo(bullet);
    }

    private static double baseScore(Entity entity, RVP_OpticalTargeting.View view, double distance) {
        if (entity instanceof AbstractVehicle vehicle) {
            // 用本体同步的节流阀和发动机状态，再用固定参考投影计算尺寸。
            double heat = vehicle instanceof FixedWingVehicle wing
                    ? RVP_InfraredSearchConfidence.fixedWingHeat(wing.getDeltaMovement().length(),
                            wing.getThrottleLevel(), wing.hasPower())
                    : RVP_InfraredSearchConfidence.vehicleHeat(distance, vehicle.isEngineOn());
            return RVP_InfraredSearchConfidence.vehicleBase(
                    RVP_OpticalTargeting.scopeApparentSize(vehicle, view, 1.0F), heat);
        }
        // 使用两类导弹各自的燃烧时钟，保留 RVP 的二脉冲和冷发射语义。
        boolean burning = entity instanceof RVP_BaseBullet missile
                ? missile.isMotorBurningNow() : entity instanceof MissileEntity lvMissile && lvMissile.isMotorBurning();
        return RVP_InfraredSearchConfidence.missileBase(distance, entity.getDeltaMovement().length(), burning);
    }

    private static Kind kind(AbstractVehicle vehicle, Entity target) {
        if (!(target instanceof AbstractVehicle other)) return Kind.MISSILE;
        var a = vehicle.getDriver();
        var b = other.getDriver();
        // 共享阵营判定原语，同 faction 炮手单独匹配。
        boolean friendly = a != null && b != null && RVP_EcmIff.areTeamsAllied(a.getTeam(), b.getTeam())
                || a instanceof GunnerEntity first && b instanceof GunnerEntity second
                && first.getProfileFaction() == second.getProfileFaction();
        return friendly ? Kind.FRIENDLY_VEHICLE : Kind.OTHER_VEHICLE;
    }

    /** 按 X/Z 区块遍历整条射线，未知区块不会被当地形空气处理。 */
    private static boolean hasLoadedPath(ClientLevel level, Vec3 start, Vec3 end) {
        double toChunks = 1.0 / 16.0;
        return BlockGetter.traverseBlocks(start.multiply(toChunks, 0, toChunks), end.multiply(toChunks, 0, toChunks),
                level, (world, pos) -> world.getChunkSource().hasChunk(pos.getX(), pos.getZ()) ? null : Boolean.FALSE,
                world -> Boolean.TRUE);
    }
}
