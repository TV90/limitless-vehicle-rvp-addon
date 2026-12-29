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

/** 服务端辅助车火控。只消费驾驶员已有的硬锁，手动切车立即让出控制。 */
public final class RVP_DeployableCiws {
    /** 每个部署实体独立计时，不持有实体强引用。 */
    private static final Map<AbstractVehicle, BurstWindow> WINDOWS = new WeakHashMap<>();

    private RVP_DeployableCiws() {}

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
            if (last == now) return false;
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

    /** 母车主动选定的目标。沿用雷达的弹药过滤，避免把弹体当作无人载具判断。 */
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
        var radar = RVP_RadarRoleHelper.getLockedRadar(station);
        if (radar == null || !radar.isOn() || radar.isDestroyed()) return;
        var target = RVP_RadarRoleHelper.getConfirmedRFHardLockedEntity(station);
        if (target == null || target != radar.getLockedEntity() || !target.isAlive() || target.isRemoved()
                || target.level() != child.level()
                || !RVP_IffApi.allowsContact(RVP_IffApi.findMatch(pilot.serverLevel()), target)
                || !isHostileTarget(pilot, parent, child, target)) return;
        if (!(child.getPartUnit(config.weaponUnitId()).orElse(null) instanceof WeaponUnit turret)
                || turret.isDestroyed() || turret.getOwner() != null) return;
        var current = turret.getCurrentWeapon().orElse(null);
        if (current == null || !(RVP_WeaponResolveHelper.unwrap(turret.proxyWeapon(current)) instanceof RVP_WeaponBase gun)
                || gun.getData() == null || gun.getData().getWeaponKind() != RVP_EnumWeaponKind.MACHINEGUN) return;
        // 以本体炮口位置调用已有预瞄圈解算，暂时无解时仅指向目标。
        var aim = turret.aimContext();
        var solution = RVP_MachinegunLeadSolver.solveForTarget(turret, gun.getData(), aim.from, target, 1.0F);
        if (solution == null || solution.leadWorldPos() == null) {
            turret.aim(target.getBoundingBox().getCenter());
            return;
        }
        Vec3 point = solution.leadWorldPos();
        turret.aim(point);
        // 不绕过炮塔的转速、车厢方向俯仰限制或世界方块遮挡。用实际炮口而非指令角判定。
        if (!config.contains(target.getX() - child.getX(), target.getZ() - child.getZ())
                || Vec3.directionFromRotation(aim.direction).dot(point.subtract(aim.from).normalize())
                    < Math.cos(Math.toRadians(config.toleranceDeg()))
                || child.level().clip(new ClipContext(aim.from, point, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, child)).getType() != HitResult.Type.MISS) return;
        if (WINDOWS.computeIfAbsent(child, key -> new BurstWindow())
                .trigger(child.level().getGameTime(), target.getUUID(), config)) {
            // 本体发射入口保留武器射速、库存、过热、事件和同步。
            turret.shoot(current.getIndex(), turret.aimContexts(), pilot);
        }
    }
}
