package org.ywzj.rvp.mixin;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.ywzj.rvp.client.decoration.RVP_DecorationMeshRaycast;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.item.DecorationItem;
import org.ywzj.vehicle.util.VectorUtil;

/**
 * 修复纯 {@code poly_mesh} 载具无法用饰品物品放置饰品：本体 {@code DecorationItem.decorate}
 * 用 {@code VectorUtil.hitBone}（仅 cube 射线）取命中骨，纯 mesh 模型没有 cube 几何时永远返回 null。
 *
 * <p>这里只重定向 {@code decorate} 内唯一一次 {@code VectorUtil.hitBone} 调用：先调用本体原方法，
 * 命中 cube 时原样返回（cube 与混合模型行为不变）；原方法返回 null 时再用
 * {@link RVP_DecorationMeshRaycast} 对烘焙 poly_mesh 三角形求交。不改 {@code VectorUtil.hitBone}
 * 本身、不改放置包与渲染；{@code DecorationItem} 只在 {@code ywzj_rvp.mixins.json} 的
 * {@code client} 数组登记，不进入公共数组、不碰带毒公共本体类。</p>
 */
@Mixin(value = DecorationItem.class, remap = false)
public class DecorationItemMeshHitMixin {

    @Redirect(
            method = "decorate",
            at = @At(
                    value = "INVOKE",
                    target = "Lorg/ywzj/vehicle/util/VectorUtil;hitBone(Lorg/ywzj/vehicle/entity/vehicle/AbstractVehicle;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;)Lorg/ywzj/vehicle/util/VectorUtil$HitBone;",
                    remap = false),
            remap = false
    )
    private VectorUtil.HitBone ywzj_rvp$hitBoneWithMeshFallback(AbstractVehicle vehicle, Vec3 start, Vec3 end, Vec3 forward) {
        if (vehicle == null || vehicle.getVehicleModelInstance() == null) {
            return null;
        }
        // 调用本体原方块射线：保持 cube 模型/混合模型既有放置结果与优先级。
        VectorUtil.HitBone cubeHit = VectorUtil.hitBone(vehicle, start, end, forward);
        if (cubeHit != null) {
            return cubeHit;
        }
        // 纯 mesh 无 cube 命中：调用本项目烘焙三角网格射线补全饰品放置。
        return RVP_DecorationMeshRaycast.raycast(vehicle, start, end, forward);
    }
}
