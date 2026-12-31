package org.ywzj.rvp.radar;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess;
import org.ywzj.rvp.countermeasure.RVP_Decoy;
import org.ywzj.rvp.countermeasure.RVP_DecoyEntity;
import org.ywzj.rvp.countermeasure.RVP_EnumCountermeasureType;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BulletEntity;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.ext.RadarUnitDataExt;
import org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileTargets;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.entity.weapon.BulletEntity;
import org.ywzj.vehicle.entity.weapon.MissileEntity;
import org.ywzj.vehicle.vehicle.part.RadarUnit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * 雷达探测公共工具（RVP_RadarScanService 服务端扫描与
 * RVP_ClientRadarTickHandler 客户端玩家探测共用，保持过滤/补入逻辑一致）。
 *
 * <p>逻辑与被删 {@code RadarUnitMixin} 中同名私有方法一致：RVP 弹体按
 * "最大探测距离 × 信号尺寸"缩放补入雷达探测表，本体弹体与不可探测弹体被过滤。</p>
 */
public final class RVP_RadarScanHelper {

    private RVP_RadarScanHelper() {
    }

    /**
     * scan_sea 海面搜索模式的 RCS 门槛：目标 RCS 综合值
     * （{@link RVP_AspectRcs#combinedFactor}，2026-10-03 起不封顶）≥ 此值即视为大型水面目标
     * （舰船 500~1000），开启 {@code scan_sea} 的雷达可绕过最低扫描高度门扫描与锁定；
     * 地面目标（RCS ~1）不会误触发。
     */
    public static final float SCAN_SEA_RCS_THRESHOLD = 500.0F;

    /**
     * 雷达是否配置为仅扫描/跟踪载具（雷达参数 {@code scan_vehicle_only=true}）。
     * 为 true 时扫描与接触保活只保留 {@link org.ywzj.vehicle.entity.vehicle.AbstractVehicle}
     * 目标，排除弹药、箔条干扰物等非载具实体。
     */
    public static boolean isVehicleOnly(RadarUnit radar) {
        RadarUnitData data = radar.getData();
        return data instanceof RadarUnitDataExt ext && ext.ywzj_rvp$isScanVehicleOnly();
    }

    /** 识别适用导弹雷达规则的本体和 RVP 实体，以及它们的远距克隆。 */
    public static boolean isMissileTarget(Entity target) {
        return target instanceof MissileEntity || target instanceof RVP_MissileEntity;
    }

    public static boolean isWithinScanHeight(RadarUnit radar, Vec3 targetPos) {
        return isWithinScanHeight(radar, null, targetPos);
    }

    /**
     * 照射包络判定（2026-10-06 中继二次修复）：雷达开机且目标处于其探测包络内即视为正被照射/跟踪。
     * <p>与瞬时探测表口径（{@code radarCurrentlyDetects}）的区别：<b>不做"目标在当前碟位扇区内"
     * 与跟踪线的瞬态检查</b>——探测表受扇区/超时修剪，脱锁后碟回扫掠会把目标从表里剪掉（一拍
     * 瞬时断），导致 ARH/AIR 中继支持间歇/常断；TWS 语义下航迹本应跨扇区保持。保留物理包络：
     * 距离（弹体按分角度信号缩放、载具按 aspect 隐身缩减）、扫描高度门、安装方位限位。</p>
     * 消费点：ARH/AIR 中继支持链（{@code RVP_MissileEntity.rvp$hasActiveSeekerSupportForDesignatedTarget}）。
     */
    public static boolean isWithinIlluminationEnvelope(RadarUnit radar, Entity target) {
        if (radar == null || target == null || !radar.isOn() || !target.isAlive()) {
            return false;
        }
        Vec3 radarPos = radar.worldRadarPosition();
        Vec3 targetPos = target.getBoundingBox().getCenter();
        double maxDistance = radar.getMaxScanDistance();
        if (target instanceof RVP_BaseBullet bullet) {
            // 来袭弹药目标：不可探测弹直接排除；可探测弹按分角度信号缩放有效距离
            if (!bullet.isRadarDetectableAmmo()) {
                return false;
            }
            maxDistance *= bullet.getRadarSignatureTowards(radarPos);
        } else if (target instanceof AbstractVehicle targetVehicle) {
            // 载具目标：aspect 隐身缩减（与导引头开机判定同款因子）
            maxDistance *= RVP_AspectRcs.detectionFactor(targetVehicle, radarPos);
        }
        // 照射原本就按水平半径判定，与隐身扫描共用投影算法。
        if (RVP_AspectRcs.horizontalDistanceSqr(radarPos, targetPos) > maxDistance * maxDistance) {
            return false;
        }
        if (!isWithinScanHeight(radar, target, targetPos)) {
            return false;
        }
        Vec2 aimRot = radar.aimRot(targetPos);
        float yaw = normalizeYawForLimits((float) aimRot.y, radar.getYRotMin(), radar.getYRotMax());
        return isYawWithin(yaw, radar.getYRotMin(), radar.getYRotMax());
    }

