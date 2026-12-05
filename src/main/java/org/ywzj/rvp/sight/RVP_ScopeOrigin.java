package org.ywzj.rvp.sight;

import net.minecraft.world.phys.Vec3;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

public final class RVP_ScopeOrigin {
    private RVP_ScopeOrigin() {}

    /** 与开镜相机共用挂点语义，操作者挂点也能在专服计算。 */
    public static Vec3 position(WeaponUnit unit, float partialTick) {
        boolean operatorSight = unit.getOpticalSightType() == WeaponUnitData.OpticalSightType.OPERATOR;
        if (!operatorSight && unit.getData().getOpticalSightOffset() != null) {
            return unit.worldOpticalSightPosition(partialTick);
        }
        Vec3 operatorOffset = unit.getData().getOperatorViewOffset();
        if (operatorOffset == null) {
            double eyeHeight = unit.getOwner() == null ? 2 : unit.getOwner().getEyeHeight();
            return unit.worldPosition(unit.getPivotOffset().add(0, eyeHeight, 0), partialTick);
        }
        Vec3 local = unit.getPivotOffset().add(operatorOffset);
        return operatorSight && unit.xTurnGroup != null
                ? unit.worldPositionWithGroupRot(local, unit.xTurnGroup, partialTick)
                : unit.worldPosition(local, partialTick);
    }
}
