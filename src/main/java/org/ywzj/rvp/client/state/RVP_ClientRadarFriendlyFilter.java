package org.ywzj.rvp.client.state;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.client.RVP_Keys;
import org.ywzj.rvp.ecm.RVP_EcmIff;
import org.ywzj.rvp.network.S2CExternalRadarSnapshot;
import org.ywzj.rvp.radar.RVP_ExternalRadarLinkHelper;
import org.ywzj.vehicle.all.AllKeys;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.RadarUnit;

/** 客户端雷达显示开关，只过滤绘制用的友军航迹。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT)
public final class RVP_ClientRadarFriendlyFilter {
    /** 默认显示所有航迹，按键翻转后过滤友军。 */
    private static boolean enabled;

    private RVP_ClientRadarFriendlyFilter() {}

    public static boolean isAvailable(@Nullable AbstractVehicle vehicle) {
        if (vehicle == null || vehicle.isDestroyed()) return false;
        for (var part : vehicle.getPartUnits()) {
            if (part instanceof RadarUnit) return true;
        }
        // 外置雷达已接入的载具也使用同一按键提示。
        return !RVP_ClientExternalRadarState.getSectors(vehicle.level().dimension().location(), vehicle.getUUID()).isEmpty();
    }

    public static boolean toggle() {
        enabled = !enabled;
        return enabled;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        handlePress(InputConstants.getKey(event.getKey(), event.getScanCode()), event.getAction());
    }

    @SubscribeEvent
    public static void onMouse(InputEvent.MouseButton.Post event) {
        handlePress(InputConstants.Type.MOUSE.getOrCreate(event.getButton()), event.getAction());
    }

    private static void handlePress(InputConstants.Key input, int action) {
        var client = Minecraft.getInstance();
        var player = client.player;
        var binding = RVP_Keys.RADAR_FRIENDLY_FILTER;
        if (action == GLFW.GLFW_RELEASE || client.screen != null || player == null
                || !(player.getVehicle() instanceof AbstractVehicle vehicle) || !isAvailable(vehicle)
                || !binding.isActiveAndMatches(input)) return;

        var functionalUp = AllKeys.FUNCTIONAL_UP;
        if (functionalUp.isActiveAndMatches(input) && functionalUp.getKeyModifier() == binding.getKeyModifier()) {
            // 两项都用 ↑ 时，简按交给雷达，Shift+↑ 留给原来的飞机功能。
            if (binding.getKeyModifier() == KeyModifier.NONE && Screen.hasShiftDown()) return;
            functionalUp.setDown(false);
            while (functionalUp.consumeClick()) {
                // 本体持续读 isDown，RVP 可变翼也会消费点击队列，两者都避免误触。
            }
        }
        if (action == GLFW.GLFW_PRESS) {
            player.displayClientMessage(Component.translatable(toggle() ? "message.ywzj_rvp.radar_friend_filter.on"
                    : "message.ywzj_rvp.radar_friend_filter.off"), true);
        }
    }

    public static boolean isFriendly(@Nullable Entity target) {
        // 对局内从目标自身读取历史关系，避免因驾驶员换边而错误改色。
        if (RVP_ClientIff.managed()) return RVP_ClientIff.relation(target).friendly();
        if (target instanceof Projectile projectile) {
            Entity launcher = RVP_EcmIff.getProjectileLauncher(projectile);
            target = launcher != null ? launcher : projectile.getOwner();
        }
        // 调用战术识别快照和本地关系的统一入口。
        return RVP_ClientTacticalRevealState.isFriendlyContact(Minecraft.getInstance().player, target);
    }

    public static boolean isFriendly(S2CExternalRadarSnapshot.Entry entry) {
        // 局内外置航迹与已加载的实体共用服务端关系。
        if (RVP_ClientIff.managed()) return RVP_ClientIff.relation(entry.entityId()).friendly();
        var client = Minecraft.getInstance();
        if (entry.affiliation() == S2CExternalRadarSnapshot.Affiliation.OWN) return true;
        if (client.level == null) return false;
        if (entry.ammo()) {
            return entry.affiliation() == S2CExternalRadarSnapshot.Affiliation.FRIEND
                    || isFriendly(RVP_ExternalRadarLinkHelper.resolveClientEntity(entry.entityId()));
        }
        // 即使航迹包没有对应的本地实体，也按服务器发来的航迹编号识别。
        if (RVP_ClientTacticalRevealState.hasSnapshot(client.level)) {
            return RVP_ClientTacticalRevealState.isFriendly(client.level.dimension().location(), entry.entityId());
        }
        return entry.affiliation() == S2CExternalRadarSnapshot.Affiliation.FRIEND;
    }

    public static boolean hides(@Nullable Entity target) {
        return enabled && isFriendly(target);
    }

    public static boolean hides(S2CExternalRadarSnapshot.Entry entry) {
        return enabled && isFriendly(entry);
    }
}
