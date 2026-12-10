package org.ywzj.rvp.mixin.accessor;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

@Mixin(value = WeaponUnit.class, remap = false)
public interface WeaponUnitBoltIndexAccessor {
    @Accessor("currentBoltIndex")
    int rvp$getCurrentBoltIndex();

    @Accessor("currentBoltIndex")
    void rvp$setCurrentBoltIndex(int index);
}
