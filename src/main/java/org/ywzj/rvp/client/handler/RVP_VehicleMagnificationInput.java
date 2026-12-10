package org.ywzj.rvp.client.handler;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.state.RVP_ClientHitlState;
import org.ywzj.vehicle.all.AllKeys;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

/** 载具倍率只响应实际按下的配置键，鼠标释放或同时按另一个按钮不切换。 */
@Mod.EventBusSubscriber(value = Dist.CLIENT, modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_VehicleMagnificationInput {
    private RVP_VehicleMagnificationInput() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onMousePress(InputEvent.MouseButton.Pre event) {
        if (event.getAction() == GLFW.GLFW_PRESS) {
            handlePress(InputConstants.Type.MOUSE.getOrCreate(event.getButton()));
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onKeyPress(InputEvent.Key event) {
        if (event.getAction() == GLFW.GLFW_PRESS) {
            handlePress(InputConstants.getKey(event.getKey(), event.getScanCode()));
        }
    }

    private static void handlePress(InputConstants.Key key) {
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        var level = mc.level;
        if (level == null || player == null || mc.gameMode == null || player.isSpectator()
                || mc.screen != null || mc.getOverlay() != null || !mc.mouseHandler.isMouseGrabbed()
                || !(player.getVehicle() instanceof AbstractVehicle vehicle)) {
            return;
        }
        // 读取本体的玩家自定义按键与 Forge 修饰键，避免读取 Pre 阶段尚未更新的 isDown。
        if (!AllKeys.MAGNIFICATION_CHANGE.isActiveAndMatches(key)) {
            return;
        }
        var local = LocalVehiclePlayer.instance;
        // 先等本体乘坐状态同步，再检查 RVP 的电视画面和退出点击保护。
        if (local.vehicle != vehicle || !local.onVehicle() || local.onVehicleTickCount <= 5
                || RVP_ClientHitlState.isActive() || RVP_ClientHitlState.isRightClickGuardActive(level)) {
            return;
        }
        if (local.viewType == LocalVehiclePlayer.ViewType.SCOPE) {
            // 调用本体武器站倍率切换，沿用当前席位和武器站倍率。
            if (vehicle.getOwnOperatorUnit(player) instanceof WeaponUnit station) {
                station.switchZoom();
            }
        } else {
            // 调用本体外视与座舱倍率切换。
            vehicle.toggleViewZoom();
        }
    }
}
