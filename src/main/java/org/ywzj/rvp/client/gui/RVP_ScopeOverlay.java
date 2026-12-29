package org.ywzj.rvp.client.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import org.ywzj.rvp.client.state.RVP_RemoteAirDefenseClient;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.ywzj.rvp.config.UIPresetManager;
import org.ywzj.rvp.config.UIPresetManager.UIPosition;
import org.ywzj.rvp.config.UIPresetManager.UIPreset;
import org.ywzj.rvp.config.VehicleUIPresetCache;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.client.firecontrol.RVP_LaserRangefinderClient;
import org.ywzj.rvp.client.state.RVP_ClientFcsState;
import org.ywzj.rvp.client.state.RVP_ClientFocusLock;
import org.ywzj.rvp.client.state.RVP_ClientProjectileRenderInterpolator;
import org.ywzj.rvp.client.state.RVP_FocusLockAim;
import org.ywzj.rvp.client.state.RVP_ClientRadarFriendlyFilter;
import org.ywzj.rvp.client.state.RVP_ClientIff;
import org.ywzj.rvp.ext.RadarUnitDataExt;
import org.ywzj.rvp.ext.WeaponUnitDataExt;
import org.ywzj.rvp.network.S2CExternalRadarSnapshot;
import org.ywzj.rvp.radar.RVP_ExternalRadarLinkHelper;
import org.ywzj.rvp.radar.RVP_RadarRoleHelper;
import org.ywzj.rvp.util.RVP_RadarContactHelper;
import org.ywzj.rvp.weapon.core.RVP_WeaponSensorHelper;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.vehicle.client.gui.VehicleAimAtOverlay;
import org.ywzj.vehicle.client.gui.VehicleHudLayout;
import org.ywzj.vehicle.client.gui.VehicleScopeOverlay;
import org.ywzj.vehicle.client.render.util.Color;
import org.ywzj.vehicle.client.render.util.GuiHelper;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.part.data.RadarUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.weapon.data.VehicleMissileWeaponData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.entity.weapon.AmmoEntity;
import org.ywzj.vehicle.util.RenderHelper;
import org.ywzj.vehicle.util.VectorUtil;
import org.ywzj.vehicle.util.VehicleHudText;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.RotatableUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.pojo.AimContext;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;
import org.ywzj.vehicle.vehicle.weapon.VehicleCannon;
import org.ywzj.vehicle.vehicle.weapon.VehicleMissile;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;

import java.util.Locale;

import static org.ywzj.vehicle.util.RenderHelper.drawRectByCorner;
import static org.ywzj.vehicle.util.RenderHelper.drawSquare;

/**
 * 观瞄覆盖层（准心 + 射界 + 目标框）。
 * <p>
 * 复制自 {@code VehicleScopeOverlay}，仅修改位置计算使用 {@link UIPresetManager}。
 * <strong>不渲染骨骼俯视图</strong>（由 {@code show_skeleton} 控制）。
 * </p>
 *
 * <h3>与原版的差异（标记为 {@code // [RVP]}）</h3>
 * <ul>
 *   <li>准心偏移 → 读 {@code preset.scope_crosshair}</li>
 *   <li>射界偏移 → 读 {@code preset.scope_envelope}</li>
 *   <li>删除 {@code renderVehicleHeading()} 调用</li>
 * </ul>
 */
public class RVP_ScopeOverlay implements IGuiOverlay {

    public static double fov;
    public static int color = Color.GREEN;

    /** BVR 外置扫描框调试开关（默认关闭；排查外置雷达框不渲染时置 true）。 */
    private static final boolean RVP_BVR_DEBUG = false;

    @Override
    public void render(ForgeGui gui, GuiGraphics guiGraphics, float partialTick, int screenWidth, int screenHeight) {
        // 调用 HITL 状态门，必须先于非观瞄分支，避免母车航迹/硬锁框投到弹上画面。
        if (org.ywzj.rvp.client.state.RVP_ClientHitlState.isActive()
                || org.ywzj.rvp.client.state.RVP_ClientOpticalState.isOpticalSelected()) return;
        if (!LocalVehiclePlayer.instance.onVehicle()) {
            return;
        }
        if (LocalVehiclePlayer.instance.viewType != LocalVehiclePlayer.ViewType.SCOPE) {
            // [RVP] 非观瞄视角：RF 武器+无光学瞄（或存在外置雷达条目）时由本 overlay
            // 统一绘制锁定目标框，并接管本体 VehicleAimAtOverlay 的重复绘制
            //（见 VehicleAimAtOverlaySeekerColorMixin 的 hudLockTakeoverActive 重定向）。
            if (hudLockTakeoverActive()) {
                renderAimLockTarget(guiGraphics, partialTick);
            } else {
                WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
                // 本体 HUD 仅在武器站静态传感器为 RF 时绘制雷达硬锁框；PL-10 等非 RF
                // 武器下仍可能由 HMD 建立真实雷达锁，因此这里只补画硬锁框，不接管扫描航迹。
                if (weaponUnit != null
                        && weaponUnit.getFireControlSensorType() != WeaponUnitData.FireControlSensorType.RF) {
                    // 调用本项目雷达角色解析，获取当前实际持锁的雷达而非只读主雷达。
                    RadarUnit lockedRadar = RVP_RemoteAirDefenseClient.displayRadar(weaponUnit);
                    renderLocalRadarHardLock(guiGraphics, partialTick, weaponUnit, lockedRadar);
                }
            }
            return;
        }
        AbstractVehicle vehicle = LocalVehiclePlayer.instance.vehicle;
        // [RVP] 仅在有 ui_preset 时渲染
        if (vehicle.getVehicleId() == null) return;
        String presetName = VehicleUIPresetCache.get(vehicle.getVehicleId());
        if (presetName == null || presetName.isEmpty()) return;
        // 准心（IR 寻的器模式跳过，HMD cueing 由雷达 overlay 提供）
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (RVP_LaserRangefinderClient.usesMode(weaponUnit) || weaponUnit == null
                || !(weaponUnit.isSeekerOn() && RVP_WeaponSensorHelper.effectiveSensorType(weaponUnit)
                == WeaponUnitData.FireControlSensorType.IR)) {
            renderCrosshair(guiGraphics, partialTick, vehicle);
        }
        // 射界
        try (RVP_PresetHudLayout layout = RVP_PresetHudLayout.begin(guiGraphics)) {
            // 射界的预设位置与图形共用自动档参考比例。
            renderWeaponEngagementEnvelope(guiGraphics, partialTick, layout.width(), layout.height(), vehicle);
        }
        // 目标
        renderAimLockTarget(guiGraphics, partialTick);
        // [RVP] 骨骼俯视图：不渲染，由 show_skeleton 控制
    }

    // [RVP] keep renderVehicleHeading for reference, but not called from render()
    // 如需骨骼渲染，取消 render() 中的注释并在 VehicleScopeOverlayHeadingMixin 中控制
    @SuppressWarnings("unused")
    public void renderVehicleHeading(GuiGraphics guiGraphics, float partialTick, int screenWidth, int screenHeight, AbstractVehicle vehicle) {
        PoseStack poseStack = guiGraphics.pose();
        poseStack.pushPose();
        {
            // [RVP] 骨骼位置读 preset.vehicle_bones
            String presetName = "default";
            if (vehicle.getVehicleId() != null) {
                String cached = VehicleUIPresetCache.get(vehicle.getVehicleId());
                if (cached != null && !cached.isEmpty()) presetName = cached;
            }
            UIPosition bonesPos = UIPresetManager.getVehicleBones(presetName);
            float bx = screenWidth / 2f + 116f;
            float by = screenHeight / 2f + 80f;
            if (bonesPos != null) {
                bx = bonesPos.computeX(screenWidth);
                by = bonesPos.computeY(screenHeight);
            }
            poseStack.translate(bx, by, 0f);
            float scale = (float) (5.0 / Math.max(4.0, vehicle.getStructureLength()));
            poseStack.scale(scale, scale, scale);
            float zRot = 180f;
            float zRotO = 180f;
            Player player = LocalVehiclePlayer.instance.getPlayer();
            PartUnit<?> playerPartUnit = vehicle.getOwnOperatorUnit(player);
            if (playerPartUnit instanceof RotatableUnit<?> rotatableUnit) {
                zRot -= rotatableUnit.worldRot().y - vehicle.getYRot();
                zRotO -= rotatableUnit.worldRot(rotatableUnit.xRotO, rotatableUnit.yRotO).y - vehicle.yRotO;
                if (Math.abs(zRot - zRotO) > 90) {
                    zRotO += zRotO < 0 ? 360f : -360f;
                }
            }
            poseStack.mulPose(Axis.ZP.rotationDegrees(Mth.lerp(partialTick, zRotO, zRot)));
            Vec3 pos = vehicle.position();
            Vector3f[] axes = vehicle.axes();
            Vector3f axisX = axes[0];
            Vector3f axisZ = axes[2];
            float vehicleYRotRad = (float) Math.toRadians(vehicle.getYRot());
            Vector3f rotCache = new Vector3f();
            for (VehicleCubeOBB vehicleCubeOBB : vehicle.getVehicleCubeOBBs()) {
                renderCubeOBB(vehicleCubeOBB, pos, axisX, axisZ, vehicleYRotRad, rotCache, poseStack, guiGraphics, Color.GREEN);
            }
            for (PartUnit<?> partUnit : vehicle.getPartUnits()) {
                int c = partUnit.getOwner() == player ? Color.BLUE : Color.GREEN;
                for (VehicleCubeOBB partCubeOBB : partUnit.getPartCubeOBBs()) {
                    renderCubeOBB(partCubeOBB, pos, axisX, axisZ, vehicleYRotRad, rotCache, poseStack, guiGraphics, c);
                }
                if (partUnit instanceof WeaponUnit weaponUnit) {
                    for (WeaponUnit subWeaponUnit : weaponUnit.getSubWeaponUnits()) {
                        for (VehicleCubeOBB partCubeOBB : subWeaponUnit.getPartCubeOBBs()) {
                            renderCubeOBB(partCubeOBB, pos, axisX, axisZ, vehicleYRotRad, rotCache, poseStack, guiGraphics, c);
                        }
                    }
                }
            }
        }
        poseStack.popPose();
    }

