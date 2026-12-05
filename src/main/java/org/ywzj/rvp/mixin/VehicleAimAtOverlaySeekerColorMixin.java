package org.ywzj.rvp.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import org.ywzj.rvp.client.gui.RVP_ScopeOverlay;
import org.ywzj.rvp.util.RVP_WeaponResolveHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponBase;
import org.ywzj.vehicle.client.gui.VehicleAimAtOverlay;
import org.ywzj.vehicle.client.render.util.GuiHelper;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 武器级导引头圈颜色覆盖：武器 JSON 配置 {@code seeker_color} 后，
 * {@code VehicleAimAtOverlay.render} 中导引头块（IR 小圈 / RF 双圈 / 导引头大圈）
 * 的绘制颜色替换为配置色——未锁定显示配置色，锁定时统一红色指示
 * （对齐固定翼白→红语义；本体直升机绿无红通道，锁定后经红掩码会变黑）。
 *
 * <p>仅包装导引头块（位于编译产物 {@code lambda$render$2}，源码为 render 内
 * {@code getCurrentWeapon().ifPresent(...)} 的 lambda 体）的 4 个
 * {@code GuiHelper.drawCircle} 调用。未配置 {@code seeker_color} 的武器完全走
 * 本体原行为。client 数组：只碰绘制入参，无服务端风险。</p>
 */
@Mixin(value = VehicleAimAtOverlay.class, remap = false)
public class VehicleAimAtOverlaySeekerColorMixin {

