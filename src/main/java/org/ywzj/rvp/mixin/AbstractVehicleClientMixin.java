package org.ywzj.rvp.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess;
import org.ywzj.rvp.client.drive.RVP_DriveClient;
import org.ywzj.rvp.client.performance.RVP_VehicleBounds;

/**
 * 本体载具的客户端行为接管点：
 * <ul>
 *   <li>整车击毁后取消本体持续冒烟，保留水面气泡；RVP 烟团由独立客户端事件发射。</li>
 *   <li>载具间切换时保护本地座位状态，等待目标载具的座位同步包更新。</li>
 * </ul>
 * 仅列入 mixin 配置的 client 数组，服务端不加载这些客户端行为。
 */
@Mixin(AbstractVehicle.class)
public abstract class AbstractVehicleClientMixin implements RVP_DriveClient.MountInterpolation {

    /** 本体完成结构和部件装配后才允许读取 OBB，构造期仍走原方法。 */
    @Shadow(remap = false)
    protected boolean dataInitialized;

    /** 仅转发客户端整车包围盒的计算，不改动命中检测使用的 OBB 列表。 */
    @Inject(method = "makeBoundingBox", at = @At("HEAD"), cancellable = true)
    private void ywzj_rvp$vehicleBounds(CallbackInfoReturnable<AABB> cir) {
        // 未接管的状态由本体自行处理，包括单人游戏内置服务端。
        AABB bounds = RVP_VehicleBounds.calculate((AbstractVehicle) (Object) this, dataInitialized);
        if (bounds != null) {
            cir.setReturnValue(bounds);
        }
    }

    @Shadow(remap = false)
    protected abstract void tickPosAndRot();

    @Unique
    @Override
    public void ywzj_rvp$advanceMountPose() {
        // 复用本体的有限步位置和三轴插值，避免在没有地形时执行完整 tick。
        tickPosAndRot();
    }

    /**
     * 已击毁整车进入本体 tickParticle 时，取消其烟云和残骸烟。
     * 脱落残件 VehiclePart 独立覆写该方法且不调用 super，不受此注入影响；
     * 子类在 super.tickParticle() 之后的其他粒子逻辑仍会执行。
     */
    @Inject(method = "tickParticle", at = @At("HEAD"), cancellable = true, remap = false)
    private void ywzj_rvp$replaceDestroyedVehicleSmoke(CallbackInfo ci) {
        AbstractVehicle vehicle = (AbstractVehicle) (Object) this;
        if (!vehicle.isDestroyed()) {
            return;
        }
        // 调用本项目双端安全桥：保留本体此方法原有的水面气泡，不直接引用客户端粒子类型。
        RVP_ClientActionsAccess.preserveDestroyedVehicleWaterBubbles(vehicle);
        ci.cancel();
    }

    /**
     * RVP 地面残骸殉燃期间取消本体 FIRE_AMBIENT。
     * 本体使用 playLocalSound，不经过 Forge 位置声音事件，所以只能在既有客户端 Mixin
     * 中做这一处最小 HEAD 转发；具体状态判断仍放在双端安全桥后的客户端控制器内。
     */
    @Inject(method = "tickSound", at = @At("HEAD"), cancellable = true, remap = false)
    private void ywzj_rvp$replaceDestroyedVehicleBurningSound(CallbackInfo ci) {
        AbstractVehicle vehicle = (AbstractVehicle) (Object) this;
        if (!vehicle.isDestroyed()) {
            return;
        }
        // 调用双端安全桥查询地面载具殉燃状态，服务端 NOOP 不会引用客户端类型。
        if (RVP_ClientActionsAccess.shouldSuppressDestroyedVehicleBurning(vehicle)) {
            ci.cancel();
        }
    }

    /**
     * 客户端从一辆载具转移到另一辆载具时，阻止旧载具把 LocalVehiclePlayer 的座位清空。
     * 本体 onLeaveVehicle 会在 toLeave 为 true 时调用 toSeat(null, this)；目标载具接管后，
     * 由 ServerVehicleSeatsChange 完成新座位状态同步。
     */
    @Inject(method = "onLeaveVehicle", at = @At("HEAD"), cancellable = true, remap = false)
    private void ywzj_rvp$keepClientStateOnVehicleTransfer(LivingEntity passenger, CallbackInfo ci) {
        AbstractVehicle self = (AbstractVehicle) (Object) this;
        if (!self.level().isClientSide()) {
            return;
        }
        LocalVehiclePlayer instance = LocalVehiclePlayer.instance;
        if (passenger != instance.getPlayer() || !instance.toLeave) {
            return;
        }
        // 目标车辆已经接管（instance.vehicle 已指向另一辆车），
        // 或玩家已骑上另一辆 AbstractVehicle 时，不允许清空客户端座位状态。
        boolean takingOver = (instance.vehicle != null && instance.vehicle != self)
                || (passenger.getVehicle() instanceof AbstractVehicle other && other != self);
        if (takingOver) {
            ci.cancel();
        }
    }
}