    /**
     * 扫描高度门（带目标实体重载，2026-10-03）：目标 RCS 综合值 ≥ {@link #SCAN_SEA_RCS_THRESHOLD}
     * 且雷达开启 {@code scan_sea} 时豁免最低扫描高度（海平面 0 离地的舰船可被扫描与锁定），
     * 最高扫描高度仍生效。旁路只认 {@link RVP_AspectRcs#combinedFactor} 原始值（不封顶）；
     * 扫描与保活共用本实现，"扫到后不会被保活门踢出"。
     */
    public static boolean isWithinScanHeight(RadarUnit radar, Entity target, Vec3 targetPos) {
        // 真实、克隆和虚拟导弹统一免查地表，远距雷达无需加载目标区块。
        if (isMissileTarget(target) || RVP_VirtualMissileTargets.ignoresTerrainHeight(target)) return true;
        float minHeight = 25f;
        float maxHeight = 10000f;
        RadarUnitData data = radar.getData();
        if (data instanceof RadarUnitDataExt ext) {
            minHeight = ext.ywzj_rvp$getScanMinHeight();
            maxHeight = ext.ywzj_rvp$getScanMaxHeight();
        }
        if (maxHeight < minHeight) {
            float t = minHeight;
            minHeight = maxHeight;
            maxHeight = t;
        }
        double heightAboveGround = heightAboveGround(radar.getVehicle().level(), target, targetPos);
        if (!Double.isFinite(heightAboveGround)) return false;
        if (heightAboveGround < minHeight && isScanSeaLargeTarget(radar, target)) {
            // scan_sea 旁路：仅豁免最低扫描高度（最高高度仍生效）
            return heightAboveGround <= maxHeight;
        }
        return heightAboveGround >= minHeight && heightAboveGround <= maxHeight;
    }

    private static double heightAboveGround(Level level, Entity target, Vec3 targetPos) {
        // 虚拟目标有独立的服务端高度样本或基础地形估算，查询无需加载区块。
        if (target instanceof RVP_BaseBullet bullet && bullet.isVirtualMidcourseTarget()
                && (bullet.getVirtualMidcourseGroundHeight() != null || level instanceof ServerLevel)) {
            return targetPos.y - RVP_VirtualMissileTargets.groundHeight(target, Heightmap.Types.MOTION_BLOCKING);
        }
        double terrainHeight = loadedHeightAboveGround(level, targetPos);
        if (Double.isFinite(terrainHeight)) return terrainHeight;
        if (level.isClientSide() && target instanceof AbstractVehicle) {
            // 雷达样本已按服务端实际包围盒中心计算高度，远距广播对象的占位包围盒无需再换算。
            double radarHeight = RVP_ClientActionsAccess.remoteRadarHeight(target);
            if (Double.isFinite(radarHeight)) return radarHeight;
            // 快照按载具原点计算离地高度，换算到扫描使用的包围盒中心。
            return RVP_ClientActionsAccess.remoteVehicleTargetHeight(target) + (targetPos.y - target.getY());
        }
        return Double.NaN;
    }