    /** ordinal 1：IR 导引头小圈 */
    @WrapOperation(method = "lambda$render$2", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/ywzj/vehicle/client/render/util/GuiHelper;drawCircle(Lcom/mojang/blaze3d/vertex/PoseStack;FFFIFFF)V",
            ordinal = 0))
    private void rvp$seekerCircleIr(PoseStack poseStack, float x, float y, float radius, int color,
                                    float thickness, float start, float end, Operation<Void> original) {
        original.call(poseStack, x, y, radius, rvp$resolveSeekerColor(color), thickness, start, end);
    }

    /** ordinal 2：RF 导引头内圈（当前武器为 RVP ARM 时跳过——双白圈由 RVP 自渲染绿色小四角框替代） */
    @WrapOperation(method = "lambda$render$2", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/ywzj/vehicle/client/render/util/GuiHelper;drawCircle(Lcom/mojang/blaze3d/vertex/PoseStack;FFFIFFF)V",
            ordinal = 1))
    private void rvp$seekerCircleRfInner(PoseStack poseStack, float x, float y, float radius, int color,
                                         float thickness, float start, float end, Operation<Void> original) {
        if (rvp$isArmWeapon()) {
            return;
        }
        original.call(poseStack, x, y, radius, rvp$resolveSeekerColor(color), thickness, start, end);
    }

    /** ordinal 3：RF 导引头外圈（ARM 跳过，同上） */
    @WrapOperation(method = "lambda$render$2", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/ywzj/vehicle/client/render/util/GuiHelper;drawCircle(Lcom/mojang/blaze3d/vertex/PoseStack;FFFIFFF)V",
            ordinal = 2))
    private void rvp$seekerCircleRfOuter(PoseStack poseStack, float x, float y, float radius, int color,
                                         float thickness, float start, float end, Operation<Void> original) {
        if (rvp$isArmWeapon()) {
            return;
        }
        original.call(poseStack, x, y, radius, rvp$resolveSeekerColor(color), thickness, start, end);
    }

    /** ordinal 4：导引头大圈（锁定后仍绘制的那一圈，黑色问题的主要来源） */
    @WrapOperation(method = "lambda$render$2", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/ywzj/vehicle/client/render/util/GuiHelper;drawCircle(Lcom/mojang/blaze3d/vertex/PoseStack;FFFIFFF)V",
            ordinal = 3))
    private void rvp$seekerCircleBig(PoseStack poseStack, float x, float y, float radius, int color,
                                     float thickness, float start, float end, Operation<Void> original) {
        original.call(poseStack, x, y, radius, rvp$resolveSeekerColor(color), thickness, start, end);
    }

    /**
     * 当前操作武器站的当前武器是否 RVP 反辐射导弹（ARM）。
     * 目的：ARM 的导引头圈（离轴四角框 / 头瞄圈）由 {@code RVP_MissileOverlay} 自渲染，
     * 本体 RF 导引头双白圈对其抑制（{@code rvp$seekerCircleRfInner/RfOuter} 消费）。
     */
    @Unique
    private static boolean rvp$isArmWeapon() {
        LocalVehiclePlayer localVehiclePlayer = LocalVehiclePlayer.instance;
        if (localVehiclePlayer == null || !localVehiclePlayer.onVehicle()) {
            return false;
        }
        WeaponUnit weaponUnit = localVehiclePlayer.getWeaponUnit();
        if (weaponUnit == null) {
            return false;
        }
        AbstractVehicleWeapon<?> weapon = RVP_WeaponResolveHelper.currentPrimary(weaponUnit);
        return weapon instanceof RVP_WeaponBase rvpWeapon && rvpWeapon.getData().isAntiRadiationMissile();
    }

    /**
     * 解析导引头圈最终颜色。
     *
     * <p>当前操作武器站的当前武器为 RVP 武器且配置了 {@code seeker_color} 时：
     * 未锁定返回配置色、锁定返回红色；否则原样透传本体传入色。</p>
     */
    @Unique
    private static int rvp$resolveSeekerColor(int incomingColor) {
        LocalVehiclePlayer localVehiclePlayer = LocalVehiclePlayer.instance;
        if (localVehiclePlayer == null || !localVehiclePlayer.onVehicle()) {
            return incomingColor;
        }
        WeaponUnit weaponUnit = localVehiclePlayer.getWeaponUnit();
        if (weaponUnit == null) {
            return incomingColor;
        }
        AbstractVehicleWeapon<?> weapon = RVP_WeaponResolveHelper.currentPrimary(weaponUnit);
        if (!(weapon instanceof RVP_WeaponBase rvpWeapon)) {
            return incomingColor;
        }
        Integer rgb = rvpWeapon.getData().getSeekerColorRgb();
        if (rgb == null) {
            return incomingColor;
        }
        boolean locked = weaponUnit.getLockedEntity() != null;
        // 保留本体计算的透明度通道（含冷却脉动）
        int alpha = incomingColor & 0xFF000000;
        if (locked) {
            // 锁定统一红色指示
            return 0x00FF0000 | alpha;
        }
        return (rgb & 0x00FFFFFF) | alpha;
    }

    /**
     * 武器级 {@code parent_weapon_unit_aim} 覆盖（准心/弹着点显示锚定方向）：
     * render 中按当前操作武器站选中的 RVP 武器的 {@code parent_weapon_unit_aim_override}
     * 决定准心跟随母武器站还是自身挂架；未配置回退本体静态值。
     * 处理器经 {@code LocalVehiclePlayer} 取操作武器站——与本 overlay 渲染的载具同源。
     */
    @Redirect(method = "lambda$render$2", remap = false,
            at = @At(value = "INVOKE", remap = false,
                    target = "Lorg/ywzj/vehicle/vehicle/part/WeaponUnit;isParentWeaponUnitAim()Z"))
    private boolean rvp$parentAimOverrideForOverlay(WeaponUnit aimingWeaponUnit) {
        LocalVehiclePlayer localVehiclePlayer = LocalVehiclePlayer.instance;
        if (localVehiclePlayer != null && localVehiclePlayer.onVehicle()) {
            WeaponUnit operatedUnit = localVehiclePlayer.getWeaponUnit();
            if (operatedUnit != null) {
                Boolean override = RVP_WeaponResolveHelper.resolveParentWeaponUnitAimOverride(
                        RVP_WeaponResolveHelper.currentPrimary(operatedUnit));
                if (override != null) {
                    return override;
                }
            }
        }
        return aimingWeaponUnit.isParentWeaponUnitAim();
    }

    /**
     * [RVP] HUD 锁定目标框接管：本体 VehicleAimAtOverlay（HUD 视角）会调用本体的
     * renderAimLockTarget 画锁定框，而 rvp_scope overlay 的非观瞄分支对同一目标
     * 也画一套 BVR 框/导引头圈——两套渲染器锚点不同（本体 bbox 中心、RVP 探测记录
     * 位置），近距 visibly 分离为"两个近乎重叠的框"。
     *
     * <p>处理：RVP 接管门控命中（存在本机雷达硬锁、RF+无光学瞄、或存在外置雷达条目）时跳过本体绘制，
     * 由 RVP_ScopeOverlay.renderAimLockTarget 统一绘制（额外含 NCTR 目标名与外置
     * 雷达框）；门控不命中（如 j15 观瞄 crt、机炮无传感器）保持本体原行为。
     * 本 Mixin 位于 client 数组、目标为纯客户端 HUD 类，服务端零加载。</p>
     *
     * <p>2026-10-23 适配本体 27552d7：renderAimLockTarget 自 VehicleScopeOverlay 迁入
     * VehicleAimAtOverlay 私有静态方法，重定向目标随之改指同类调用点，回退经 @Shadow 调原实现。</p>
     */
    @Shadow
    private static void renderAimLockTarget(net.minecraft.client.gui.GuiGraphics guiGraphics, float partialTick) {
        throw new AssertionError();
    }

    @Redirect(method = "render", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/ywzj/vehicle/client/gui/VehicleAimAtOverlay;renderAimLockTarget(Lnet/minecraft/client/gui/GuiGraphics;F)V"))
    private void rvp$takeoverHudLockTarget(net.minecraft.client.gui.GuiGraphics guiGraphics, float partialTick) {
        if (!RVP_ScopeOverlay.shouldSkipVanillaAimLockTarget()) {
            renderAimLockTarget(guiGraphics, partialTick);
        }
    }

    // 本体 bfdd69a5 起 aimScreenPosition 增加 partialTick 参数（帧间插值），签名同步跟进。
    @Shadow
    private static net.minecraft.world.phys.Vec3 aimScreenPosition(WeaponUnit weaponUnit, float partialTick) {
        throw new AssertionError();
    }

    @Redirect(method = "render", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/ywzj/vehicle/client/gui/VehicleAimAtOverlay;aimScreenPosition(Lorg/ywzj/vehicle/vehicle/part/WeaponUnit;F)Lnet/minecraft/world/phys/Vec3;"))
    private net.minecraft.world.phys.Vec3 rvp$disguiseAimPosition(WeaponUnit weaponUnit, float partialTick) {
        // 激光意图圈只画炮塔转动误差，自动弹道模式继续使用原有的炮口/观瞄射弹投影。
        if (org.ywzj.rvp.client.firecontrol.RVP_LaserRangefinderClient.usesMode(weaponUnit)) {
            return org.ywzj.rvp.client.firecontrol.RVP_LaserIntent.screenPosition(weaponUnit, partialTick);
        }
        // 无落点准星时将装填圈锚在屏幕中心，其余武器站按意图方向计算位置。
        if (weaponUnit.crosshairStyle == WeaponUnitData.CrosshairStyle.NONE) {
            var window = Minecraft.getInstance().getWindow();
            return new net.minecraft.world.phys.Vec3(window.getGuiScaledWidth() / 2.0, window.getGuiScaledHeight() / 2.0, 1.0);
        }
        // 复用现有重定向：受损观瞄的意图/装填圈与实际弹道准星同源，健康站保留原有提前量。
        net.minecraft.world.phys.Vec3 actual = org.ywzj.rvp.client.state.RVP_ClientTurretTraverseSight
                .actualHitScreenPosition(weaponUnit, partialTick);
        if (actual != null) return actual;
        // FCS 失效：意图圈保留，但回退本体 aimScreenPosition（炮管直线指向），
        // 不再走 disguiseAimWorldPos 的弹道 march/提前量。
        if (org.ywzj.rvp.client.state.RVP_ClientFcsState.isDestroyed(weaponUnit)) {
            return aimScreenPosition(weaponUnit, partialTick);
        }
        if (org.ywzj.rvp.client.state.RVP_ScopeViewSyncClient.disguiseAimActive(weaponUnit)) {
            net.minecraft.world.phys.Vec3 cameraAim =
                    org.ywzj.rvp.client.state.RVP_ScopeViewSyncClient.disguiseAimWorldPos(weaponUnit, partialTick);
            if (cameraAim != null) {
                return org.ywzj.vehicle.util.VectorUtil.worldToScreen(cameraAim);
            }
        }
        return aimScreenPosition(weaponUnit, partialTick);
    }

    /**
     * [RVP] 隐藏本体意图圈：稳定 / 半自动火控下屏幕已有 RVP 预瞄圈，两者叠加互相干扰，
     * 且意图圈取点走相机射线 + 帧间插值，实测比预瞄圈更抖（2026-10-24 用户反馈）。
     *
     * <p>只拦 {@code render} 主体里的第 1 次 {@code drawCircle}（ordinal 0 = 意图圈本体）：
     * 装填进度环由独立的 {@code renderReloadProgress} 绘制，不受影响；导引头圈在
     * {@code lambda$render$2} 里（另一个方法），也不会被误伤；{@code isOnlyPhysicsOnlyVehicleHit}
     * 之外的第三人称准星走 {@code lambda$render$2} 的 {@code drawCrosshair}，同样不受影响。</p>
     *
     * <p>{@code OFF} 模式或非 RVP 武器站：原样调用本体绘制。处理入参为实例方法（与宿主
     * {@code render} 一致），写成 static 会报 modifier mismatch。</p>
     */
    @Redirect(method = "render", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lorg/ywzj/vehicle/client/render/util/GuiHelper;drawCircle(Lcom/mojang/blaze3d/vertex/PoseStack;FFFIFFF)V",
            ordinal = 0))
    private void rvp$hideIntentAimCircle(PoseStack poseStack, float x, float y, float radius, int color,
                                         float thickness, float start, float end) {
        WeaponUnit current = LocalVehiclePlayer.instance == null
                ? null : LocalVehiclePlayer.instance.getWeaponUnit();
        if (org.ywzj.rvp.client.state.RVP_FireControlStabilizerState
                .shouldHideVanillaAimCircle(current)) {
            return;
        }
        GuiHelper.drawCircle(poseStack, x, y, radius, color, thickness, start, end);
    }

    /**
     * [RVP] 武器级准星样式覆盖（{@code crosshair_style_override}）：当前选中武器为配置了
     * 该字段的 RVP 武器时，HUD 准星样式用武器 JSON 的覆盖值替换所属武器站的
     * {@code crosshair_style}——适配"同一武器站内不同挂架武器需要不同准星"。
     * 未配置该字段的武器（含本体武器）原样透传站级样式。
     *
     * <p>注意：本体对 {@code WeaponUnit.crosshairStyle} 的唯一 getfield 读取点在编译产物
     * {@code lambda$render$2}（render 主体的 {@code ifPresent} lambda 内），不在
     * {@code render} 主体——2026-09-07 dev runClient 实测 {@code method="render"} 注入
     * {@code (0/1) succeeded} 崩溃，已改为与同文件其余注入一致的 {@code lambda$render$2}。</p>
     */
    @WrapOperation(method = "lambda$render$2", remap = false, at = @At(value = "FIELD", remap = false,
            target = "Lorg/ywzj/vehicle/vehicle/part/WeaponUnit;crosshairStyle:Lorg/ywzj/vehicle/custom/part/data/WeaponUnitData$CrosshairStyle;"))
    private WeaponUnitData.CrosshairStyle rvp$crosshairStyleOverride(WeaponUnit aimingWeaponUnit,
                                                                     Operation<WeaponUnitData.CrosshairStyle> original) {
        AbstractVehicleWeapon<?> weapon = RVP_WeaponResolveHelper.currentPrimary(aimingWeaponUnit);
        if (weapon instanceof RVP_WeaponBase rvpWeapon) {
            WeaponUnitData.CrosshairStyle override = rvpWeapon.getData().getCrosshairStyleOverride();
            if (override != null) {
                return override;
            }
        }
        return original.call(aimingWeaponUnit);
    }
}
