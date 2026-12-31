package org.ywzj.rvp.mixin;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.ywzj.rvp.weapon.RVP_RocketBallistics;
import org.ywzj.vehicle.entity.weapon.AmmoEntity;
import org.ywzj.vehicle.entity.weapon.RocketEntity;

@Mixin(value = RocketEntity.class, remap = false)
public abstract class RocketEntityMixin extends AmmoEntity {

    protected RocketEntityMixin(EntityType<? extends Projectile> entityType, Level level, ResourceLocation weaponId) {
        super(entityType, level, weaponId);
    }

    @Inject(
            method = "calculateMovement()Lnet/minecraft/world/phys/Vec3;",
            at = @At("HEAD"),
            cancellable = true,
            remap = false
    )
    private void ywzj_rvp$ballisticRocketTick(CallbackInfoReturnable<Vec3> ci) {
        RVP_RocketBallistics.Params params = RVP_RocketBallistics.resolve(this.getWeaponId());
        if (params == null) {
            return;
        }
        Vec3 velocity = this.getDeltaMovement();
        // Integrate once. AmmoEntity owns the segment, including any chunk wait.
        this.setDeltaMovement(RVP_RocketBallistics.stepVelocity(velocity, params));
        ci.setReturnValue(velocity);
    }
}