    private void renderCubeOBB(VehicleCubeOBB cubeOBB, Vec3 pos, Vector3f axisX, Vector3f axisZ, float vehicleYRotRad, Vector3f rotCache, PoseStack poseStack, GuiGraphics guiGraphics, int color) {
        Vec3 center = new Vec3(cubeOBB.obb().center());
        double dx = center.x - pos.x;
        double dy = center.y - pos.y;
        double dz = center.z - pos.z;
        float offsetX = (float) ((dx * axisX.x() + dy * axisX.y() + dz * axisX.z()) * 10.0);
        float offsetZ = (float) ((dx * axisZ.x() + dy * axisZ.y() + dz * axisZ.z()) * 10.0);
        poseStack.pushPose();
        poseStack.translate(offsetX, offsetZ, 0f);
        cubeOBB.obb().rotation().getEulerAnglesYXZ(rotCache);
        poseStack.mulPose(Axis.ZP.rotation(-vehicleYRotRad - rotCache.y));
        int hw = (int) (cubeOBB.width * 5.0);
        int hd = (int) (cubeOBB.depth * 5.0);
        drawRectByCorner(guiGraphics, -hw, hw, -hd, hd, color, 1);
        poseStack.popPose();
    }

    public void renderCrosshair(GuiGraphics guiGraphics, float partialTick, AbstractVehicle vehicle) {
        if (vehicle.getOwnOperatorUnit(LocalVehiclePlayer.instance.getPlayer()) instanceof WeaponUnit weaponUnit) {
            RVP_LaserRangefinderClient.Readout laser = RVP_LaserRangefinderClient.usesMode(weaponUnit)
                    ? RVP_LaserRangefinderClient.readout(weaponUnit) : null;
            RVP_ScopeReticle reticle = configuredReticle(weaponUnit);
            float reticleScale = configuredScopeScale(guiGraphics, reticle, vehicle);
            int rangeY = Mth.ceil(rangeReadoutY(40, reticleScale, reticle));
            int readoutColor = RVP_ScopeReticle.readoutColor(reticle, color);
            // 调用统一准星投影：先在世界坐标补出本帧落点，再由本帧相机投影，避免透视深度变化抖动。
            Vec3 screenPosition = crosshairScreenPosition(weaponUnit, partialTick);
            PoseStack poseStack = guiGraphics.pose();
            poseStack.pushPose();
            {
                poseStack.translate(
                        screenPosition.x,
                        screenPosition.y,
                        0);
                if (weaponUnit.getOpticalSightType() == WeaponUnitData.OpticalSightType.CRT) {
                    if (reticle != null) {
                        drawCrtReticle(guiGraphics, reticle, reticleScale, false);
                    } else {
                        poseStack.pushPose();
                        {
                            poseStack.translate(-0.5, -0.5, 0);
                            drawSquare(guiGraphics, 0, 0, 5, color);
                        }
                        poseStack.popPose();
                        poseStack.pushPose();
                        {
                            poseStack.translate(-0.5, 0, 0);
                            guiGraphics.fill(0, -32, 1, -8, color);
                            guiGraphics.fill(0, 8, 1, 32, color);
                        }
                        poseStack.popPose();
                        poseStack.pushPose();
                        {
                            poseStack.translate(0, -0.5, 0);
                            guiGraphics.fill(-32, 0, -8, 1, color);
                            guiGraphics.fill(32, 0, 8, 1, color);
                        }
                        poseStack.popPose();
                    }
                    if (laser == null) {
                        guiGraphics.drawCenteredString(Minecraft.getInstance().font,
                                RVP_ClientFcsState.isDestroyed(weaponUnit) ? "-- m"
                                        : (LocalVehiclePlayer.instance.outOfRangeFinding ? ">" : "")
                                            + (int) LocalVehiclePlayer.instance.aimLocationDistance + " m",
                                0, rangeY, readoutColor);
                    }
                    guiGraphics.drawString(Minecraft.getInstance().font, "x" + String.format("%.1f", weaponUnit.getZoom()), 25, 16, readoutColor);
                    guiGraphics.drawString(Minecraft.getInstance().font,
                            weaponUnit.withStabilizer()
                                    && !org.ywzj.rvp.client.state.RVP_ClientFcsState.isDestroyed(weaponUnit)
                                    ? Component.translatable("ui.stabilizer_on").getString() : "",
                            25, 28, color);
                    // 焦点锁定
                    if (weaponUnit.withFocusLocker()) {
                        Vec3 focusLockPos = RVP_ClientFocusLock.focusTarget(weaponUnit);
                        if (focusLockPos != null) {
                            poseStack.pushPose();
                            {
                                poseStack.translate(0, -0.5, 0);
                                poseStack.rotateAround(Axis.ZP.rotationDegrees(45), 0, 0, 0);
                                RenderHelper.drawCrossHollow(guiGraphics, 0, 0, 40, 8, Color.GREEN);
                            }
                            poseStack.popPose();
                            guiGraphics.drawString(Minecraft.getInstance().font, Component.translatable("ui.focus_lock").getString(), 25, 40, color);
                        }
                    }
                } else {
                    poseStack.pushPose();
                    {
                        poseStack.translate(-0.5, -0.5, 0);
                        RenderHelper.drawRect(guiGraphics, 0, 0, 1, 1, color, 1f);
                    }
                    poseStack.popPose();
                }
                if (laser != null) {
                    var font = Minecraft.getInstance().font;
                    guiGraphics.drawCenteredString(font, laser.range(), 0, rangeY, readoutColor);
                    if (laser.elevation() != null) {
                        guiGraphics.drawCenteredString(font, laser.elevation(), 0, rangeY + 11, readoutColor);
                    }
                }
                // 装填进度
                weaponUnit.getCurrentWeapon().ifPresent(weapon -> VehicleAimAtOverlay.renderReloadProgress(guiGraphics, weapon, 7f, 1.2f, partialTick));
                weaponUnit.getCurrentSecondaryWeapon().ifPresent(weapon -> VehicleAimAtOverlay.renderReloadProgress(guiGraphics, weapon, 5.6f, 1f, partialTick));
                if (!weaponUnit.independentWeapons.isEmpty()) {
                    VehicleAimAtOverlay.renderReloadProgress(guiGraphics, weaponUnit.independentWeapons.get(0), 4.4f, 0.8f, partialTick);
                }
            }
            poseStack.popPose();
        }
    }

    /** 求本帧实际弹着点的屏幕位置，不把焦点请求点冒充炮口实际落点。 */
    private static Vec3 crosshairScreenPosition(WeaponUnit weaponUnit, float partialTick) {
        // FCS 失效：观瞄准星固定在屏幕中心（第三人称小圈才回炮管指向，2026-11-14 用户澄清）。
        if (org.ywzj.rvp.client.state.RVP_ClientFcsState.isDestroyed(weaponUnit)) {
            var window = Minecraft.getInstance().getWindow();
            return new Vec3(window.getGuiScaledWidth() / 2.0, window.getGuiScaledHeight() / 2.0, 1.0);
        }
        // 无落点十字或启用激光装表时固定观瞄准星。
        if (weaponUnit.crosshairStyle == WeaponUnitData.CrosshairStyle.NONE
                || RVP_LaserRangefinderClient.usesMode(weaponUnit)) {
            var window = Minecraft.getInstance().getWindow();
            return new Vec3(window.getGuiScaledWidth() / 2.0, window.getGuiScaledHeight() / 2.0, 1.0);
        }
        Vec3 worldPosition = weaponUnit.weaponHitPosO.lerp(weaponUnit.weaponHitPos,
                Mth.clamp(partialTick, 0.0F, 1.0F));
        // 调用本体当前相机矩阵投影，与本帧独立观瞄和载具位置插值使用同一时间。
        return VectorUtil.worldToScreen(worldPosition);
    }

