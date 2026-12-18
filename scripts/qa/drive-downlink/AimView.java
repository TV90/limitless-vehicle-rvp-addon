package org.ywzj.rvp.drive;

import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.LocalVehiclePlayer;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.ywzj.rvp.drive.RVP_DownlinkProbe.DIR;

/** 经过本体鼠标转向入口进行操作，不写炮塔目标或实际角度。 */
@Mod.EventBusSubscriber(modid = "ywzj_rvp", value = Dist.CLIENT)
public final class AimView {
    // 当前驾驶实体，换车后从第一个转向按键重新计时。
    private static int active = -1;
    // 第几次驾驶刻，用于重复相同的视角输入。
    private static int tick;

    @SubscribeEvent
    public static void turn(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("rvp.aimQA") || event.phase != TickEvent.Phase.START) return;
        var player = Minecraft.m_91087_().f_91074_;
        // 仅在夹具发出第一条驾驶按键后操作真实驾驶员的主武器站。
        if (player == null || !(player.m_20202_() instanceof AbstractVehicle car) || car.getDriver() != player
                || !Files.exists(Path.of(DIR, "aim-" + car.m_19879_()))) return;
        if (active != car.m_19879_()) {
            active = car.m_19879_();
            tick = 0;
        }
        int k = tick++;
        // 两次转向中反向扫视，停车后再次往返，最后三次同向微调。
        double yaw = switch (k) {
            case 6 -> 12;
            case 21 -> -12;
            case 64 -> 9;
            case 76 -> -9;
            case 88, 90, 92 -> .02;
            default -> 0;
        };
        if (yaw == 0) return;
        double pitch = switch (k) {
            case 6 -> -3;
            case 21 -> 3;
            case 64 -> -2;
            case 76 -> 2;
            default -> 0;
        };
        long ms = System.currentTimeMillis();
        // 对齐 MouseHandlerMixin 的入口，第三人称每单位转动 0.15 度。
        var local = LocalVehiclePlayer.instance;
        boolean handled = local.handlePlayerTurn(yaw / .15, pitch / .15);
        System.out.println("AIM_INPUT " + ms + " " + active + " " + k + " " + yaw + " " + pitch + " "
                + local.viewType + " " + handled + " " + player.m_146908_() + " " + player.m_146909_());
    }

    @SubscribeEvent
    public static void frame(RenderLevelStageEvent event) {
        if (active < 0 || event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        var player = Minecraft.m_91087_().f_91074_;
        // 同一帧读取车体角、操作目标、渲染插值及下行回显值，区分本地响应和 TCP 迟到。
        if (player == null || !(player.m_20202_() instanceof AbstractVehicle car) || car.m_19879_() != active
                || !(car.getOwnOperatorUnit(player) instanceof WeaponUnit w)) return;
        float t = event.getPartialTick();
        System.out.println("AIM_VIEW " + System.currentTimeMillis() + " " + active + " " + w.getIndex() + " "
                + car.m_5675_(t) + " " + w.getXAimRot() + " " + w.getYAimRot() + " "
                + w.getViewXRot(t) + " " + w.getViewYRot(t) + " " + w.getXRemoteAimRot() + " "
                + w.getYRemoteAimRot() + " " + (w.getOwner() == player) + " " + w.rotByAim);
    }
}
