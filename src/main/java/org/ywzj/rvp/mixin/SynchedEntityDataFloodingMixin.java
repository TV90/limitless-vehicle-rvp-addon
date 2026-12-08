package org.ywzj.rvp.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.ywzj.rvp.vehicle.RVP_EngineFlooding;

/** 通过双端安全的原版同步数据入口接管进水功率。 */
@Mixin(SynchedEntityData.class)
public abstract class SynchedEntityDataFloodingMixin {
    /** 同步数据的所属实体。别名对应 Forge 1.20.1 的发布环境。 */
    @Shadow(remap = false, aliases = "f_135344_")
    @Final
    private Entity entity;

    @Inject(method = {
            "set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;)V",
            "m_135381_(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;)V"
    }, at = @At("HEAD"), cancellable = true, remap = false)
    @SuppressWarnings("unchecked")
    private <T> void rvp$applyFlooding(EntityDataAccessor<T> key, T value, CallbackInfo callback) {
        // 让 RVP 只在本体进水功率结算时返回可保留的功率。
        float power = RVP_EngineFlooding.replacementPower(entity, key, value);
        if (power > 0) {
            // 走原版三参数入口，照常更新同步数据和脏标记。
            ((SynchedEntityData) (Object) this).set((EntityDataAccessor<Float>) key, power, false);
            callback.cancel();
        }
    }
}