    /** 无 UI 预设时沿用本体准星样式，补装表读数和焦点锁定投影。 */
    public static void renderVanillaCrosshair(VehicleScopeOverlay overlay, GuiGraphics graphics,
                                              float partialTick, AbstractVehicle vehicle) {
        // 调用本体当前武器站解析，修正只作用于本地观瞄焦点。
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        RVP_ScopeReticle reticle = configuredReticle(weaponUnit);
        if (reticle != null) {
            renderConfiguredScope(graphics, partialTick, weaponUnit, reticle);
            return;
        }
        if (RVP_LaserRangefinderClient.usesMode(weaponUnit)) {
            var laser = RVP_LaserRangefinderClient.readout(weaponUnit);
            Vec3 center = crosshairScreenPosition(weaponUnit, partialTick);
            if (weaponUnit.getOpticalSightType() == WeaponUnitData.OpticalSightType.CRT) {
                renderBaseCrtCrosshair(graphics, center, weaponUnit, laser.range(), laser.elevation(), null);
            } else {
                overlay.renderCrosshair(graphics, partialTick, vehicle);
                PoseStack pose = graphics.pose();
                pose.pushPose();
                try {
                    pose.translate(center.x, center.y, 0);
                    drawBaseRangeReadout(graphics, laser.range(), laser.elevation(), null, 1f);
                } finally {
                    pose.popPose();
                }
            }
            return;
        }
        if (weaponUnit != null && RVP_ClientFcsState.isDestroyed(weaponUnit)) {
            // FCS 失效：保持本体准星外观不变（用户实测损坏前后样式不能变），只把距离读数换成 -- m。
            if (weaponUnit.getOpticalSightType() == WeaponUnitData.OpticalSightType.CRT) {
                // 目的：观瞄准星钉屏幕中心（第三人称小圈才回炮管指向），样式保持本体不变。
                var window = Minecraft.getInstance().getWindow();
                renderBaseCrtCrosshair(graphics,
                        new Vec3(window.getGuiScaledWidth() / 2.0, window.getGuiScaledHeight() / 2.0, 1.0),
                        weaponUnit, "-- m", null, null);
            } else {
                overlay.renderCrosshair(graphics, partialTick, vehicle);
            }
            return;
        }
        if (weaponUnit == null || RVP_ClientFocusLock.focusTarget(weaponUnit) == null
                || weaponUnit.getOpticalSightType() != WeaponUnitData.OpticalSightType.CRT) {
            // 调用本体原绘制；光学瞄具遮罩始终留在屏幕中心，不受 CRT 落点修正影响。
            overlay.renderCrosshair(graphics, partialTick, vehicle);
            return;
        }
        // 调用新投影与本体旧投影计算差值，不临时改写武器站状态或复制本体准星样式。
        Vec3 corrected = crosshairScreenPosition(weaponUnit, partialTick);
        Vec3 oldPrevious = VectorUtil.worldToScreen(weaponUnit.weaponHitPosO);
        Vec3 oldCurrent = VectorUtil.worldToScreen(weaponUnit.weaponHitPos);
        Vec3 oldPosition = oldPrevious.lerp(oldCurrent, Mth.clamp(partialTick, 0.0F, 1.0F));
        PoseStack poseStack = graphics.pose();
        poseStack.pushPose();
        try {
            // 调用有限性检查，避免落点穿过相机平面时把非法偏移传入 GUI 矩阵。
            if (RVP_FocusLockAim.isFinite(corrected) && RVP_FocusLockAim.isFinite(oldPosition)) {
                poseStack.translate(corrected.x - oldPosition.x, corrected.y - oldPosition.y, 0.0D);
            }
            // 调用本体 CRT 绘制，完整保留原准星、焦点提示与距离文字。
            overlay.renderCrosshair(graphics, partialTick, vehicle);
        } finally {
            poseStack.popPose();
        }
    }

    @Nullable
    private static RVP_ScopeReticle configuredReticle(@Nullable WeaponUnit weaponUnit) {
        if (weaponUnit == null || weaponUnit.getOpticalSightType() != WeaponUnitData.OpticalSightType.CRT
                || !(weaponUnit.getData() instanceof WeaponUnitDataExt ext)) {
            return null;
        }
        return RVP_ScopeReticle.find(ext.ywzj_rvp$getScopeReticle());
    }

    /** 按视口短边缩放。俄式准星的横线宽度与速度读数的间距对齐。 */
    private static float configuredScopeScale(GuiGraphics graphics, @Nullable RVP_ScopeReticle reticle,
                                              AbstractVehicle vehicle) {
        float viewportScale = Math.min(graphics.guiWidth(), graphics.guiHeight()) / VehicleHudLayout.HEIGHT;
        if (reticle == RVP_ScopeReticle.RUSSIA) {
            float hudScale = graphics.guiHeight() / VehicleHudLayout.HEIGHT;
            float center = graphics.guiWidth() * .5f / hudScale;
            // 调用速度 HUD 的实际文字边界，倒车负号和多位数也能留出五个参考坐标单位。
            float room = center - RVP_CountermeasureHudOverlay.speedTextRight(center, vehicle) - 5f;
            return Math.max(1.5f * viewportScale, room * hudScale / reticle.halfWidth);
        }
        float size = reticle == null || reticle == RVP_ScopeReticle.CHINA ? 1.5f : 2.25f;
        return size * viewportScale;
    }

    private static void renderConfiguredScope(GuiGraphics graphics, float partialTick, WeaponUnit weaponUnit,
                                              RVP_ScopeReticle reticle) {
        // 调用现有落点投影和测距读数。装表时准星居中，自动弹道模式继续跟随预测落点。
        Vec3 position = crosshairScreenPosition(weaponUnit, partialTick);
        if (!RVP_FocusLockAim.isFinite(position) || position.z < 0) {
            return;
        }
        if (RVP_LaserRangefinderClient.usesMode(weaponUnit)) {
            var laser = RVP_LaserRangefinderClient.readout(weaponUnit);
            renderBaseCrtCrosshair(graphics, position, weaponUnit, laser.range(), laser.elevation(), reticle);
            return;
        }
        var local = LocalVehiclePlayer.instance;
        String range = RVP_ClientFcsState.isDestroyed(weaponUnit) ? "-- m"
                : (local.outOfRangeFinding ? ">" : "") + (int) local.aimLocationDistance + " m";
        renderBaseCrtCrosshair(graphics, position, weaponUnit, range, null, reticle);
    }

    /** 与本体 {@code VehicleScopeOverlay.CRT_RETICLE_SEGMENTS} 一致的线段数据（FCS 失效时保持原样式）。 */
    private static final float[] BASE_CRT_RETICLE_SEGMENTS = {
            -90, 0, -50, 0, 50, 0, 90, 0,
            0, -90, 0, -50, 0, 50, 0, 90,
            -24, 0, -6, 0, 6, 0, 24, 0,
            0, -24, 0, -6, 0, 6, 0, 24,
            -6, -1.5f, -6, 1.5f, 6, -1.5f, 6, 1.5f,
            -1.5f, -6, 1.5f, -6, -1.5f, 6, 1.5f, 6
    };
    /** 与本体 {@code VehicleScopeOverlay.CRT_FOCUS_LOCK_SEGMENTS} 一致的焦点锁定线段。 */
    private static final float[] BASE_CRT_FOCUS_LOCK_SEGMENTS = {
            -27, -18, -16, -10, 16, -10, 27, -18,
            -27, 18, -16, 10, 16, 10, 27, 18
    };

    /** 共用 CRT 线段绘制和观瞄读数。 */
    private static void renderBaseCrtCrosshair(GuiGraphics graphics, Vec3 screenPosition, WeaponUnit weaponUnit,
                                               String range, @Nullable String elevation, @Nullable RVP_ScopeReticle reticle) {
        PoseStack poseStack = graphics.pose();
        poseStack.pushPose();
        try {
            poseStack.translate(screenPosition.x, screenPosition.y, 0);
            boolean focusLocked = weaponUnit.withFocusLocker() && weaponUnit.getFocusLockPos() != null;
            float sightScale = graphics.guiHeight() / VehicleHudLayout.HEIGHT;
            float reticleScale = reticle == null ? sightScale : configuredScopeScale(graphics, reticle, weaponUnit.getVehicle());
            drawCrtReticle(graphics, reticle, reticleScale, focusLocked);
            drawBaseRangeReadout(graphics, range, elevation, reticle, reticleScale);
            drawBaseSightText(graphics, "x" + String.format("%.1f", weaponUnit.getZoom()),
                    44 * sightScale, 14 * sightScale, false, reticle);
            if (reticle != null && elevation == null && weaponUnit.withStabilizer() && !weaponUnit.isDestroyed()
                    && (!weaponUnit.needPower || weaponUnit.getVehicle().hasPower())
                    && !RVP_ClientFcsState.isDestroyed(weaponUnit)) {
                drawBaseSightText(graphics, Component.translatable("ui.stabilizer_on").getString(),
                        44 * sightScale, 28 * sightScale, false, reticle);
            }
            if (focusLocked) {
                drawBaseSightText(graphics, Component.translatable("ui.focus_lock").getString(),
                        44 * sightScale, 42 * sightScale, false, reticle);
            }
        } finally {
            poseStack.popPose();
        }
    }