    /** 读取已实际加载的地形列。目标区块缺失时返回未知，不查询或加载占位区块。 */
    public static double loadedHeightAboveGround(Level level, Vec3 targetPos) {
        BlockPos column = BlockPos.containing(targetPos);
        // ClientLevel.hasChunk 恒为 true，必须从双端区块源取真正已加载的区块。
        LevelChunk chunk = level.getChunkSource().getChunkNow(
                SectionPos.blockToSectionCoord(column.getX()), SectionPos.blockToSectionCoord(column.getZ()));
        if (chunk == null) return Double.NaN;
        int topBlock = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING,
                SectionPos.sectionRelative(column.getX()), SectionPos.sectionRelative(column.getZ()));
        // Level.getHeight 返回地表上方第一格，区块高度图访问器返回地表方块本身。
        return targetPos.y - (topBlock + 1);
    }

    /** scan_sea 判定：雷达开启海面搜索模式，且目标是 RCS 综合值 ≥ {@link #SCAN_SEA_RCS_THRESHOLD} 的载具。 */
    private static boolean isScanSeaLargeTarget(RadarUnit radar, Entity target) {
        if (!(target instanceof AbstractVehicle targetVehicle)) {
            return false;
        }
        RadarUnitData data = radar.getData();
        if (!(data instanceof RadarUnitDataExt ext) || !ext.ywzj_rvp$isScanSea()) {
            return false;
        }
        return RVP_AspectRcs.combinedFactor(targetVehicle, radar.worldRadarPosition()) >= SCAN_SEA_RCS_THRESHOLD;
    }

    public static float normalizeYawForLimits(float yaw, float yMin, float yMax) {
        if (yMax - yMin >= 360.0f) {
            return yaw;
        }
        boolean prefer360Space = yMin >= 0.0f && yMax > 180.0f;
        if (prefer360Space && yaw < 0.0f) {
            return yaw + 360.0f;
        }
        return yaw;
    }

    public static boolean isYawWithin(float yaw, float yMin, float yMax) {
        if (yMax - yMin >= 360.0f) {
            return true;
        }
        return yaw >= yMin && yaw <= yMax;
    }

    /**
     * 过滤不可被雷达探测的弹体：本体弹体（{@link BulletEntity} / {@link RVP_BulletEntity}）
     * 以及信号特征为 0 或机枪弹的 {@link RVP_BaseBullet}。
     */
    public static void filterUndetectableRvpAmmo(List<Entity> entities) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        entities.removeIf(entity -> entity instanceof BulletEntity
                || entity instanceof RVP_BulletEntity
                || entity instanceof RVP_BaseBullet bullet && !bullet.isRadarDetectableAmmo());
    }

    /**
     * 把超过本体 {@code Radar.scanTargets}/{@code detectTargets} 体积阈值
     * （{@code getSize() < 1}）的 RVP 弹体按"最大探测距离 × 信号尺寸"缩放补入目标表。
     */
    public static void appendRvpAmmoTargets(RadarUnit radar, List<Entity> entities,
                                            Iterable<Entity> allEntities, boolean requireTrackingLine) {
        Vec3 radarPos = radar.worldRadarPosition();
        double maxScanDistance = radar.getMaxScanDistance();
        double maxScanDistanceSqr = maxScanDistance * maxScanDistance;
        Set<Integer> existingIds = new HashSet<>();
        for (Entity entity : entities) {
            existingIds.add(entity.getId());
        }
        // O(实体) 遍历已加载实体，替代 ±maxScanDistance 立方体 getEntitiesOfClass（O(箱子截面)，
        // 长程雷达 1000+ 格单次上百万截面，服务端/客户端掉 TPS）
        for (Entity entity : allEntities) {
            if (!(entity instanceof RVP_BaseBullet bullet)
                    || !bullet.isAlive() || bullet.getVehicle() != null
                    || !bullet.isRadarDetectableAmmo()) {
                continue;
            }
            // 2026-09-17 弹药分角度 RCS：信号按弹体速度方向朝向雷达的因子插值
            // （迎头突防最小、侧掠/过顶暴露），未配置 ammo_radar_rcs_factor 恒 1.0 与旧 uniform 一致
            float sig = bullet.getRadarSignatureTowards(radarPos);
            double effectiveMaxSqr = maxScanDistanceSqr * sig * sig;
            Vec3 targetPos = bullet.getBoundingBox().getCenter();
            if (targetPos.distanceToSqr(radarPos) > effectiveMaxSqr) {
                continue;
            }
            if (!isWithinScanHeight(radar, bullet, targetPos)) {
                continue;
            }
            Vec2 aimRot = radar.aimRot(targetPos);
            float yMin = radar.getYRotMin();
            float yMax = radar.getYRotMax();
            float y = normalizeYawForLimits((float) aimRot.y, yMin, yMax);
            if (!isYawWithin(y, yMin, yMax)) {
                continue;
            }
            if (requireTrackingLine && radar.getYRotSpeed() > 0f
                    && Math.abs(y - radar.getYRot()) > radar.getYRotSpeed() / 2.0f) {
                continue;
            }
            if (Math.abs(aimRot.x - radar.getXRot()) > radar.getScanSectorAngle() / 2.0f) {
                continue;
            }
            if (existingIds.add(bullet.getId())) {
                entities.add(bullet);
            }
        }
    }

    /**
     * 过滤不可被雷达扫描的干扰物：热焰弹（FLARE）不可被雷达扫描。
     * 箔条（CHAFF）保留（可被雷达扫描显示为接触）。
     */
    public static void filterRadarInvisibleDecoys(List<Entity> entities) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        entities.removeIf(entity -> entity instanceof RVP_Decoy decoy
                && decoy.rvp$decoyType() == RVP_EnumCountermeasureType.FLARE);
    }

    /** 一部雷达的箔条接触数量上限。 */
    private static final int MAX_DISPLAYED_CHAFF = 4;

    /**
     * 按已加载实体列表做雷达区域扫描（O(实体)）。替代本体 {@code Radar.scanTargets} 的
     * ±maxScanDistance 立方体 {@code getEntities}（O(箱子截面)，长程雷达 1024+ 单次数百万截面，
     * 服务端/客户端严重掉 TPS）。隐身机从雷达原点计算水平距离，其他目标沿用本体筛选。
     *
     * @param allEntities 已加载实体清单（调用方从 ServerLevel / ClientLevel 的 getEntities().getAll() 取）
     */
    public static List<Entity> scanRadarArea(Iterable<Entity> allEntities, Entity radarOwner, Vec3 radarPos,
                                             double maxScanDistance, BiFunction<Entity, Vec3, Boolean> check) {
        List<Entity> out = new ArrayList<>();
        double maxSqr = maxScanDistance * maxScanDistance;
        for (Entity entity : allEntities) {
            // 调用 ID 身份校验，排除与本地对象引用不同的自身广播克隆。
            if (RVP_RadarSelfFilter.isSelf(radarOwner, entity)
                    || entity.getVehicle() != null
                    || !entity.isAlive()
                    || entity instanceof net.minecraftforge.entity.PartEntity<?>
                    || entity.getBoundingBox().getSize() < 1
                    || (RVP_AspectRcs.usesHorizontalRange(entity)
                    ? RVP_AspectRcs.horizontalDistanceSqr(radarPos, entity.position())
                    : entity.distanceToSqr(radarOwner)) > maxSqr) {
                continue;
            }
            if (Boolean.TRUE.equals(check.apply(entity, entity.getBoundingBox().getCenter()))) {
                out.add(entity);
            }
        }
        return out;
    }

    /**
     * 把箔条干扰物（CHAFF）补入雷达目标表（可被扫描显示，不产生锁定）。
     * 干扰物碰撞箱小于本体扫描体积阈值，需按扫描包络（高度/方位/扇区）显式补入。
     * 每个距离段取范围内最近的一枚，让回波覆盖近、中、远距离。
     */
    public static void appendRadarVisibleChaffDecoys(RadarUnit radar, List<Entity> entities,
                                                     Iterable<Entity> allEntities) {
        Vec3 radarPos = radar.worldRadarPosition();
        double maxScanDistance = radar.getMaxScanDistance();
        double maxScanDistanceSqr = maxScanDistance * maxScanDistance;
        entities.removeIf(RVP_RadarScanHelper::isChaff);
        if (maxScanDistance <= 0) return;
        RVP_DecoyEntity[] nearest = new RVP_DecoyEntity[MAX_DISPLAYED_CHAFF];
        double[] nearestDistanceSqr = new double[MAX_DISPLAYED_CHAFF];
        float yMin = radar.getYRotMin();
        float yMax = radar.getYRotMax();
        float pitch = radar.getXRot();
        float sectorHalf = radar.getScanSectorAngle() / 2.0f;
        // 遍历已加载实体时同步选样，省去缓存整片箔条云后反复遍历的开销。
        for (Entity e : allEntities) {
            if (!(e instanceof RVP_DecoyEntity decoy) || !decoy.isAlive() || !isChaff(decoy)) {
                continue;
            }
            Vec3 targetPos = decoy.getBoundingBox().getCenter();
            double distanceSqr = targetPos.distanceToSqr(radarPos);
            if (distanceSqr > maxScanDistanceSqr) {
                continue;
            }
            int bin = Math.min(MAX_DISPLAYED_CHAFF - 1,
                    (int) (Math.sqrt(distanceSqr) * MAX_DISPLAYED_CHAFF / maxScanDistance));
            if (nearest[bin] != null && distanceSqr >= nearestDistanceSqr[bin]) {
                continue;
            }
            if (!isWithinScanHeight(radar, decoy, targetPos)) {
                continue;
            }
            Vec2 aimRot = radar.aimRot(targetPos);
            float y = normalizeYawForLimits((float) aimRot.y, yMin, yMax);
            if (!isYawWithin(y, yMin, yMax) || Math.abs(aimRot.x - pitch) > sectorHalf) {
                continue;
            }
            nearest[bin] = decoy;
            nearestDistanceSqr[bin] = distanceSqr;
        }
        for (RVP_DecoyEntity decoy : nearest) {
            if (decoy != null) entities.add(decoy);
        }
    }

    private static boolean isChaff(Entity entity) {
        return entity instanceof RVP_Decoy decoy && decoy.rvp$decoyType() == RVP_EnumCountermeasureType.CHAFF;
    }

    /** 更新本轮接触，清理上一轮未入选的箔条，避免保活让箔条航迹跨轮累积。 */
    public static void publishScanContacts(RadarUnit radar, List<Entity> targets) {
        Set<Integer> chaffIds = new HashSet<>();
        for (Entity target : targets) {
            radar.detect(target);
            if (isChaff(target)) chaffIds.add(target.getId());
        }
        radar.getDetectedEntities().entrySet().removeIf(entry -> isChaff(entry.getValue().entity)
                && !chaffIds.contains(entry.getKey()));
    }

    /** 客户端回写也遵守同一容量，已入表的箔条仍可续期。 */
    static boolean hasRoomForContact(RadarUnit radar, Entity target) {
        if (!isChaff(target) || radar.getDetectedEntities().containsKey(target.getId())) return true;
        long currentChaff = radar.getDetectedEntities().values().stream()
                .filter(contact -> isChaff(contact.entity)).limit(MAX_DISPLAYED_CHAFF).count();
        return currentChaff < MAX_DISPLAYED_CHAFF;
    }
}
