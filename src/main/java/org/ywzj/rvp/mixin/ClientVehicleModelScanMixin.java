package org.ywzj.rvp.mixin;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.ywzj.rvp.client.resource.RVP_ModelScan;
import org.ywzj.vehicle.client.resource.JsonDataManager;

import java.util.Map;

/** 仅客户端。必须在本体向解析线程池提交任务前筛选，重载完成事件已经晚于堆峰值。 */
@Mixin(value = JsonDataManager.class, remap = false)
public abstract class ClientVehicleModelScanMixin {
    @Inject(method = "prepare(Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)Ljava/util/Map;",
            at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void rvp$prepareModels(ResourceManager manager, ProfilerFiller profiler,
                                   CallbackInfoReturnable<Map<ResourceLocation, ?>> callback) {
        // 筛选器只接管本体模型清单，未识别的管理器和回退场景继续原方法。
        var models = RVP_ModelScan.prepare((JsonDataManager<?>) (Object) this, manager);
        if (models != null) callback.setReturnValue(models);
    }
}