    private static void drawCrtReticle(GuiGraphics graphics, @Nullable RVP_ScopeReticle reticle,
                                       float scale, boolean focusLocked) {
        float guiScale = (float) Minecraft.getInstance().getWindow().getGuiScale();
        float pixelsPerUnit = scale * guiScale;
        float originalHalfWidth = Math.max(0.5f, 0.75f / pixelsPerUnit);
        PoseStack poseStack = graphics.pose();
        poseStack.pushPose();
        try {
            poseStack.scale(scale, scale, 1);
            if (reticle == null) {
                drawBaseCrtSegments(graphics, BASE_CRT_RETICLE_SEGMENTS, originalHalfWidth);
            } else if (reticle == RVP_ScopeReticle.USA_1957) {
                drawEngravedSegments(graphics, reticle.segments);
            } else {
                float halfWidth = switch (reticle) {
                    case CHINA -> originalHalfWidth;
                    // 俄式准星延长横线时，线宽仍按 HUD 的参考高度计算。
                    case RUSSIA -> Math.max(.7f, .55f * graphics.guiHeight() * guiScale / VehicleHudLayout.HEIGHT)
                            / pixelsPerUnit;
                    default -> Math.max(0.31f, 0.6f / pixelsPerUnit);
                };
                drawBaseCrtSegments(graphics, reticle.segments, halfWidth);
                drawBaseCrtSegments(graphics, reticle.fineSegments, Math.max(0.2f, 0.53f / pixelsPerUnit));
            }
            if (focusLocked) {
                drawBaseCrtSegments(graphics, BASE_CRT_FOCUS_LOCK_SEGMENTS, originalHalfWidth);
            }
            graphics.flush();
            if (reticle != null) {
                for (var circle : reticle.circles) {
                    // 给小圆留足物理像素。圆形着色器用归一化半宽控制内外边缘。
                    float radius = Math.max(circle.radius(), (circle.filled() ? .75f : 1.85f) / pixelsPerUnit);
                    float thickness = circle.filled() ? 0 : Math.min(.27f, Math.max(.2f, .55f / pixelsPerUnit) / radius);
                    // 复用本体意图圈的片元着色器，在同一屏幕坐标下绘制完整的圆。
                    GuiHelper.drawCircle(poseStack, circle.x(), circle.y(), radius, color, thickness, 0, 0);
                }
            }
        } finally {
            poseStack.popPose();
        }
    }

    /** 下方标线较长的准星需要把读数留在竖线之外。 */
    private static float rangeReadoutY(float defaultY, float reticleScale, @Nullable RVP_ScopeReticle reticle) {
        return reticle == null ? defaultY : Math.max(defaultY, (reticle.centerBottom + 4) * reticleScale);
    }

    private static void drawBaseRangeReadout(GuiGraphics graphics, String range, @Nullable String elevation,
                                            @Nullable RVP_ScopeReticle reticle, float reticleScale) {
        float sightScale = graphics.guiHeight() / VehicleHudLayout.HEIGHT;
        float rangeY = rangeReadoutY(33 * sightScale, reticleScale, reticle);
        drawBaseSightText(graphics, range, 0, rangeY, true, reticle);
        if (elevation != null) {
            drawBaseSightText(graphics, elevation, 0, rangeY + 10 * sightScale, true, reticle);
        }
    }

    /** 图 26 全是水平或竖直刻线。按物理像素对齐边缘，避免细线旋转填充时一侧缺像素。 */
    private static void drawEngravedSegments(GuiGraphics graphics, float[] lines) {
        var matrix = graphics.pose().last().pose();
        var window = Minecraft.getInstance().getWindow();
        float gx = window.getWidth() / (float) graphics.guiWidth();
        float gy = window.getHeight() / (float) graphics.guiHeight();
        float sx = matrix.m00() * gx, sy = matrix.m11() * gy;
        if (sx <= 0 || sy <= 0) return;
        float ox = matrix.m30() * gx, oy = matrix.m31() * gy;
        int width = RVP_ScopeReticle.engravedWidth(window.getHeight());
        for (int i = 0; i < lines.length; i += 4) {
            boolean vertical = lines[i] == lines[i + 2];
            int x = Math.round(ox + lines[i] * sx - (vertical ? width * .5f : 0));
            int y = Math.round(oy + lines[i + 1] * sy - (vertical ? 0 : width * .5f));
            int endX = vertical ? x + width : Math.round(ox + lines[i + 2] * sx);
            int endY = vertical ? Math.round(oy + lines[i + 3] * sy) : y + width;
            RenderHelper.fill(graphics, RenderType.guiOverlay(), (x - ox) / sx, (y - oy) / sy,
                    (endX - ox) / sx, (endY - oy) / sy, 0, RVP_ScopeReticle.ENGRAVED_INK);
        }
    }

    /** 与本体 {@code renderCrtSegments} 相同的逐段填充，保持线宽与端点一致。 */
    private static void drawBaseCrtSegments(GuiGraphics graphics, float[] segments, float halfWidth) {
        PoseStack poseStack = graphics.pose();
        for (int i = 0; i < segments.length; i += 4) {
            float x = segments[i];
            float y = segments[i + 1];
            float dx = segments[i + 2] - x;
            float dy = segments[i + 3] - y;
            float length = (float) Math.hypot(dx, dy);
            poseStack.pushPose();
            try {
                poseStack.translate(x, y, 0);
                poseStack.mulPose(Axis.ZP.rotation((float) Math.atan2(dy, dx)));
                // 调用本体填充工具，线段颜色/图层与本体现有 CRT 准星相同。
                RenderHelper.fill(graphics, RenderType.guiOverlay(), 0, -halfWidth,
                        length, halfWidth, 0, color);
            } finally {
                poseStack.popPose();
            }
        }
    }

    /** 与本体 {@code renderSightText} 相同的缩放/对齐，避免损坏前后文字位置跳变。 */
    private static void drawBaseSightText(GuiGraphics graphics, String text, float x, float y, boolean centered,
                                          @Nullable RVP_ScopeReticle reticle) {
        if (text == null || text.isEmpty()) {
            return;
        }
        PoseStack poseStack = graphics.pose();
        poseStack.pushPose();
        try {
            poseStack.translate(x, y, 0);
            float scale = graphics.guiHeight() / VehicleHudLayout.HEIGHT * 0.9f;
            poseStack.scale(scale, scale, 1);
            // 用本体字体宽度对齐读数，刻线式炮镜去掉黑字的重复阴影。
            float offset = centered ? -VehicleHudText.width(text) / 2f : 0;
            VehicleHudText.drawString(graphics, text, offset, 0,
                    RVP_ScopeReticle.readoutColor(reticle, color), reticle != RVP_ScopeReticle.USA_1957);
        } finally {
            poseStack.popPose();
        }
    }

    /**
     * [RVP] 本体 0.6.3 把炮兵诸元从 {@code renderWeaponEngagementEnvelope} 拆成独立方法；
     * 无 UI 预设时本项目取消本体 overlay 后需自行补画，保持 0.6.2.1 的观瞄信息。
     */
    public static void renderArtilleryReadout(GuiGraphics guiGraphics, AbstractVehicle vehicle) {
        if (!(vehicle.getOwnOperatorUnit(LocalVehiclePlayer.instance.getPlayer()) instanceof WeaponUnit weaponUnit)) {
            return;
        }
        weaponUnit.getCurrentWeapon().ifPresent(weapon -> {
            var selectedWeapon = weapon instanceof VehicleMultiWeapons multiWeapons
                    ? multiWeapons.getSelectedWeapon() : weapon;
            if (!(selectedWeapon instanceof VehicleCannon cannon) || !cannon.getData().isArtillery()) {
                return;
            }
            WeaponUnit aimingWeaponUnit = weapon.getWeaponUnit();
            if (aimingWeaponUnit.isParentWeaponUnitAim()) {
                aimingWeaponUnit = aimingWeaponUnit.getRootParentWeaponUnit();
            }
            AimContext aimContext = aimingWeaponUnit.aimContext();
            float azimuth = Mth.wrapDegrees(aimContext.direction.y);
            double range = weaponUnit.weaponHitRange;
            try (VehicleHudLayout layout = VehicleHudLayout.begin(guiGraphics)) {
                float left = Math.max(18, layout.width() / 2 - 180);
                float top = VehicleHudLayout.HEIGHT / 2 - 108;
                Component azimuthLabel = Component.translatable("ui.artillery.azimuth");
                Component elevationLabel = Component.translatable("ui.artillery.elevation");
                Component rangeLabel = Component.translatable("ui.artillery.range");
                var font = Minecraft.getInstance().font;
                float valueX = left + Math.max(font.width(azimuthLabel),
                        Math.max(font.width(elevationLabel), font.width(rangeLabel))) + 10;
                renderArtilleryRow(guiGraphics, azimuthLabel,
                        String.format(Locale.ROOT, "%.1f°", azimuth), left, valueX, top);
                renderArtilleryRow(guiGraphics, elevationLabel,
                        String.format(Locale.ROOT, "%.1f°", -aimContext.direction.x),
                        left, valueX, top + 14);
                renderArtilleryRow(guiGraphics, rangeLabel,
                        Double.isFinite(range) ? String.format(Locale.ROOT, "%.0f m", range) : "-- m",
                        left, valueX, top + 28);
            }
        });
    }

