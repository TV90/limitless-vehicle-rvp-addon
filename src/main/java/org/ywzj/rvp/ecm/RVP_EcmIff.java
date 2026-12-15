package org.ywzj.rvp.ecm;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.scores.Team;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.entity.ecm.RVP_EcmDecoyEntity;
import org.ywzj.rvp.entity.gunner.GunnerEntity;
import org.ywzj.rvp.entity.gunner.ai.profile.RVP_EnumGunnerFaction;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.weapon.AmmoEntity;

/**
 * 载具电子战与防护设备共用的敌我识别（IFF）工具。
 *
 * <p>活动对局由注册的服务端身份决定。以下仅描述独立运行的默认规则。</p>
 * <p>判定语义对齐 {@code GunnerTargeting}（CIWS 敌我判定同源），核心是
 * 载具与载具之间的友好关系原语 {@link #areVehiclesFriendly}：</p>
 * <ul>
 *   <li>同一载具 → 友方；</li>
 *   <li>双方同为 FRIENDLY 或同为 ENEMY → 友方；TEAM 由实际记分板队伍决定；</li>
 *   <li>gunner 为 FRIENDLY 阵营 → 视为友方；</li>
 *   <li>gunner 放置者链 / 乘客关系 / Team 联盟 → 友方；</li>
 *   <li>其余 → 敌对。</li>
 * </ul>
 *
 * <p><b>中立判定</b>：雷达载具无驾驶者、或驾驶者既非玩家也非 gunner → 中立，
 * 不触发被动电子战（用户硬性要求）。</p>
 */
public final class RVP_EcmIff {

    private RVP_EcmIff() {
    }

    /** 雷达载具是否"无主中立"：无驾驶者或驾驶者既非玩家也非 gunner。 */
    public static boolean isNeutralRadarVehicle(@Nullable AbstractVehicle radarVehicle) {
        if (radarVehicle == null) {
            return true;
        }
        // 对局内有控制方的空车仍有阵营，不能仅凭驾驶席判断。
        var identity = RVP_IffApi.identityOf(radarVehicle);
        if (identity != null) return !identity.known();
        Entity driver = radarVehicle.getDriver();
        return !(driver instanceof Player) && !(driver instanceof GunnerEntity);
    }

    /**
     * 两载具是否互为友方（ECM 触发/可见性共用同一套关系原语）。
     * 判定按序短路，任一命中即友方。
     */
    public static boolean areVehiclesFriendly(@Nullable AbstractVehicle a, @Nullable AbstractVehicle b) {
        // 仅局外执行本项目的固定阵营和乘员规则。
        var relation = RVP_IffApi.managedRelation(a, b);
        return relation != null ? relation.friendly() : areVehiclesFriendly(a, b, true, true);
    }

    /** ATV 排除游戏友方目标，观察方由友方 AI 驾驶时仍按实际阵营和队伍检查。 */
    public static boolean isFriendlyOpticalTarget(@Nullable AbstractVehicle observer, AbstractVehicle target) {
        // 不允许固定友方档案覆盖对局关系。
        var relation = RVP_IffApi.managedRelation(observer, target);
        if (relation != null) return relation.friendly();
        if (areVehiclesFriendly(observer, target, false, true)) {
            return true;
        }
        // 炮手 AI 换到非驾驶席后，该载具仍是友方。
        return target.getPassengers().stream().anyMatch(passenger -> passenger instanceof GunnerEntity gunner
                && gunner.getProfileFaction() == RVP_EnumGunnerFaction.FRIENDLY);
    }

