package org.ywzj.rvp.mixin;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.ywzj.rvp.client.state.RVP_ThirdPersonAim;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;

/**
 * 第三人称/座舱视角炮管瞄准取点改为“只对 MC 方块算障碍，不对载具/玩家/生物算障碍”。
 *
 * <p>本体 {@code LocalVehiclePlayer.tickAim()}（原源码第 239 行）调用
 * {@code weaponUnit.aim(freeAimPos())} 驱动炮管目标角；{@code freeAimPos()} 走
 * {@code cameraAimHit(CAMERA_UPWARD_ANGLE)} → {@code VectorUtil.hitPosition}，后者会把
 * 更近的实体（载具/玩家/生物）交点作为瞄准点，导致靠近载具时炮管从低位枢轴指向相机射线上的
 * 近点而上抬。这里只重定向 tickAim 内这一个调用点，把取点换成只做方块裁剪的远点。</p>
 *
 * <p>不改 {@code freeAimPos()} 本身，因此 EO 锁定（{@code WeaponUnit.fireControlLock}）和
 * RVP 既有 {@code freeAimPos()} 调用保持原语义；目标 {@code LocalVehiclePlayer} 是
 * {@code @OnlyIn(CLIENT)} 纯客户端类，本 Mixin 仅登记在 {@code ywzj_rvp.mixins.json}
 * 的 {@code client} 数组，不进入公共数组、不改动任何带毒公共本体类。</p>
 */
@Mixin(value = LocalVehiclePlayer.class, remap = false)
public class LocalVehiclePlayerThirdPersonAimMixin {

    @Redirect(
            method = "tickAim",
            at = @At(
                    value = "INVOKE",
                    target = "Lorg/ywzj/vehicle/vehicle/LocalVehiclePlayer;freeAimPos()Lnet/minecraft/world/phys/Vec3;",
                    remap = false),
            remap = false
    )
    private Vec3 ywzj_rvp$blockOnlyFreeAimPos(LocalVehiclePlayer local) {
        // 调用本项目辅助取点：保持与本体内联 freeAimPos() 相同的相机起点、上仰角与视距，只把实体命中剔除。
        return RVP_ThirdPersonAim.blockOnlyFreeAimPoint(local);
    }
}