    private static void renderArtilleryRow(GuiGraphics graphics, Component label, String value,
                                           float left, float valueX, float top) {
        VehicleHudText.drawString(graphics, label, left, top, 0xFFB8B8B8);
        VehicleHudText.drawString(graphics, value, valueX, top, 0xFFF2F2F2);
    }

    public void renderWeaponEngagementEnvelope(GuiGraphics guiGraphics, float partialTick, int screenWidth, int screenHeight, AbstractVehicle vehicle) {
        // [RVP] 射界位置读 preset.scope_envelope
        String presetName = "default";
        if (vehicle.getVehicleId() != null) {
            String cached = VehicleUIPresetCache.get(vehicle.getVehicleId());
            if (cached != null && !cached.isEmpty()) presetName = cached;
        }
        UIPreset preset = UIPresetManager.get(presetName);
        UIPosition envPos = preset != null ? preset.scopeEnvelope : null;
        int centerX = screenWidth / 2;
        int centerY = screenHeight / 2;
        if (envPos != null) {
            centerX = envPos.computeX(screenWidth);
            centerY = envPos.computeY(screenHeight);
        }
        PoseStack poseStack = guiGraphics.pose();
        poseStack.pushPose();
        {
            poseStack.translate(centerX, centerY, 0);
            if (vehicle.getOwnOperatorUnit(LocalVehiclePlayer.instance.getPlayer()) instanceof WeaponUnit weaponUnit) {
                weaponUnit.getCurrentWeapon().ifPresent(vehicleWeapon -> {
                    poseStack.scale(0.5f, 0.5f, 0.5f);
                    int baseX = 0;
                    int baseY = 140;
                    float yRotRange = weaponUnit.getYRotMax() - weaponUnit.getYRotMin();
                    if (yRotRange <= 0 || yRotRange >= 360 || weaponUnit.yRotSpeed == 0) {
                        return;
                    }
                    drawRectByCorner(guiGraphics,
                            (int) (baseX + weaponUnit.getYRotMin()),
                            (int) (baseX + weaponUnit.getYRotMax()),
                            (int) (baseY + weaponUnit.getXRotMin()),
                            (int) (baseY + weaponUnit.getXRotMax()),
                            color, 1f);
                    if (vehicleWeapon instanceof VehicleMissile vehicleMissile) {
                        VehicleMissileWeaponData vehicleMissileWeaponData = vehicleMissile.getData();
                        drawRectByCorner(guiGraphics,
                                (int) (baseX + vehicleMissileWeaponData.getYRotMin()),
                                (int) (baseX + vehicleMissileWeaponData.getYRotMax()),
                                (int) (baseY + Math.max(vehicleMissileWeaponData.getXRotMin(), weaponUnit.getXRotMin())),
                                (int) (baseY + Math.min(vehicleMissileWeaponData.getXRotMax(), weaponUnit.getXRotMax())),
                                color, 1f);
                    }
                    int x = (int) Mth.lerp(partialTick, weaponUnit.yRotO, weaponUnit.getYRot());
                    int y = (int) Mth.lerp(partialTick, weaponUnit.xRotO, weaponUnit.getXRot());
                    guiGraphics.fill(baseX + x, baseY + y - 8, baseX + x + 1, baseY + y - 2, color);
                    guiGraphics.fill(baseX + x, baseY + y + 3, baseX + x + 1, baseY + y + 9, color);
                    guiGraphics.fill(baseX + x - 8, baseY + y, baseX + x - 2, baseY + y + 1, color);
                    guiGraphics.fill(baseX + x + 3, baseY + y, baseX + x + 9, baseY + y + 1, color);
                });
            }
        }
        poseStack.popPose();
    }

    /**
     * [RVP] HUD 非观瞄视角的锁定框接管门控：存在本机雷达航迹/硬锁、RF 武器 + 无光学瞄
     *（或存在外置雷达条目）时，
     * 锁定目标框由本 overlay（rvp_scope 非观瞄分支）统一绘制，本体 VehicleAimAtOverlay
     * 的 renderAimLockTarget 跳过（见 VehicleAimAtOverlaySeekerColorMixin 的接管重定向），
     * 避免本体/RVP 两套渲染器对同一目标各画一套框（锚点偏差在近距呈"双框"）。
     */
    public static boolean hudLockTakeoverActive() {
        if (!LocalVehiclePlayer.instance.onVehicle()) {
            return false;
        }
        if (LocalVehiclePlayer.instance.viewType == LocalVehiclePlayer.ViewType.SCOPE) {
            return false;
        }
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (weaponUnit == null) {
            return false;
        }
        boolean rfAim = RVP_WeaponSensorHelper.effectiveSensorType(weaponUnit) == WeaponUnitData.FireControlSensorType.RF
                && weaponUnit.getOpticalSightType() == WeaponUnitData.OpticalSightType.NONE;
        // 调用本项目雷达角色解析，确保任何武器/光学配置下的真实雷达硬锁都由平滑渲染器接管。
        RadarUnit lockedRadar = RVP_RemoteAirDefenseClient.displayRadar(weaponUnit);
        boolean localRadarHardLock = RVP_RemoteAirDefenseClient.displayLock(lockedRadar) != null;
        // 调用本体合并航迹表：近距目标也需要逐帧插值，不能只接管远距广播目标。
        boolean hasRadarContacts = !weaponUnit.getRadarDetectedEntities().isEmpty();
        // 调用本项目外置航迹判断，保证中继目标也走统一平滑绘制。
        return localRadarHardLock || hasRadarContacts || rfAim || hasExternalRadarEntries();
    }

    /**
     * [RVP] 是否跳过本体 {@code VehicleAimAtOverlay.renderAimLockTarget} 的绘制。
     *
     * <p>2026-10-23（本体 27552d7）根因：0.6.1 的锁框绘制挂在 {@code VehicleScopeOverlay.render}
     * 里，与 scope 分支同处一个 overlay，天然互斥；0.6.2 把它搬进 {@code VehicleAimAtOverlay.render}
     * 的末尾且<b>不再判断视角</b>，于是观瞄视角下本体与 {@link #render} 的 scope 分支各画一套
     * 同一目标的框 —— 两套锚点（实体插值位置 vs 雷达探测记录位置）与距离来源不同，
     * 表现为"框重影 + 距离数字来回跳"。</p>
     *
     * <p>非观瞄视角沿用原 {@link #hudLockTakeoverActive()} 门控；观瞄视角下 RVP 的两条补画路径
     * （有 preset 走 {@link #render} 的 scope 分支、无 preset 走 {@code RVP_OverlayCancelHandler} 补画）
     * 都会画，故一律接管，HITL 则两套都隐藏，无载具时放行本体。</p>
     */
    public static boolean shouldSkipVanillaAimLockTarget() {
        // 调用 HITL 状态门，让既有重定向同时拦住本体目标框，避免放行第二套绘制。
        if (org.ywzj.rvp.client.state.RVP_ClientHitlState.isActive()
                || org.ywzj.rvp.client.state.RVP_ClientOpticalState.isOpticalSelected()) return true;
        if (hudLockTakeoverActive()) {
            return true;
        }
        if (LocalVehiclePlayer.instance.viewType != LocalVehiclePlayer.ViewType.SCOPE) {
            return false;
        }
        return scopeDrawsLockTarget();
    }

    /**
     * 观瞄视角下 RVP 是否已在画锁定框。
     *
     * <p><b>2026-10-23 实测修正</b>：原先这里按「preset 非空」判断，但日志
     * （`rvp:bukm3`、`preset=null`、`lockTarget/帧=1.00`、`skipFalse帧=1209`）证明判据错了 ——
     * 无 ui_preset 的载具由 {@code RVP_OverlayCancelHandler} 取消本体 {@code VehicleScopeOverlay}
     * 整层后自己补画 {@link #renderAimLockTarget}，所以 preset 为空时 RVP 照样在画；
     * 而 0.6.2 已把锁框搬进 {@code VehicleAimAtOverlay}，该 handler 取消不到那一层，
     * 于是本体每帧又多画一套 ⇒ 双框重影。</p>
     *
     * <p>结论：观瞄视角下 preset 有无都已被 RVP 接管（有 preset 走 {@link #render} 的 scope 分支，
     * 无 preset 走 CancelHandler 补画），因此这里一律接管；HITL 两套都隐藏，无载具时放行本体。</p>
     */
    private static boolean scopeDrawsLockTarget() {
        if (!LocalVehiclePlayer.instance.onVehicle()) {
            return false;
        }
        AbstractVehicle vehicle = LocalVehiclePlayer.instance.vehicle;
        if (vehicle == null || vehicle.getVehicleId() == null) {
            return false;
        }
        if (org.ywzj.rvp.client.state.RVP_ClientHitlState.isActive()) {
            return false;
        }
        return true;
    }

