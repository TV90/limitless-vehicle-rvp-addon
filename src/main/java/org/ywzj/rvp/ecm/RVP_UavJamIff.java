package org.ywzj.rvp.ecm;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.uav.RVP_DeployableUavService;
import org.ywzj.rvp.uav.RVP_LinkedUavStateTable;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.ArrayList;
import java.util.List;

/**
 * 主动 ECM 对部署式车载无人机的敌我识别。
 *
 * <p>对局内（BFMC 等通过 {@link RVP_IffApi#registerProvider} 注册的提供器）只使用提供器
 * 返回的同局身份关系；身份未知、跨局或查询异常时不进行自动干扰。局外沿用 RVP 独立规则：
 * 同 team 玩家、同 faction gunner 不能干扰相同阵营的无人机，判断依据为无人机自身乘员、
 * 关联母车的驾驶/乘员及母车座位锁持有者。</p>
 */
public final class RVP_UavJamIff {

    private RVP_UavJamIff() {
    }

    /**
     * 主动 ECM 是否可将该部署式车载无人机作为敌对目标干扰。
     *
     * @param ecmVehicle 触发干扰的 ECM 载具
     * @param operator   实际操作者（玩家/炮手）；为空时回退 ECM 载具驾驶者
     * @param uav        候选目标
     * @return 仅当目标为存活的部署式子车且确定为敌对/非同阵营时返回 true
     */
    public static boolean canJam(@Nullable AbstractVehicle ecmVehicle,
                                 @Nullable Entity operator,
                                 @Nullable AbstractVehicle uav) {
        if (ecmVehicle == null || uav == null || ecmVehicle == uav || !ecmVehicle.isAlive()
                || !uav.isAlive() || uav.isDestroyed() || ecmVehicle.level() != uav.level()) {
            return false;
        }
        if (!(uav.level() instanceof ServerLevel level)) {
            return false;
        }
        if (!RVP_LinkedUavStateTable.isDeployableUavInstance(uav)) {
            return false;
        }
        AbstractVehicle parent = resolveParent(uav);
        Entity actor = operator != null ? operator : ecmVehicle.getDriver();
        // 干扰者本人/同车成员不可能成为自己的干扰目标。
        if (actor != null && (actor == uav || uav.getPassengers().contains(actor)
                || parent != null && (actor == parent || parent.getPassengers().contains(actor)))) {
            return false;
        }
        if (RVP_IffApi.findMatch(level) != null) {
            // 调用统一对局 IFF API：BFMC 提供器决定玩家/gunner/载具/子车的同局身份。
            return managedRelation(level, ecmVehicle, actor, uav, parent) == RVP_EnumIffRelation.HOSTILE;
        }
        return !isFriendlyIndependent(ecmVehicle, actor, uav, parent);
    }

    /** 沿部署关系解析母车；母车不在当前维度/未加载时返回 null。 */
    @Nullable
    private static AbstractVehicle resolveParent(AbstractVehicle uav) {
        return RVP_DeployableUavService.getLinkedParent(uav).orElse(null);
    }

    /**
     * 对局内身份关系：观察者优先取实际操作者，目标侧依次检查无人机、关联母车及其乘员/座位锁持有者，
     * 以便提供器只登记了父车或乘员时仍能给出同局阵营关系，而不是落回原版队伍猜测。
     */
    private static RVP_EnumIffRelation managedRelation(ServerLevel level, AbstractVehicle ecmVehicle,
                                                       @Nullable Entity actor, AbstractVehicle uav,
                                                       @Nullable AbstractVehicle parent) {
        List<Entity> observers = new ArrayList<>();
        if (actor != null) {
            observers.add(actor);
        }
        if (!observers.contains(ecmVehicle)) {
            observers.add(ecmVehicle);
        }
        List<Entity> subjects = new ArrayList<>();
        subjects.add(uav);
        if (parent != null && parent != uav) {
            subjects.add(parent);
        }
        for (Entity associated : collectAssociated(uav, parent)) {
            if (!subjects.contains(associated)) {
                subjects.add(associated);
            }
        }
        for (Entity observer : observers) {
            for (Entity subject : subjects) {
                if (observer == subject) {
                    return RVP_EnumIffRelation.OWN;
                }
                if (subject == null || subject.level() != level) {
                    continue;
                }
                // 调用统一 API：局内 UNKNOWN 不是可干扰对方的授权，继续尝试其它同局身份来源。
                var relation = RVP_IffApi.managedRelation(observer, subject);
                if (relation != null && relation != RVP_EnumIffRelation.UNKNOWN) {
                    return relation;
                }
            }
        }
        return RVP_EnumIffRelation.UNKNOWN;
    }

