package org.ywzj.rvp.uav;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.ywzj.rvp.compat.RVP_BaseAmmoCompat;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_BombEntity;
import org.ywzj.vehicle.entity.weapon.AmmoEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.client.lead.RVP_MachinegunLeadSolver;
import org.ywzj.rvp.config.RVP_DeployableCiwsConfig;
import org.ywzj.rvp.config.RVP_DeployableUavCatalog;
import org.ywzj.rvp.radar.RVP_RadarOcclusion;
import org.ywzj.vehicle.entity.weapon.MissileEntity;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.radar.RVP_ExternalRadarLinkHelper;
import org.ywzj.rvp.radar.RVP_RadarRoleHelper;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 服务端辅助车火控。只消费母车搜索雷达当前的敌对航迹，手动切车立即让出控制。 */
public final class RVP_DeployableCiws {
    /** 每个部署实体独立计时，不持有实体强引用。 */
    private static final Map<AbstractVehicle, BurstWindow> WINDOWS = new WeakHashMap<>();

    /** 子车各自保存当前航迹的平滑误差，不影响玩家瞄准和其他武器。 */
    private static final Map<AbstractVehicle, LeadEstimate> ESTIMATES = new WeakHashMap<>();

    private RVP_DeployableCiws() {}

    /** 机动量越大，预测越滞后，误差带越宽。只扰动无人点射的预瞄点。 */
    static final class LeadEstimate {
        /** 当前目标的标识。 */
        private UUID track;
        /** 上一刻取样时间。 */
        private long last;
        /** 上次观测的游戏速度。 */
        private Vec3 velocity = Vec3.ZERO;
        /** 短时机动强度，范围 0 到 1。 */
        private double maneuver;
        /** 本轮误差的起点与终点，按数刻平滑过渡。 */
        private Vec3 bias = Vec3.ZERO, nextBias = Vec3.ZERO;
        /** 最近一次更新随机偏移的时刻。 */
        private long changedAt;

        Vec3 approximate(long now, UUID id, Vec3 motion, Vec3 from, Vec3 center, Vec3 lead,
                         net.minecraft.util.RandomSource random) {
            if (!id.equals(track) || now - last > 3 || now < last) {
                track = id;
                maneuver = 0;
                velocity = motion;
                bias = randomOffset(random);
                nextBias = randomOffset(random);
                changedAt = now;
            }
            // 急转、急加减速会使预估变差，恢复直线飞行后逐步收敛。
            double change = motion.subtract(velocity).length() / Math.max(0.35, velocity.length());
            maneuver = Math.max(maneuver * 0.88, Math.min(1, change * 6));
            last = now;
            velocity = motion;
            if (now - changedAt >= 6) {
                bias = nextBias;
                nextBias = randomOffset(random);
                changedAt = now;
            }
            double blend = (now - changedAt) / 6.0;
            double spread = Math.min(512, from.distanceTo(center)) * (0.0016 + 0.009 * maneuver);
            return lead.lerp(center, 0.024 + 0.22 * maneuver)
                    .add(bias.lerp(nextBias, blend).scale(spread));
        }

        private static Vec3 randomOffset(net.minecraft.util.RandomSource random) {
            return new Vec3(2 * random.nextDouble() - 1, 2 * random.nextDouble() - 1, 2 * random.nextDouble() - 1);
        }
    }

    /** 仅在母车探测表中选取目标，不写入母车锁定，也不扫描世界实体。 */
    private static Entity selectTarget(ServerPlayer pilot, AbstractVehicle parent, AbstractVehicle child,
                                       WeaponUnit station, RVP_DeployableCiwsConfig config) {
        Entity best = null;
        boolean bestMissile = false;
        double nearest = Double.POSITIVE_INFINITY;
        var match = RVP_IffApi.findMatch(pilot.serverLevel());
        for (var radar : station.getRadarUnits()) {
            // 搜索雷达掉电、损毁或被关闭后，即使旧航迹还在缓存中也不能提供目标。
            if (!radar.isOn() || radar.isDestroyed() || !RVP_RadarRoleHelper.canSearch(radar)) continue;
            for (var contact : radar.getDetectedEntities().values()) {
                Entity candidate = contact.entity;
                if (candidate == null || candidate == child || candidate == parent || !candidate.isAlive()
                        || candidate.isRemoved() || candidate.level() != child.level()
                        || !config.contains(candidate.getX() - child.getX(), candidate.getZ() - child.getZ())) continue;
                boolean missile = isMissile(candidate);
                double distance = child.distanceToSqr(candidate);
                // 同类优先距离近的目标。识别敌我后再复核雷达遮挡，杜绝隔墙追踪。
                if (!prefer(missile, distance, bestMissile, nearest)
                        || !RVP_IffApi.allowsContact(match, candidate)
                        || !isHostileTarget(pilot, parent, child, candidate)
                        || RVP_RadarOcclusion.isOccluded(radar, candidate)) continue;
                best = candidate;
                bestMissile = missile;
                nearest = distance;
            }
        }
        return best;
    }

