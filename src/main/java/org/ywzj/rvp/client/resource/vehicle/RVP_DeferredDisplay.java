package org.ywzj.rvp.client.resource.vehicle;

import org.jetbrains.annotations.Nullable;
import org.ywzj.vehicle.client.resource.vehicle.BaseDisplay;
import org.ywzj.vehicle.client.resource.vehicle.VehicleBedrockModel;

/** 供批量维护渲染规则的代码读取已就绪的模型。 */
public interface RVP_DeferredDisplay {
    @Nullable VehicleBedrockModel getLoadedModel();

    /** 只读按需入口。其他实现沿用原生命周期，不被预取或淘汰。 */
    default @Nullable RVP_DeferredVehicleModel deferredBody() {
        return null;
    }

    @Nullable
    static VehicleBedrockModel loadedModel(BaseDisplay display) {
        return display instanceof RVP_DeferredDisplay deferred ? deferred.getLoadedModel() : display.getModel();
    }
}