    /**
     * 独立规则：同 team 玩家、同 faction gunner 不能干扰相同阵营的无人机。
     * 目标侧阵营取自无人机自身乘员、母车乘员与母车座位锁玩家。
     */
    private static boolean isFriendlyIndependent(AbstractVehicle ecmVehicle, @Nullable Entity actor,
                                                 AbstractVehicle uav, @Nullable AbstractVehicle parent) {
        List<Entity> associated = collectAssociated(uav, parent);
        // 先复用既有载具友方原语（含玩家队伍、gunner 固定阵营、放置者链与联盟关系）。
        if (RVP_EcmIff.areCombatVehiclesFriendly(ecmVehicle, uav)) {
            return true;
        }
        if (parent != null && RVP_EcmIff.areCombatVehiclesFriendly(ecmVehicle, parent)) {
            return true;
        }
        List<Entity> observers = new ArrayList<>();
        if (actor != null) {
            observers.add(actor);
        }
        // 无实际触发者时退回 ECM 载具乘员，覆盖无人车自动释放场景。
        if (observers.isEmpty()) {
            observers.addAll(collectAssociated(ecmVehicle, null));
        }
        for (Entity observer : observers) {
            if (observer == ecmVehicle) {
                continue;
            }
            for (Entity target : associated) {
                if (observer == target) {
                    return true;
                }
                // 调用 RVP 操作者友方判定：同队玩家、同固定阵营 gunner、炮手与其友方放置者。
                if (target != null && RVP_EcmIff.areOperatorsFriendly(observer, target)) {
                    return true;
                }
            }
            // 观察者与无人机/母车本身的团队同盟（覆盖只有车辆没有驾驶员的情况）。
            if (RVP_EcmIff.areTeamsAllied(observer.getTeam(), uav.getTeam())
                    || parent != null && RVP_EcmIff.areTeamsAllied(observer.getTeam(), parent.getTeam())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 收集代表载具控制方的实体：驾驶员、全部乘员；传入母车时再补充母车乘员与座位锁持有玩家。
     */
    private static List<Entity> collectAssociated(AbstractVehicle vehicle, @Nullable AbstractVehicle parent) {
        List<Entity> out = new ArrayList<>();
        addOwnerEntities(out, vehicle);
        if (parent != null) {
            addOwnerEntities(out, parent);
            // 玩家切去驾驶子车时母车为空座，座位锁仍记录原操作玩家。
            var lock = RVP_DeployableUavService.getSeatLock(parent);
            if (lock != null && parent.level() instanceof ServerLevel level) {
                if (lock.ownerPlayerUuid() != null) {
                    ServerPlayer owner = level.getServer().getPlayerList().getPlayer(lock.ownerPlayerUuid());
                    if (owner != null && !out.contains(owner)) {
                        out.add(owner);
                    }
                }
                if (lock.ownerPlayerId() >= 0) {
                    Entity byId = level.getEntity(lock.ownerPlayerId());
                    if (byId != null && !out.contains(byId)) {
                        out.add(byId);
                    }
                }
            }
        }
        return out;
    }

    private static void addOwnerEntities(List<Entity> out, AbstractVehicle vehicle) {
        if (vehicle == null) {
            return;
        }
        Entity driver = vehicle.getDriver();
        if (driver != null && !out.contains(driver)) {
            out.add(driver);
        }
        for (Entity passenger : vehicle.getPassengers()) {
            if (passenger != null && !out.contains(passenger)) {
                out.add(passenger);
            }
        }
    }
}
