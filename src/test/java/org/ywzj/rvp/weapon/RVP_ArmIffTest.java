package org.ywzj.rvp.weapon;

import org.junit.jupiter.api.Test;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import static org.junit.jupiter.api.Assertions.*;

/** ARM 敌我识别：托管关系只认 HOSTILE，缺目标/观察者一律拒绝。 */
class RVP_ArmIffTest {
    @Test
    void managedRelationOnlyAllowsHostile() {
        assertTrue(RVP_ArmIff.allowsManagedRelation(RVP_EnumIffRelation.HOSTILE));
        assertFalse(RVP_ArmIff.allowsManagedRelation(RVP_EnumIffRelation.OWN));
        assertFalse(RVP_ArmIff.allowsManagedRelation(RVP_EnumIffRelation.FRIENDLY));
        assertFalse(RVP_ArmIff.allowsManagedRelation(RVP_EnumIffRelation.UNKNOWN));
        assertFalse(RVP_ArmIff.allowsManagedRelation(null));
    }

    @Test
    void missingTargetOrObserverIsDenied() {
        assertFalse(RVP_ArmIff.allowsTarget(null, (AbstractVehicle) null));
        assertFalse(RVP_ArmIff.allowsTarget(null, (AbstractVehicle) null, (AbstractVehicle) null));
        assertFalse(RVP_IffApi.canAntiRadiationTarget(null, (AbstractVehicle) null));
        assertFalse(RVP_IffApi.canAntiRadiationTarget(null, null, null));
    }
}
