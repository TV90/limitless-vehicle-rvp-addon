package org.ywzj.rvp.iff;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.targeting.RVP_MarkedTargetManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 独立运行时复用已有的车辆、乘员、记分板及 Gunner 判定。 */
public final class RVP_DefaultIff {
    private RVP_DefaultIff() {}

    public static RVP_EnumIffRelation relation(Entity viewer, Entity target) {
        // 同车及自身优先保留个人表现。
        if (viewer == target || RVP_MarkedTargetManager.markerTarget(viewer) == target) return RVP_EnumIffRelation.OWN;
        if (viewer instanceof Player player) {
            // 保留独立地图对整车乘员的友军检查。
            if (target instanceof AbstractVehicle car && RVP_EcmIff.isFriendlyVehicleFor(player, car)) {
                return RVP_EnumIffRelation.FRIENDLY;
            }
            // 独立标记负责原版单位和固定阵营。
            return switch (RVP_MarkedTargetManager.classifyIff(player, target)) {
                case RVP_MarkedTargetManager.IFF_FRIENDLY -> RVP_EnumIffRelation.FRIENDLY;
                case RVP_MarkedTargetManager.IFF_HOSTILE -> RVP_EnumIffRelation.HOSTILE;
                default -> RVP_EnumIffRelation.UNKNOWN;
            };
        }
        // 车辆双方沿用原有驾驶员与乘员关系。
        if (viewer instanceof AbstractVehicle a && target instanceof AbstractVehicle b) {
            return RVP_EcmIff.areVehiclesFriendly(a, b) ? RVP_EnumIffRelation.FRIENDLY : RVP_EnumIffRelation.HOSTILE;
        }
        if (RVP_EcmIff.areTeamsAllied(viewer.getTeam(), target.getTeam())) return RVP_EnumIffRelation.FRIENDLY;
        return target.getTeam() == null ? RVP_EnumIffRelation.UNKNOWN : RVP_EnumIffRelation.HOSTILE;
    }
}