    public static void renderAimLockTarget(GuiGraphics guiGraphics, float partialTick) {
        // 调用 HITL 状态门，兼顾无 UI 预设时 CancelHandler 直接补画的入口。
        if (org.ywzj.rvp.client.state.RVP_ClientHitlState.isActive()
                || org.ywzj.rvp.client.state.RVP_ClientOpticalState.isOpticalSelected()) return;
        // 调试（BVR 扫描框排查，默认关闭）：无条件节流日志，定位外置扫描框不渲染
        if (RVP_BVR_DEBUG) {
            AbstractVehicle dbgVehicle = LocalVehiclePlayer.instance.vehicle;
            if (dbgVehicle != null && dbgVehicle.tickCount % 20 == 0) {
                WeaponUnit dbgWu = LocalVehiclePlayer.instance.getWeaponUnit();
                WeaponUnitData.FireControlSensorType dbgSt = dbgWu != null
                        ? RVP_WeaponSensorHelper.effectiveSensorType(dbgWu) : null;
                int extCount = dbgVehicle.level() != null
                        ? RVP_ExternalRadarLinkHelper.getClientEntries(dbgVehicle, dbgVehicle.level().dimension().location()).size() : -1;
                rvpBvrLog("renderAimLockTarget: viewType=" + LocalVehiclePlayer.instance.viewType
                        + " weaponUnit=" + (dbgWu == null ? "null" : dbgWu.getId())
                        + " sensorType=" + dbgSt
                        + " 外置条目=" + extCount
                        + " 车辆=" + dbgVehicle.getVehicleId());
            }
        }
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (weaponUnit == null) {
            return;
        }
        WeaponUnitData.FireControlSensorType sensorType = RVP_WeaponSensorHelper.effectiveSensorType(weaponUnit);
        // [RVP] 先解析两把锁：雷达锁（BVR 框分支）与武器站锁（导引头圈分支）。手动锁定时
        // 锁路由会双写同一目标——两分支若都画，锚点不同（bbox 中心 vs 探测记录位置）会在
        // 近距分离成"两个近乎重叠的框"。同目标时导引头圈并入 BVR 框同锚点组合绘制。
        RadarUnit mainRadarUnit = RVP_RemoteAirDefenseClient.displayRadar(weaponUnit);
        Entity radarLocked = RVP_RemoteAirDefenseClient.displayLock(mainRadarUnit);
        // 武器站锁定目标（雷达锁分支接管同目标时跳过，避免双框）
        Entity entity = weaponUnit.getLockedEntity();
        if (entity != null && entity != radarLocked && (sensorType != WeaponUnitData.FireControlSensorType.RF
                || !RVP_ClientRadarFriendlyFilter.hides(entity))) {
            // 调用本项目统一弹体位置解析，避免弹体锁定圈与 3D 弹体渲染位置脱节。
            Vec3 targetPosition = RVP_ClientProjectileRenderInterpolator.resolveRenderCenter(entity, partialTick);
            Vec3 screenPos = VectorUtil.worldToScreen(targetPosition);
            if (screenPos.z >= 0) {
                PoseStack poseStack = guiGraphics.pose();
                poseStack.pushPose();
                {
                    poseStack.translate(screenPos.x, screenPos.y, 0);
                    if (weaponUnit.isSeekerOn()) {
                        if (sensorType == WeaponUnitData.FireControlSensorType.IR) {
                            GuiHelper.drawCircle(guiGraphics.pose(), 0, 0, 15, Color.RED, 0.03f, 0, 0);
                        } else if (sensorType == WeaponUnitData.FireControlSensorType.RF) {
                            GuiHelper.drawCircle(guiGraphics.pose(), 0, 0, 5, Color.RED, 0.05f, 0, 0);
                            GuiHelper.drawCircle(guiGraphics.pose(), 0, 0, 4, Color.RED, 0.06f, 0, 0);
                        }
                    }
                    if (sensorType == WeaponUnitData.FireControlSensorType.EO) {
                        RenderHelper.drawSquare(guiGraphics, 0, 0, 15, Color.GREEN);
                    }
                }
                poseStack.popPose();
            }
        }
        AbstractVehicle vehicle = LocalVehiclePlayer.instance.vehicle;
        Minecraft mc = Minecraft.getInstance();
        Entity externalLockedEntity = null;
        S2CExternalRadarSnapshot.Entry externalLockedEntry = null;
        int externalLockedEntityId = Integer.MIN_VALUE;
        if (sensorType == WeaponUnitData.FireControlSensorType.RF && vehicle != null && mc.level != null) {
            externalLockedEntityId = RVP_ExternalRadarLinkHelper.getClientLockedEntityId(vehicle, mc.level.dimension().location());
            externalLockedEntity = RVP_ExternalRadarLinkHelper.getClientLockedEntity(vehicle, mc.level.dimension().location());
            if (externalLockedEntityId != Integer.MIN_VALUE) {
                externalLockedEntry = RVP_ExternalRadarLinkHelper.getClientEntry(vehicle, mc.level.dimension().location(), externalLockedEntityId);
            }
        }

        // 雷达锁定目标
        // 本机雷达锁定：能解析出探测对象才画框（否则可能只是外置锁定被镜像进本机雷达的 lockedEntity，
        // 目标并不在本机雷达探测表里——如 bukm3 这类"外置雷达车提供探测+发射车自带雷达"的载具）。
        // 外置锁定作为兜底分支：本机锁画不出时再画外置锁，避免 BVR 框缺失。
        // 雷达硬锁属于雷达通道状态，不取决于当前选择武器的传感器类型；调用独立绘制入口后，
        // IR 弹也能与自己的红色锁定圈同时显示雷达双绿色实心框。
        boolean drewLockBox = renderLocalRadarHardLock(
                guiGraphics, partialTick, weaponUnit, mainRadarUnit);
        if (!drewLockBox && sensorType == WeaponUnitData.FireControlSensorType.RF
                && externalLockedEntry != null
                && !RVP_ClientRadarFriendlyFilter.hides(externalLockedEntry)
                && vehicle != null) {
            // 外置雷达若已解析到本体广播克隆，则复用同一平滑锚点，保持硬锁双框连续。
            Vec3 targetPos = RVP_ClientProjectileRenderInterpolator.resolveExternalRadarEntryPosition(
                    externalLockedEntry, partialTick);
            Vec3 screenPos = VectorUtil.worldToScreen(targetPos);
            if (screenPos.z >= 0) {
                PoseStack poseStack = guiGraphics.pose();
                poseStack.pushPose();
                {
                    poseStack.translate(screenPos.x, screenPos.y, 0);
                    RenderHelper.drawSquare(guiGraphics, 0, 0, 15, Color.GREEN);
                    RenderHelper.drawSquare(guiGraphics, 0, 0, 10, Color.GREEN);
                    alliesInfoExternal(guiGraphics, externalLockedEntry);
                    // 调用本项目雷达信息绘制，距离读数与当前平滑框位置保持一致。
                    radarInfoExternal(guiGraphics, poseStack, externalLockedEntry, externalLockedEntity, vehicle, targetPos);
                }
                poseStack.popPose();
            }
        }

        // 雷达可锁定的目标
        if (mainRadarUnit != null) {
            for (RadarUnit.DetectedObject detectedObject : weaponUnit.getRadarDetectedEntities()) {
                if (RVP_ClientRadarFriendlyFilter.hides(detectedObject.entity)) continue;
                if (radarLocked != null && detectedObject.entity.getId() == radarLocked.getId()) {
                    continue;
                }
                // 调用本项目统一显示位置解析，让缺口单框与硬锁双框共用逐帧位置，禁止回退探测快照。
                Vec3 detectedPosition = RVP_ClientProjectileRenderInterpolator.resolveRenderCenter(
                        detectedObject.entity, partialTick);
                Vec3 screenPos = VectorUtil.worldToScreen(detectedPosition);
                if (screenPos.z < 0) {
                    continue;
                }
                PoseStack poseStack = guiGraphics.pose();
                poseStack.pushPose();
                {
                    poseStack.translate(screenPos.x, screenPos.y, 0);
                    if (detectedObject.entity instanceof AmmoEntity) {
                        RenderHelper.drawSquareCorners(guiGraphics, 0, 0, 10, 3, Color.GREEN);
                    } else {
                        RenderHelper.drawSquareCorners(guiGraphics, 0, 0, 15, 5, Color.GREEN);
                        alliesInfo(guiGraphics, detectedObject);
                        // 调用本项目雷达信息绘制，共用缺口框本帧位置，避免距离读数仍按扫描周期跳变。
                        radarInfo(guiGraphics, poseStack, detectedObject, detectedPosition);
                    }
                }
                poseStack.popPose();
            }
        }
        // 外置雷达接触：不依赖传感器类型为 RF，有外置条目即渲染（本机雷达 loop 无传感器门控，
        // 若这里也门控 RF，则"外置雷达扫到但本机雷达未对准"的载具不会画 BVR 框）
        renderExternalRadarContacts(guiGraphics, partialTick, weaponUnit, mainRadarUnit,
                externalLockedEntityId);
    }