    private static boolean areVehiclesFriendly(@Nullable AbstractVehicle a, @Nullable AbstractVehicle b,
                                               boolean observerFriendlyToAll, boolean friendlyTargetToAll) {
        if (a == null || b == null) {
            return false;
        }
        if (a == b || a.getUUID().equals(b.getUUID())) {
            return true;
        }
        Entity da = a.getDriver();
        Entity db = b.getDriver();

        // 固定阵营保留互认，TEAM 炮手继续核对 Minecraft 队伍。
        if (da instanceof GunnerEntity ga && db instanceof GunnerEntity gb && sameFixedFaction(ga, gb)) {
            return true;
        }
        // FRIENDLY 阵营 gunner 对任何载具视为友方（不触发其 ECM）
        if (observerFriendlyToAll && da instanceof GunnerEntity ga2
                && ga2.getProfileFaction() == RVP_EnumGunnerFaction.FRIENDLY) {
            return true;
        }
        if (db instanceof GunnerEntity gb2
                && gb2.getProfileFaction() == RVP_EnumGunnerFaction.FRIENDLY
                && (friendlyTargetToAll || !(da instanceof GunnerEntity))) {
            return true;
        }
        // gunner 放置者链：对方玩家是该 gunner 的放置者。
        // 仅 FRIENDLY/中立阵营 gunner 才与放置者互为友方；ENEMY 阵营 gunner 不与放置者结盟，
        // 放置者对其而言是敌对目标（否则敌方 gunner 的 ECM/雷达不会对放置者生效）。
        if (da instanceof GunnerEntity ga3 && ga3.getProfileFaction() != RVP_EnumGunnerFaction.ENEMY
                && db instanceof Player ownerPlayer && ga3.isOwnedBy(ownerPlayer)) {
            return true;
        }
        if (db instanceof GunnerEntity gb3 && gb3.getProfileFaction() != RVP_EnumGunnerFaction.ENEMY
                && da instanceof Player ownerPlayer2 && gb3.isOwnedBy(ownerPlayer2)) {
            return true;
        }
        // 乘客关系：一方驾驶者是另一方的乘客
        if (da != null && b.getPassengers().contains(da)) {
            return true;
        }
        if (db != null && a.getPassengers().contains(db)) {
            return true;
        }
        // Team 联盟（任一方向）
        return areTeamsAllied(a.getTeam(), b.getTeam());
    }

    /** 两个 Minecraft 队伍是否互为友方。 */
    public static boolean areTeamsAllied(@Nullable Team a, @Nullable Team b) {
        return a != null && b != null && (a.isAlliedTo(b) || b.isAlliedTo(a));
    }

    /** 需要已确认敌方的主动行为；原有独立规则仍排除空车与联盟。 */
    public static boolean isHostileVehicle(AbstractVehicle observer, AbstractVehicle target) {
        // 有对局时 UNKNOWN 不参与主动行为。
        var relation = RVP_IffApi.managedRelation(observer, target);
        return relation != null ? relation == RVP_EnumIffRelation.HOSTILE
                : !isNeutralRadarVehicle(target) && !areVehiclesFriendly(observer, target);
    }

    /** 仅用于要求确认敌方的行为，不能用“非友方”代替。 */
    public static boolean isHostileProjectile(AbstractVehicle observer, Projectile target) {
        // 跨时刻对象由当前观察方与事件发生时的身份比较。
        var relation = RVP_IffApi.managedRelation(observer, target);
        return relation != null ? relation == RVP_EnumIffRelation.HOSTILE : !isFriendlyProjectile(observer, target);
    }

    /** 地图观察者与整车乘员互认，队友坐炮手席或乘员席时也可见。 */
    public static boolean isFriendlyVehicleFor(Player viewer, AbstractVehicle vehicle) {
        // 普通乘员不能替对局内整车改变控制方。
        var relation = RVP_IffApi.managedRelation(viewer, vehicle);
        if (relation != null) return relation.friendly();
        if (isFriendlyToCrew(vehicle, viewer)) return true;
        return viewer.getVehicle() instanceof AbstractVehicle own && areCombatVehiclesFriendly(own, vehicle);
    }

    /** 读取弹药发射载具，避免把弹药归到发射者之后登上的载具。 */
    @Nullable
    public static AbstractVehicle getProjectileLauncher(Projectile projectile) {
        if (projectile instanceof RVP_BaseBullet bullet && bullet.getShooterVehicle() != null) {
            return bullet.getShooterVehicle();
        }
        if (projectile instanceof AmmoEntity ammo && ammo.vehicle != null) {
            return ammo.vehicle;
        }
        return projectile.getOwner() instanceof AbstractVehicle vehicle ? vehicle : null;
    }