    /** 识别本体和附属的导弹，火箭弹、炸弹及飞机归入普通优先级。 */
    private static boolean isMissile(Entity target) {
        return target instanceof MissileEntity
                || target instanceof RVP_BaseBullet round && round.getWeaponKind() == RVP_EnumWeaponKind.MISSILE;
    }

    static boolean prefer(boolean missile, double distance, boolean previousMissile, double previousDistance) {
        return missile != previousMissile ? missile : distance < previousDistance;
    }

    /** 以游戏刻而非成功发射次数划分点射。换锁不能跳过冷却。 */
    public static final class BurstWindow {
        /** 本轮锁定的目标。 */
        private UUID target;
        /** 点射结束刻，不含该刻。 */
        private long end;
        /** 冷却结束后可以开启下一轮的首刻。 */
        private long readyAt;
        /** 同一游戏刻只提交一次扳机输入。 */
        private long last = Long.MIN_VALUE;

        public boolean trigger(long now, UUID id, RVP_DeployableCiwsConfig config) {
            return trigger(now, id, config, false);
        }

        /** 导弹可抢占当前点射的剩余时间，不重置冷却。 */
        boolean trigger(long now, UUID id, RVP_DeployableCiwsConfig config, boolean missile) {
            if (last == now) return false;
            if (missile && now < end) target = id;
            if (now >= readyAt) {
                target = id;
                end = now + config.burstTicks();
                readyAt = end + config.cooldownTicks();
            }
            if (now >= end || !id.equals(target)) return false;
            last = now;
            return true;
        }
    }

    /** 核验母车探测到的目标。沿用雷达的弹药过滤，避免把弹体当作无人载具判断。 */
    private static boolean isHostileTarget(ServerPlayer pilot, AbstractVehicle parent,
                                           AbstractVehicle child, Entity target) {
        if (target instanceof AbstractVehicle aircraft) {
            return !aircraft.isDestroyed() && (aircraft instanceof FixedWingVehicle || aircraft instanceof RotaryWingVehicle)
                    && RVP_IffApi.relation(pilot, aircraft) == RVP_EnumIffRelation.HOSTILE;
        }
        if (!(target instanceof AmmoEntity ammo) || ammo.getVehicle() != null) return false;
        if (ammo instanceof RVP_BaseBullet bullet) {
            // 机枪弹、无雷达信号弹体和落地待发的遥控炸弹不参加自动近防。
            if (!bullet.isRadarDetectableAmmo() || bullet instanceof RVP_BombEntity bomb && bomb.rvp$isDeployed()) {
                return false;
            }
            var kind = bullet.getWeaponKind();
            if (kind != RVP_EnumWeaponKind.MISSILE && kind != RVP_EnumWeaponKind.ROCKET
                    && kind != RVP_EnumWeaponKind.BOMB && kind != RVP_EnumWeaponKind.TORPEDO) return false;
        } else if (!RVP_BaseAmmoCompat.isOrdnance(ammo)) {
            return false;
        }
        // 对局使用发射时的身份，UNKNOWN 不授权。独立游戏同时核实母车、子车和乘员。
        var relation = RVP_IffApi.managedRelation(pilot, ammo);
        if (relation != null) return relation == RVP_EnumIffRelation.HOSTILE;
        var launcher = RVP_EcmIff.getProjectileLauncher(ammo);
        return (launcher != null || ammo.getOwner() != null)
                && !RVP_EcmIff.isFriendlyProjectile(parent, ammo) && !RVP_EcmIff.isFriendlyProjectile(child, ammo);
    }