    /**
     * 绘制本机雷达的硬锁目标双实心框。
     *
     * <p>硬锁状态直接来自实际持锁的 {@link RadarUnit}，不以当前武器的 IR/RF 类型为门控；
     * 普通扫描航迹仍由 {@link #renderAimLockTarget(GuiGraphics, float)} 的原有接管条件控制。</p>
     *
     * @return 已成功把雷达硬锁目标绘制到屏幕时返回 {@code true}
     */
    private static boolean renderLocalRadarHardLock(GuiGraphics guiGraphics, float partialTick,
                                                    WeaponUnit weaponUnit, @Nullable RadarUnit lockedRadar) {
        // 遥控与普通站共用现有硬锁框，未确认时只显示扫描航迹。
        Entity radarLocked = RVP_RemoteAirDefenseClient.displayLock(lockedRadar);
        if (radarLocked == null) return false;
        if (RVP_ClientRadarFriendlyFilter.hides(radarLocked)) return false;
        // 调用本项目探测记录解析，确保锁定框只使用本机雷达实际持有的航迹数据。
        RadarUnit.DetectedObject detectedObject = resolveDetectedObject(weaponUnit, lockedRadar, radarLocked);
        if (detectedObject == null) {
            return false;
        }
        Entity detectedEntity = detectedObject.entity;
        // 调用本项目统一实体位置解析：硬锁框必须跟随实体逐帧/跨包显示轨迹，不能退回雷达采样点。
        // 与 IR 锁定圈使用同一“插值后包围盒中心”锚点，保证两个通道锁定同一目标时视觉重合。
        Vec3 renderCenter = RVP_ClientProjectileRenderInterpolator.resolveRenderCenter(detectedEntity, partialTick);
        Vec3 screenPos = VectorUtil.worldToScreen(renderCenter);
        if (screenPos.z < 0) {
            return false;
        }
        PoseStack poseStack = guiGraphics.pose();
        poseStack.pushPose();
        {
            poseStack.translate(screenPos.x, screenPos.y, 0);
            RenderHelper.drawSquare(guiGraphics, 0, 0, 15, Color.GREEN);
            RenderHelper.drawSquare(guiGraphics, 0, 0, 10, Color.GREEN);
            alliesInfo(guiGraphics, detectedObject);
            // 调用本项目雷达信息绘制，让距离和方位计算跟随硬锁框的平滑位置。
            radarInfo(guiGraphics, poseStack, detectedObject, renderCenter);
            // RF 导引头继续沿用原有“红双圈并入雷达框”的显示；IR 红圈由
            // RVP_MissileOverlay 按 IR 通道独立绘制，二者可在同一目标上并存。
            if (weaponUnit.getLockedEntity() == radarLocked
                    && weaponUnit.isSeekerOn()
                    && RVP_WeaponSensorHelper.effectiveSensorType(weaponUnit)
                    == WeaponUnitData.FireControlSensorType.RF) {
                GuiHelper.drawCircle(guiGraphics.pose(), 0, 0, 5, Color.RED, 0.05f, 0, 0);
                GuiHelper.drawCircle(guiGraphics.pose(), 0, 0, 4, Color.RED, 0.06f, 0, 0);
            }
        }
        poseStack.popPose();
        return true;
    }

    /** 本机是否有外置雷达条目（有外置雷达中继且探测到目标）。 */
    private static boolean hasExternalRadarEntries() {
        AbstractVehicle vehicle = LocalVehiclePlayer.instance.vehicle;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (vehicle == null || mc.level == null) {
            return false;
        }
        return !RVP_ExternalRadarLinkHelper.getClientEntries(vehicle, mc.level.dimension().location()).isEmpty();
    }

    private static void renderExternalRadarContacts(GuiGraphics guiGraphics, float partialTick,
                                                    WeaponUnit weaponUnit,
                                                    @Nullable RadarUnit mainRadarUnit,
                                                    int externalLockedEntityId) {
        AbstractVehicle vehicle = LocalVehiclePlayer.instance.vehicle;
        Minecraft mc = Minecraft.getInstance();
        if (vehicle == null || mc.level == null) {
            return;
        }
        int dbgCount = 0, dbgInOwn = 0, dbgLockedSkip = 0, dbgBehind = 0, dbgDrawn = 0;
        java.util.Collection<S2CExternalRadarSnapshot.Entry> entries =
                RVP_ExternalRadarLinkHelper.getClientEntries(vehicle, mc.level.dimension().location());
        for (S2CExternalRadarSnapshot.Entry entry : entries) {
            if (RVP_ClientRadarFriendlyFilter.hides(entry)) continue;
            dbgCount++;
            if (mainRadarUnit != null && mainRadarUnit.getDetectedEntities().containsKey(entry.entityId())) {
                dbgInOwn++;
                continue;
            }
            if (entry.entityId() == externalLockedEntityId) {
                dbgLockedSkip++;
                continue;
            }
            Entity resolvedEntity = RVP_ExternalRadarLinkHelper.resolveClientEntity(entry.entityId());
            // 调用本项目统一外置雷达位置解析，让弹体框与远距实体渲染共享同一显示轨迹。
            Vec3 targetPos = RVP_ClientProjectileRenderInterpolator.resolveExternalRadarEntryPosition(
                    entry, partialTick);
            Vec3 screenPos = VectorUtil.worldToScreen(targetPos);
            if (screenPos.z < 0) {
                dbgBehind++;
                continue;
            }
            dbgDrawn++;
            PoseStack poseStack = guiGraphics.pose();
            poseStack.pushPose();
            {
                poseStack.translate(screenPos.x, screenPos.y, 0);
                if (entry.ammo()) {
                    RenderHelper.drawSquareCorners(guiGraphics, 0, 0, 10, 3, Color.GREEN);
                } else {
                    RenderHelper.drawSquareCorners(guiGraphics, 0, 0, 15, 5, Color.GREEN);
                    alliesInfoExternal(guiGraphics, entry);
                    // 调用本项目雷达信息绘制，共用外置扫描框的平滑位置。
                    radarInfoExternal(guiGraphics, poseStack, entry, resolvedEntity, vehicle, targetPos);
                }
            }
            poseStack.popPose();
        }
        // 调试（BVR 扫描框排查，默认关闭）：节流到每 20 tick 一次
        if (RVP_BVR_DEBUG && vehicle.tickCount % 20 == 0 && dbgCount > 0) {
            rvpBvrLog("ext扫描: 总数=" + dbgCount + " 已画=" + dbgDrawn
                    + " 在本机雷达表=" + dbgInOwn + " 跳过锁定=" + dbgLockedSkip + " 屏后=" + dbgBehind
                    + " | mainRadar=" + (mainRadarUnit == null ? "null" : mainRadarUnit.getId())
                    + " 本机表size=" + (mainRadarUnit == null ? "-" : mainRadarUnit.getDetectedEntities().size())
                    + " merged=" + weaponUnit.getRadarDetectedEntities().size());
        }
    }