    /** 防护设备是否正在处理自身载具或乘员发射的弹药。 */
    public static boolean isOwnProjectile(AbstractVehicle vehicle, Projectile projectile) {
        // 原始来源不再友好或无法确认时，不能依靠当前座位获取本人例外。
        var relation = RVP_IffApi.managedRelation(vehicle, projectile);
        if (relation != null && !relation.friendly()) return false;
        AbstractVehicle launcher = getProjectileLauncher(projectile);
        Entity owner = projectile.getOwner();
        return (launcher != null && vehicle.getUUID().equals(launcher.getUUID()))
                || owner == vehicle || owner != null && vehicle.getPassengers().contains(owner);
    }

    /** 防护设备对弹药同时检查发射载具和发射者的阵营。 */
    public static boolean isFriendlyProjectile(AbstractVehicle vehicle, Projectile projectile) {
        return isFriendlyProjectile(vehicle, projectile, null);
    }

    /** AI 入口额外核对实际操作者，覆盖驾驶与乘客状态还未同步的时机。 */
    public static boolean isFriendlyProjectile(AbstractVehicle vehicle, Projectile projectile,
                                               @Nullable GunnerEntity controller) {
        // 对局按事件最初归属判断，禁止以操作者换边后的身份覆盖历史。
        var relation = RVP_IffApi.managedRelation(controller != null ? controller : vehicle, projectile);
        if (relation != null) return relation.friendly();
        // 读取弹药原发射载具，Owner 暂时不可用时仍可判断。
        AbstractVehicle launcher = getProjectileLauncher(projectile);
        Entity owner = projectile.getOwner();
        return isFriendlyFireSource(vehicle, launcher, owner)
                || controller != null && (areOperatorsFriendly(controller, owner)
                || launcher != null && (areOperatorsFriendly(controller, launcher.getDriver())
                || areTeamsAllied(controller.getTeam(), launcher.getTeam())));
    }

    /** 比较实际操作手，友方 AI 与玩家双向互认。 */
    /** 判断两个操作者/乘员是否互为友方：同队玩家、同固定阵营 gunner、炮手与友方放置者。 */
    public static boolean areOperatorsFriendly(@Nullable Entity a, @Nullable Entity b) {
        if (a == null || b == null) {
            return false;
        }
        if (a == b || areTeamsAllied(a.getTeam(), b.getTeam())) {
            return true;
        }
        if (a instanceof GunnerEntity first && b instanceof GunnerEntity second) {
            return sameFixedFaction(first, second);
        }
        return a instanceof GunnerEntity first && isFriendlyGunnerToPlayer(first, b)
                || b instanceof GunnerEntity second && isFriendlyGunnerToPlayer(second, a);
    }

    /** 固定阵营沿用互认，TEAM 的关系由双方实际队伍判定。 */
    public static boolean sameFixedFaction(GunnerEntity first, GunnerEntity second) {
        RVP_EnumGunnerFaction faction = first.getProfileFaction();
        return faction != RVP_EnumGunnerFaction.TEAM && faction == second.getProfileFaction();
    }

    private static boolean isFriendlyGunnerToPlayer(GunnerEntity gunner, Entity other) {
        RVP_EnumGunnerFaction faction = gunner.getProfileFaction();
        return other instanceof Player && (faction == RVP_EnumGunnerFaction.FRIENDLY
                || faction != RVP_EnumGunnerFaction.ENEMY && gunner.isOwnedBy(other));
    }

