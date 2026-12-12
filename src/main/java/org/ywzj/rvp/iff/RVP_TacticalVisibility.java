package org.ywzj.rvp.iff;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.iff.api.RVP_IffIdentity;
import org.ywzj.rvp.iff.api.RVP_IffMatch;
import org.ywzj.rvp.targeting.RVP_MarkedTargetManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.HashSet;
import java.util.Set;

/** 仅用于地图情报发布，绝不从客户端绘制开关或渲染缓存推导授权。 */
public final class RVP_TacticalVisibility {
    private RVP_TacticalVisibility() {}

    /** 终止事件与在途坐标使用同一接收者检查。 */
    public static boolean canSee(ServerPlayer viewer, Entity target) {
        // 单次事件同样需要校验当前对局与当前岗位。
        return forViewer(viewer).canSee(target);
    }

    /** 同一张地图快照只收集一次接收者可见的标记与当前岗位已发现的编号。 */
    public static Access forViewer(ServerPlayer player) {
        var match = RVP_IffApi.findMatch(player.serverLevel());
        return forViewer(player, match);
    }

    /** 同一维度批量生成快照时复用已选定的对局视图。 */
    public static Access forViewer(ServerPlayer player, RVP_IffMatch match) {
        var viewer = RVP_IffApi.identityOf(match, player);
        Set<Integer> ids = new HashSet<>();
        if (viewer != null && viewer.canShareMarks()) {
            // 个人标记和阵营标记已在管理器中过滤。
            for (var mark : RVP_MarkedTargetManager.getMarkedEntityEntries(player)) ids.add(mark.entityId());
            if (player.getVehicle() instanceof AbstractVehicle car
                    && car.getOwnOperatorUnit(player) instanceof WeaponUnit station) {
                // 只接受实际岗位已获得的接触，乘客不能继承整车其它席位的权限。
                for (var radar : station.getRootParentWeaponUnit().getRadarUnits()) {
                    if (radar == null || radar.isUiHide() || !radar.isOn()) continue;
                    radar.getDetectedEntities().forEach((id, contact) -> {
                        ids.add(id);
                        if (contact != null && contact.entity != null) ids.add(contact.entity.getId());
                    });
                    if (radar.getLockedEntity() != null) ids.add(radar.getLockedEntity().getId());
                }
            }
        }
        return new Access(player, match, viewer, ids);
    }

    /** @param player 接收者 @param match 本次对局视图 @param viewer 当前身份 @param ids 已获得的位置编号 */
    public record Access(ServerPlayer player, RVP_IffMatch match, RVP_IffIdentity viewer, Set<Integer> ids) {
        public boolean canSee(Entity target) {
            if (target == null || target.level() != player.level() || player.isSpectator()) return false;
            if (match == null) return true;
            // 单个事件路径和批量下发路径共用一套判定。
            var relation = RVP_IffService.relation(player, viewer, target, RVP_IffApi.identityOf(match, target));
            return canSee(target, relation);
        }

        /** 参数必须是当前服务器批次计算的关系，不能接受客户端输入。 */
        public boolean canSee(Entity target, RVP_EnumIffRelation relation) {
            if (player.isSpectator() || target.level() != player.level()) return false;
            if (match == null) return true;
            // 在任何正面授权之前排除旧轮次事件。
            if (!viewer.known() || !RVP_IffApi.allowsContact(match, target)) return false;
            // 部署地图可看己方图层，未部署者不得借用旧标记或继承上次部署的发现结果。
            if (relation.friendly()) return true;
            if (!viewer.canShareMarks()) return false;
            if (ids.contains(target.getId())) return true;
            try {
                // 继承权限必须由对局方按成员及部署代次重新验证。
                return match.inheritedVisibility(player, target);
            } catch (RuntimeException | LinkageError error) {
                RVP_IffApi.warn(error);
                return false;
            }
        }
    }
}