    /** BVR 调试日志：写 gameDir/logs/rvp_radar_debug.log（客户端）。 */
    private static void rvpBvrLog(String line) {
        try {
            java.nio.file.Path dir = net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get().resolve("logs");
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Path f = dir.resolve("rvp_radar_debug.log");
            if (java.nio.file.Files.exists(f) && java.nio.file.Files.size(f) > 512 * 1024L) {
                java.nio.file.Files.delete(f);
            }
            String full = "[" + java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss.SSS"))
                    + "][RVP-BVR] " + line + "\n";
            java.nio.file.Files.write(f, full.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) {
            // 调试日志写失败不影响游戏
        }
    }

    /** 绘制本机航迹附属信息，位置与本帧目标框共享同一个平滑结果。 */
    private static void radarInfo(GuiGraphics guiGraphics, PoseStack poseStack,
                                  RadarUnit.DetectedObject detectedObject, Vec3 renderPosition) {
        AbstractVehicle vehicle = LocalVehiclePlayer.instance.vehicle;
        if (vehicle == null) {
            return;
        }
        String nctrLabel = resolveRadarNctrLabel(detectedObject.entity);
        Vec3 velocity = detectedObject.entity.getDeltaMovement();
        poseStack.pushPose();
        {
            poseStack.translate(0, 12, 0);
            RenderHelper.drawSquare(guiGraphics, 0, 0, 4, Color.GREEN);
            if (velocity.length() != 0) {
                poseStack.translate(0.5, 0, 0);
                Vec3 direction = velocity.normalize().scale(-8);
                direction = vehicle.relativeRotDirection(direction, true);
                RenderHelper.drawLine(poseStack, direction, 1f, color, -1, -1);
            }
        }
        poseStack.popPose();
        if (!nctrLabel.isBlank() && !(detectedObject.entity instanceof AmmoEntity)) {
            poseStack.pushPose();
            {
                poseStack.translate(0, 22, 0);
                poseStack.scale(0.8f, 0.8f, 0.8f);
                guiGraphics.drawCenteredString(Minecraft.getInstance().font, nctrLabel, 0, 0, Color.GREEN);
            }
            poseStack.popPose();
        }
        poseStack.pushPose();
        {
            if (detectedObject.entity instanceof AmmoEntity) {
                poseStack.translate(8, 12, 0);
            } else {
                poseStack.translate(12, -12, 0);
            }
            poseStack.scale(0.8f, 0.8f, 0.8f);
            double distance = renderPosition.distanceTo(vehicle.position());
            guiGraphics.drawString(Minecraft.getInstance().font, String.format("%.2f m", distance), 0, 0, Color.GREEN, false);
            poseStack.translate(0, 12, 0);
            Vec3 approach = velocity.subtract(vehicle.getDeltaMovement());
            Vec3 relative = renderPosition.subtract(vehicle.position());
            int sig = approach.dot(relative) > 0 ? -1 : 1;
            double approachRate = sig * approach.length() * 20;
            guiGraphics.drawString(Minecraft.getInstance().font, String.format("%.2f m/s", approachRate), 0, 0, Color.GREEN, false);
        }
        poseStack.popPose();
    }

    /** 绘制外置航迹附属信息，不再另取离散的实体/快照位置。 */
    private static void radarInfoExternal(GuiGraphics guiGraphics, PoseStack poseStack,
                                          S2CExternalRadarSnapshot.Entry entry,
                                          @Nullable Entity resolvedEntity,
                                          AbstractVehicle vehicle, Vec3 detectedPos) {
        String nctrLabel = entry.nctrLabel();
        Vec3 velocity = resolvedEntity != null ? resolvedEntity.getDeltaMovement() : RVP_ExternalRadarLinkHelper.velocity(entry);
        poseStack.pushPose();
        {
            poseStack.translate(0, 12, 0);
            RenderHelper.drawSquare(guiGraphics, 0, 0, 4, Color.GREEN);
            if (velocity.lengthSqr() > 1.0E-6) {
                poseStack.translate(0.5, 0, 0);
                Vec3 direction = velocity.normalize().scale(-8);
                direction = vehicle.relativeRotDirection(direction, true);
                RenderHelper.drawLine(poseStack, direction, 1f, color, -1, -1);
            }
        }
        poseStack.popPose();
        if (!nctrLabel.isBlank()) {
            poseStack.pushPose();
            {
                poseStack.translate(0, 22, 0);
                poseStack.scale(0.8f, 0.8f, 0.8f);
                guiGraphics.drawCenteredString(Minecraft.getInstance().font, StringUtils.abbreviate(nctrLabel, 14), 0, 0, Color.GREEN);
            }
            poseStack.popPose();
        }
        poseStack.pushPose();
        {
            poseStack.translate(12, -12, 0);
            poseStack.scale(0.8f, 0.8f, 0.8f);
            double distance = detectedPos.distanceTo(vehicle.position());
            guiGraphics.drawString(Minecraft.getInstance().font, String.format("%.2f m", distance), 0, 0, Color.GREEN, false);
            poseStack.translate(0, 12, 0);
            Vec3 approach = velocity.subtract(vehicle.getDeltaMovement());
            Vec3 relative = detectedPos.subtract(vehicle.position());
            int sig = approach.dot(relative) > 0 ? -1 : 1;
            double approachRate = sig * approach.length() * 20;
            guiGraphics.drawString(Minecraft.getInstance().font, String.format("%.2f m/s", approachRate), 0, 0, Color.GREEN, false);
        }
        poseStack.popPose();
    }

    private static void alliesInfo(GuiGraphics guiGraphics, RadarUnit.DetectedObject detectedObject) {
        if (RVP_ClientRadarFriendlyFilter.isFriendly(detectedObject.entity)) {
            // 局内沿用友军默认色，不让记分板颜色覆盖权威关系。
            Team team = RVP_ClientIff.managed() ? null : detectedObject.entity.getTeam();
            Integer teamColor = team == null ? null : team.getColor().getColor();
            guiGraphics.hLine(-6, 6, -11, teamColor == null ? Color.GREEN : 0xFF000000 | teamColor);
        }
    }

    private static void alliesInfoExternal(GuiGraphics guiGraphics, S2CExternalRadarSnapshot.Entry entry) {
        if (RVP_ClientRadarFriendlyFilter.isFriendly(entry)) {
            guiGraphics.hLine(-6, 6, -11, Color.GREEN);
        }
    }

    private static String resolveRadarNctrLabel(Entity entity) {
        WeaponUnit weaponUnit = LocalVehiclePlayer.instance.getWeaponUnit();
        if (weaponUnit == null) {
            return "";
        }
        RadarUnit radarUnit = resolveNctrRadar(weaponUnit, entity);
        if (radarUnit == null) {
            return "";
        }
        RadarUnitData data = radarUnit.getData();
        if (!(data instanceof RadarUnitDataExt ext)) {
            return "";
        }
        String mode = ext.ywzj_rvp$getNctrMode();
        if ("NONE".equalsIgnoreCase(mode)) {
            return "";
        }
        String label = "EARLY".equalsIgnoreCase(mode) ? resolveEarlyNctrLabel(entity) : resolveModernNctrLabel(entity);
        if (label == null || label.isBlank()) {
            return "";
        }
        return StringUtils.abbreviate(label, 14);
    }

    private static RadarUnit.DetectedObject resolveDetectedObject(WeaponUnit weaponUnit, RadarUnit preferredRadar, Entity entity) {
        if (weaponUnit == null || entity == null) {
            return null;
        }
        if (preferredRadar != null) {
            RadarUnit.DetectedObject direct = preferredRadar.getDetectedEntities().get(entity.getId());
            if (direct != null) {
                return direct;
            }
        }
        for (RadarUnit.DetectedObject detectedObject : weaponUnit.getRadarDetectedEntities()) {
            if (detectedObject != null && detectedObject.entity != null && detectedObject.entity.getId() == entity.getId()) {
                return detectedObject;
            }
        }
        return null;
    }

    private static RadarUnit resolveNctrRadar(WeaponUnit weaponUnit, Entity entity) {
        if (weaponUnit == null || entity == null) {
            return null;
        }
        RadarUnit lockedRadar = RVP_RadarRoleHelper.getLockedRadar(weaponUnit);
        if (isRadarNctrCapable(lockedRadar) && lockedRadar.getDetectedEntities().containsKey(entity.getId())) {
            return lockedRadar;
        }
        for (RadarUnit radarUnit : weaponUnit.getRadarUnits()) {
            if (radarUnit == lockedRadar || !isRadarNctrCapable(radarUnit)) {
                continue;
            }
            if (radarUnit.getDetectedEntities().containsKey(entity.getId())) {
                return radarUnit;
            }
        }
        return isRadarNctrCapable(lockedRadar) ? lockedRadar : null;
    }

    private static boolean isRadarNctrCapable(RadarUnit radarUnit) {
        if (radarUnit == null) {
            return false;
        }
        RadarUnitData data = radarUnit.getData();
        if (!(data instanceof RadarUnitDataExt ext)) {
            return false;
        }
        return !"NONE".equalsIgnoreCase(ext.ywzj_rvp$getNctrMode());
    }

    private static String resolveEarlyNctrLabel(Entity entity) {
        String special = RVP_RadarContactHelper.resolveShortNctr(entity);
        if (special != null && !special.isBlank()) {
            return special;
        }
        if (entity instanceof FixedWingVehicle) {
            return "JET";
        }
        if (entity instanceof RotaryWingVehicle) {
            return "HELI";
        }
        // 船载具适配（2026-09-20）：本体新增 VesselVehicle 后早期 NCTR 模式不再显示 "?"
        if (entity instanceof org.ywzj.vehicle.entity.vehicle.VesselVehicle) {
            return "SHIP";
        }
        if (entity instanceof RVP_BaseBullet bullet) {
            String label = RVP_RadarContactHelper.resolveBulletRadarLabel(bullet, Float.MAX_VALUE);
            if (label != null && !label.isBlank()) {
                return label;
            }
        }
        return "?";
    }

    private static String resolveModernNctrLabel(Entity entity) {
        String special = RVP_RadarContactHelper.resolveShortNctr(entity);
        if (special != null && !special.isBlank()) {
            return special;
        }
        if (entity instanceof AbstractVehicle vehicle) {
            return VehicleUIPresetCache.getNctrName(vehicle.getVehicleId());
        }
        if (entity instanceof RVP_BaseBullet bullet) {
            String radarLabel = RVP_RadarContactHelper.resolveBulletRadarLabel(bullet, Float.MAX_VALUE);
            if (radarLabel != null && !radarLabel.isBlank()) {
                return radarLabel;
            }
            ResourceLocation weaponId = bullet.getWeaponId();
            if (weaponId != null) {
                String display = CommonAssetsManager.vehicleWeaponManager().getIndex(weaponId)
                        .map(index -> index.data() instanceof org.ywzj.rvp.weapon.data.RVP_WeaponData rvpData
                                ? org.ywzj.rvp.client.util.RVP_LangHelper.resolveWeaponName(rvpData)
                                : index.data().getName())
                        .filter(name -> name != null && !name.isBlank())
                        .orElse(weaponId.getPath().toUpperCase());
                if (!display.isBlank()) {
                    return display;
                }
            }
        }
        return resolveEarlyNctrLabel(entity);
    }

}