    /** 发射载具、乘员或 Minecraft 队伍任一友方关系成立时，保护该来源的弹药。 */
    public static boolean isFriendlyFireSource(AbstractVehicle vehicle, @Nullable AbstractVehicle launcher,
                                              @Nullable Entity owner) {
        // 仅在没有历史对象时使用正在操作的来源。
        var relation = RVP_IffApi.managedRelation(vehicle, owner != null ? owner : launcher);
        if (relation != null) return relation.friendly();
        // 诱饵和弹药可能在其他平台发出，分别核对操作者和发射载具。
        if (isFriendlyToCrew(vehicle, owner)) {
            return true;
        }
        return launcher != null && (vehicle.getUUID().equals(launcher.getUUID())
                || isFriendlyToCrew(vehicle, launcher.getDriver()) || isCrewAlliedToTeam(vehicle, launcher.getTeam()));
    }

    /** 无法取得实际操作者的照射与告警，使用双方当前乘员。 */
    public static boolean areCombatVehiclesFriendly(AbstractVehicle first, AbstractVehicle second) {
        // 先确认整车控制方，不能借第二个乘员分支重新认友。
        var relation = RVP_IffApi.managedRelation(first, second);
        if (relation != null) return relation.friendly();
        if (isFriendlyFireSource(first, second, null) || isFriendlyFireSource(second, first, null)) {
            return true;
        }
        for (Entity passenger : second.getPassengers()) {
            if (isFriendlyToCrew(first, passenger)) {
                return true;
            }
        }
        return false;
    }

    /** 驾驶员可能尚未进入乘客列表，两个入口都参与。 */
    private static boolean isFriendlyToCrew(AbstractVehicle vehicle, @Nullable Entity other) {
        if (other == null) {
            return false;
        }
        if (other == vehicle || areOperatorsFriendly(vehicle.getDriver(), other)
                || areTeamsAllied(vehicle.getTeam(), other.getTeam())) {
            return true;
        }
        for (Entity passenger : vehicle.getPassengers()) {
            if (areOperatorsFriendly(passenger, other)) {
                return true;
            }
        }
        return false;
    }

    /** 载具本身的队伍通常来自驾驶位，其他乘员的队伍也计入。 */
    private static boolean isCrewAlliedToTeam(AbstractVehicle vehicle, @Nullable Team team) {
        if (team == null) {
            return false;
        }
        if (areTeamsAllied(vehicle.getTeam(), team)) {
            return true;
        }
        for (Entity passenger : vehicle.getPassengers()) {
            if (areTeamsAllied(passenger.getTeam(), team)) {
                return true;
            }
        }
        return false;
    }

    /** 照射判定：雷达载具非中立且与被照载体敌对时才触发被动电子战。 */
    public static boolean isHostileIllumination(@Nullable AbstractVehicle radarVehicle,
                                                @Nullable AbstractVehicle ewVehicle) {
        if (radarVehicle == null || ewVehicle == null) return false;
        // 被动响应仅排除已确认友方。独立环境继续保留原中立车辆限制。
        var relation = RVP_IffApi.managedRelation(ewVehicle, radarVehicle);
        if (relation != null) return !relation.friendly();
        if (isNeutralRadarVehicle(radarVehicle)) {
            return false;
        }
        return !areVehiclesFriendly(radarVehicle, ewVehicle);
    }

    /**
     * 假目标对该观察方（雷达/gunner 所属载具）是否为"可攻击的敌方幻影"。
     * 归属方与其友方不可见/不可锁/不攻击（§7.3 过滤 + §7.4 看门狗共用）。
     */
    public static boolean isDecoyHostileTo(@Nullable RVP_EcmDecoyEntity decoy,
                                           @Nullable AbstractVehicle observerVehicle) {
        if (decoy == null || observerVehicle == null || observerVehicle.level().isClientSide()) {
            return false;
        }
        Entity owner = observerVehicle.level().getEntity(decoy.getOwnerVehicleId());
        if (!(owner instanceof AbstractVehicle ownerVehicle)) {
            // 归属载具已不存在：假目标无害，视为友方（不攻击、随寿命自然消亡）
            return false;
        }
        // 自动处理仅接受已确认敌方，按生成时的身份判断。
        var relation = RVP_IffApi.managedRelation(observerVehicle, decoy);
        return relation != null ? relation == RVP_EnumIffRelation.HOSTILE
                : !areVehiclesFriendly(observerVehicle, ownerVehicle);
    }
}