    /** 仅扩展已配置的辅助车机炮直击结算，不改变普通机枪、主炮或其它载具。 */
    public static boolean isCiwsRound(RVP_BaseBullet round) {
        var unit = round.getShooterWeaponUnit();
        if (unit == null || round.getWeaponKind() != RVP_EnumWeaponKind.MACHINEGUN) return false;
        var config = RVP_LinkedUavStateTable.getDeploymentConfig(round.getShooterVehicle());
        return config != null && config.autoCiws() != null && config.autoCiws().weaponUnitId().equals(unit.getId());
    }

    /** 在辅助车补给之后调用，范围外及冷却期间仍按预瞄圈跟随。 */
    public static void tick(AbstractVehicle child) {
        if (child.level().isClientSide() || !child.getPassengers().isEmpty() || child.isDestroyed()
                || !RVP_LinkedUavStateTable.isDeployableUavInstance(child)) return;
        var deployment = RVP_LinkedUavStateTable.getDeploymentConfig(child);
        if (deployment == null || deployment.autoCiws() == null || !deployment.sharesRadarToChild()) return;
        var config = deployment.autoCiws();
        // 复用双向实体关联、信号范围、干扰及部署时的雷达方向校验。
        var parent = RVP_ExternalRadarLinkHelper.getLinkedRelayVehicle(child).orElse(null);
        if (parent == null || !parent.getUUID().equals(RVP_LinkedUavStateTable.getLinkedParentVehicleUuid(child))
                || !(parent.getDriver() instanceof ServerPlayer pilot) || pilot.getVehicle() != parent || !pilot.isAlive()
                || !(parent.getOwnOperatorUnit(pilot) instanceof WeaponUnit station) || station.isDestroyed()) return;
        // 只认母车本地雷达确认的敌机或弹药，沿用对局接触权限和敌我识别。
        // 已部署的旧子车也读同一型号的当前拦截半径；更换母车选项时保留原子车配置。
        var currentOption = RVP_DeployableUavCatalog.getEffectiveConfig(pilot.serverLevel(), parent);
        if (currentOption != null && child.getVehicleId().equals(currentOption.vehicleId())
                && currentOption.autoCiws() != null && config.weaponUnitId().equals(currentOption.autoCiws().weaponUnitId())) {
            config = currentOption.autoCiws();
        }
        if (!(child.getPartUnit(config.weaponUnitId()).orElse(null) instanceof WeaponUnit turret)
                || turret.isDestroyed() || turret.getOwner() != null) return;
        var current = turret.getCurrentWeapon().orElse(null);
        if (current == null || !(RVP_WeaponResolveHelper.unwrap(turret.proxyWeapon(current)) instanceof RVP_WeaponBase gun)
                || gun.getData() == null || gun.getData().getWeaponKind() != RVP_EnumWeaponKind.MACHINEGUN) return;
        // 手动接管、停机及武器无效时不查询航迹。
        Entity target = selectTarget(pilot, parent, child, station, config);
        if (target == null) return;
        // 以本体炮口位置调用已有预瞄圈解算，暂时无解时仅指向目标。
        var aim = turret.aimContext();
        var solution = RVP_MachinegunLeadSolver.solveForTarget(turret, gun.getData(), aim.from, target, 1.0F);
        if (solution == null || solution.leadWorldPos() == null) {
            turret.aim(target.getBoundingBox().getCenter());
            return;
        }
        // 视线判定和开火均对准同一个近似点，禁止用精确解二次校正。
        Vec3 point = ESTIMATES.computeIfAbsent(child, key -> new LeadEstimate()).approximate(
                child.level().getGameTime(), target.getUUID(), target.getDeltaMovement(), aim.from,
                solution.targetWorldPos(), solution.leadWorldPos(), child.level().getRandom());
        turret.aim(point);
        // 不绕过炮塔的转速、车厢方向俯仰限制或世界方块遮挡。用实际炮口而非指令角判定。
        if (Vec3.directionFromRotation(aim.direction).dot(point.subtract(aim.from).normalize())
                    < Math.cos(Math.toRadians(config.toleranceDeg()))
                || child.level().clip(new ClipContext(aim.from, point, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, child)).getType() != HitResult.Type.MISS) return;
        if (WINDOWS.computeIfAbsent(child, key -> new BurstWindow())
                .trigger(child.level().getGameTime(), target.getUUID(), config, isMissile(target))) {
            // 本体发射入口保留武器射速、库存、过热、事件和同步。
            turret.shoot(current.getIndex(), turret.aimContexts(), pilot);
        }
    }
}
