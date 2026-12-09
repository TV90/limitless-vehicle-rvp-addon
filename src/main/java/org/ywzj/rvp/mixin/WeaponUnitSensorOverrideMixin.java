package org.ywzj.rvp.mixin;

import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.ywzj.rvp.config.RVP_VehicleExtendedConfigManager;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.vehicle.RVP_FcsState;
import org.ywzj.rvp.vehicle.RVP_OrdinaryOpticalSight;
import org.ywzj.rvp.weapon.core.RVP_FocusLockSnapState;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

/**
 * 武器级火控覆盖（公共端）：
 * <ul>
 *   <li><b>传感器覆盖</b>：当前 RVP 武器数据带 {@code fire_control_sensor_type_override} 时，
 *   {@link WeaponUnit#getFireControlSensorType()} 直接返回覆盖值——站级静态传感器被"替换"
 *   而非与覆盖并存。使本体内部消费点（RF 自动锁 tick、IR/RF 导引头圈、锁定分支等）与
 *   RVP 消费点（{@code RVP_WeaponSensorHelper}）看到同一个有效传感器。</li>
 *   <li><b>FCS 失效</b>：稳定器在物理层真正关闭（本体 {@code tickRot} 直接读私有字段，
 *   见 {@link #rvp$fcsGateStabilizerField}）。</li>
 * </ul>
 *
 * <p>安全说明：handler 只引用公共类（RVP_WeaponBase / RVP_WeaponData / 本体枚举），
 * 无任何 @OnlyIn(CLIENT) 类型；WeaponUnit 在公共数组已有 3 个既有 mixin（改脏状态
 * 与帧重算行为不变）。未声明传感器的武器站可以使用载具级默认值。</p>
 */
@Mixin(value = WeaponUnit.class, remap = false)
public class WeaponUnitSensorOverrideMixin {

    /** 本体缓存的世界请求方向，仅交给既有稳定器转发处理。 */
    @Shadow private Vec3 worldAimVec;
    /** 本体缓存的上一刻实际世界方向，不在 Mixin 中另存运动状态。 */
    @Shadow private Vec3 worldVec;

    @Inject(method = "getFireControlSensorType", at = @At("HEAD"), cancellable = true, remap = false)
    private void ywzj_rvp$overrideSensorTypeByCurrentWeapon(CallbackInfoReturnable<WeaponUnitData.FireControlSensorType> cir) {
        WeaponUnit self = (WeaponUnit) (Object) this;
        // 焦点吸附锁定期间按 EO 口径校验：观瞄站静态传感器常为 NONE（实际的 EO 来自
        // 武器 eo_ccip 动态语义），若返回 NONE 本体实体验证分支会每刻把刚建立的吸附锁清掉。
        if (RVP_FocusLockSnapState.isSnapped(self)) {
            cir.setReturnValue(WeaponUnitData.FireControlSensorType.EO);
            return;
        }
        // 必须经 currentPrimary 解包：当前武器可能是 VehicleMultiWeapons（二选一组，
        // 如 AH64 导弹站的 ir/arh 组）或 Agent 代理——二者均非 RVP_WeaponBase，
        // 不解包会导致覆盖判定失败、站级静态值泄漏（表现为两种传感器并存）。
        AbstractVehicleWeapon<?> weapon = RVP_WeaponResolveHelper.currentPrimary(self);
        if (weapon instanceof RVP_WeaponBase rvpWeapon) {
            RVP_WeaponData data = rvpWeapon.getData();
            WeaponUnitData.FireControlSensorType override = data.getFireControlSensorTypeOverride();
            if (override != null) {
                cir.setReturnValue(override);
                return;
            }
        }
        // 本体会把传感器查询委托给活动子站；保持委托，让子站先读取自身声明。
        var current = self.getCurrentWeapon().orElse(null);
        if (current != null && current.getWeaponUnit() != self) {
            return;
        }
        // 调用载具默认配置，只给未明确声明传感器的武器站补值。
        var inherited = RVP_VehicleExtendedConfigManager.INSTANCE.get(self.getVehicle())
                .inheritedFireControlSensor(self.getId());
        if (inherited != null) {
            cir.setReturnValue(inherited);
        }
    }

    /** 固定翼观瞄在父类写角前分流，外层部件刻仍负责结构刷新。 */
    @Inject(method = "tickRot", at = @At("HEAD"), cancellable = true, remap = false)
    private void ywzj_rvp$advanceAircraftSight(CallbackInfo ci) {
        WeaponUnit self = (WeaponUnit) (Object) this;
        // 调用双端姿态推进；其他站继续执行本体与既有稳定器入口。
        if (RVP_OrdinaryOpticalSight.advanceAircraft(self, worldAimVec, worldVec)) {
            // 调用本体世界方向换算，保留原 tickRot 尾部缓存刷新。
            worldVec = self.worldVec();
            ci.cancel();
        }
    }

    /** 本体直接读取稳定器字段；非接管站保留现有 FCS 门与过极点修正。 */
    @Redirect(method = "tickRot", remap = false, at = @At(value = "FIELD", remap = false,
            target = "Lorg/ywzj/vehicle/vehicle/part/WeaponUnit;withStabilizer:Z", opcode = Opcodes.GETFIELD))
    private boolean rvp$fcsGateStabilizerField(WeaponUnit self) {
        // 调用普通观瞄连续解角，复用当前读取点；其他站仍只执行原有 FCS 门。
        return RVP_OrdinaryOpticalSight.useBaseStabilizer(self, worldAimVec, worldVec);
    }

    /** FCS 失效时其余虚方法调用方（本体观瞄文字、乘员视角随车体转动等）同样读到稳定器关闭。 */
    @Inject(method = "withStabilizer", at = @At("HEAD"), cancellable = true, remap = false)
    private void rvp$fcsGateStabilizer(CallbackInfoReturnable<Boolean> cir) {
        if (RVP_FcsState.isDestroyed((WeaponUnit) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
