package org.ywzj.rvp.mixin;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.client.resource.vehicle.AmmoDisplay;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

/** 本体开火动态光按 display.hasLight 放行所有 RVP 弹药；仅 rvp:machinegun 保留炮口光。 */
@OnlyIn(Dist.CLIENT)
@Mixin(value = AbstractVehicleWeapon.class, remap = false)
public abstract class AbstractVehicleWeaponMuzzleLightMixin {

    @Redirect(method = "onClientFire", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/ywzj/vehicle/client/resource/vehicle/AmmoDisplay;hasLight()Z"))
    private boolean ywzj_rvp$onlyMachinegunMuzzleLight(AmmoDisplay display) {
        AbstractVehicleWeapon<?> self = (AbstractVehicleWeapon<?>) (Object) this;
        AbstractVehicleWeapon<?> weapon = RVP_WeaponResolveHelper.unwrap(self);
        Object data = (weapon != null ? weapon : self).getData();
        boolean allowed = !(data instanceof RVP_WeaponData rvp)
                || rvp.getWeaponKind() == RVP_EnumWeaponKind.MACHINEGUN;
        return allowed && display.hasLight();
    }
}
